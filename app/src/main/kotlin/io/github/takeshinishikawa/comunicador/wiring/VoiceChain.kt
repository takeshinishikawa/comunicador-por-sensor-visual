package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.voice.AttemptOutcome
import io.github.takeshinishikawa.comunicador.voice.EngineKind
import io.github.takeshinishikawa.comunicador.voice.SpeechEngine
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Um motor de voz do sistema. Qualquer chamada, inclusive parar, pode prender a thread: só [VoiceChain] o usa. */
interface SystemVoice : SpeechEngine {
    var speechRate: Float
    var speechPitch: Float

    /** O que ele tem agora; `null` = não iniciou a tempo. Instalar uma voz pode só valer para um motor novo. */
    suspend fun check(): VoiceAnswer?

    fun close()
}

/**
 * Voz do sistema e, quando ela falha, [lastResort] (texto e bipe).
 *
 * - **Voz que morre volta:** o serviço de voz pode ser atualizado ou parado com o app aberto, e o motor antigo nunca mais
 *   fala. Uma fala que não saiu por ele manda fazer outro, sem esperar por isso: a fala seguinte já usa o novo, se ficou
 *   pronto. Até [ATTEMPTS] tentativas, cada vez mais espaçadas; a próxima fala que falhar recomeça.
 * - **O motor padrão do celular vem primeiro.** Outro instalado só é procurado se ele respondeu que não tem a voz, ou se falhou duas
 *   vezes seguidas, com intervalo: quem já tem voz não muda de voz porque o motor dela estava sendo atualizado.
 * - **Dizer-se pronto não é falar:** o motor que perdeu [MISSES] falas seguidas, mesmo refeito, dá a vez a outro que sirva. Sem outro, o
 *   estado é [VoiceState.NOT_ANSWERING], e ele segue sendo tentado a cada fala: a que sair desmente o aviso.
 * - **Serviço preso prende só o motor dele:** cada motor tem a sua thread ([newWorker]), e nada dele é chamado na de quem
 *   pede para falar ou parar.
 *
 * Uma fala por vez; cancelar a chamada para o som.
 *
 * @param create recebe o pacote do motor (`null` = o padrão) e é chamado na thread dele; lançar = não há motor.
 * @param scope precisa de `SupervisorJob`.
 * @param lane onde o estado daqui anda, uma tarefa por vez.
 */
class VoiceChain(
    private val create: (engine: String?) -> SystemVoice,
    lastResort: SpeechEngine,
    private val clock: Clock,
    private val log: SafeLog,
    private val scope: CoroutineScope,
    private val lane: CoroutineDispatcher,
    private val newWorker: () -> CoroutineDispatcher,
) {
    private var current: Engine? = null

    /** Pronto, à espera da próxima fala: trocar no meio de uma a cortaria. */
    private var fresh: Engine? = null

    /** Falas perdidas desde a última que saiu, por pacote (`null` = o padrão): uma por motor feito, porque o que morreu perde todas. */
    private val misses = HashMap<String?, Int>()

    /** A última fala não saiu pela voz do sistema. */
    private var broken = false
    private var renewing: Job? = null
    private var waitMillis = 0L
    private var lastTryAt = 0L
    private var rate = 1f
    private var pitch = 1f
    private val speech = SpeechOrchestrator(listOf(Current(), lastResort), clock, log)

    private val published = MutableStateFlow(VoiceState.CHECKING)

    /** Quem diz que falta voz é a conferência de um motor novo, nunca uma fala que falhou; a que se repete só diz que ele não responde. */
    val state: StateFlow<VoiceState> = published.asStateFlow()

    /** Confere a voz e, se ela não serve, procura outra já: a pessoa pode ter acabado de instalar uma, ou de consertar a que não falava. Chame ao abrir e ao voltar; não espera. */
    suspend fun refresh(): Unit = withContext(lane) {
        if (current == null) current = Engine()
        misses.replaceAll { _, lost -> minOf(lost, MISSES - 1) } // mais uma chance, que a próxima fala confirma ou desmente
        renewing?.cancel()
        waitMillis = 0
        renew()
    }

    /** `true` = a voz do sistema falou até o fim. */
    suspend fun say(text: String, rate: Float, pitch: Float): Boolean = withContext(lane) {
        fresh?.let {
            current?.close()
            current = it
            fresh = null
        }
        if (current == null) current = Engine()
        this@VoiceChain.rate = rate
        this@VoiceChain.pitch = pitch
        val outcome = speech.speakDetailed(text)
        if (outcome.result is SpeechResult.Stopped) return@withContext false // trocada por outra: o motor não tem culpa
        val spoke = outcome.spokenBy == EngineKind.SYSTEM_TTS
        broken = !spoke
        if (spoke) {
            misses.clear()
            current?.missed = false
            published.value = VoiceState.READY
            renewing?.cancel()
            waitMillis = 0
        } else {
            if (outcome.attempts.first().outcome in LOST) current?.miss()
            if (renewing?.isActive != true && fresh == null) renew()
        }
        spoke
    }

    private fun renew() {
        renewing = scope.launch(lane) {
            fresh?.let { found -> // achado e ainda sem falar: também pode ter morrido
                val serves = found.check()?.serves == true
                if (fresh !== found) { // uma fala já o usa
                    if (!broken) return@launch
                } else if (serves) {
                    published.value = VoiceState.READY
                    return@launch
                } else {
                    fresh = null
                    found.close()
                }
            }
            var unanswered = 0
            repeat(ATTEMPTS) {
                delay(waitMillis - (clock.nowNanos() - lastTryAt) / 1_000_000L)
                lastTryAt = clock.nowNanos()
                waitMillis = (waitMillis * 2).coerceIn(FIRST_WAIT_MILLIS, MAX_WAIT_MILLIS)
                if (!broken) {
                    // O de agora pode só ter demorado: trocá-lo à toa custaria outra espera.
                    val serves = current?.check()?.serves
                    if (serves == true && !broken) {
                        published.value = VoiceState.READY
                        waitMillis = 0
                        return@launch
                    }
                    // A busca abaixo vem no mesmo instante: só conta à parte se este já teve tempo de voltar.
                    if (serves == null && clock.nowNanos() - lastTryAt >= FIRST_WAIT_MILLIS * 1_000_000L) unanswered++
                }
                val found = search(insist = unanswered > 0)
                if (found == null) unanswered++ else unanswered = 0
                if (found != null) published.value = found else if (unanswered >= 2) published.value = VoiceState.NOT_ANSWERING
                if (found == VoiceState.READY || found == VoiceState.NOT_ANSWERING) return@launch
            }
        }
    }

    /**
     * Um motor novo que sirva, em [fresh]: o padrão e, se ele não serve, os outros, um de cada vez. Cada um tem [READY_LIMIT_MILLIS].
     *
     * @param insist já houve uma tentativa sem resposta: o padrão que não inicia não segura mais os outros.
     * @return `null` = não deu para saber; [VoiceState.NOT_ANSWERING] = em [fresh] só há um que se diz pronto e não fala.
     */
    private suspend fun search(insist: Boolean): VoiceState? {
        val first = ask(null) ?: return null
        if (first.serves == true && !isMute(null)) return VoiceState.READY
        if (first.serves == null && !insist) return null
        val answered = mutableSetOf<String?>()
        if (first.serves == false) answered += first.default
        for (name in first.others().sortedBy(::isMute)) {
            if (first.serves == true && isMute(name)) break
            when (ask(name)?.serves) {
                true -> return if (isMute(name)) VoiceState.NOT_ANSWERING else VoiceState.READY
                false -> answered += name
                null -> Unit
            }
        }
        if (first.serves == true) return VoiceState.NOT_ANSWERING
        return missingVoice(first.installed, answered)
    }

    private fun isMute(name: String?) = (misses[name] ?: 0) >= MISSES

    /** Fica em [fresh] o último que serve; os outros são fechados, mesmo no meio de uma busca cancelada. */
    private suspend fun ask(name: String?): VoiceAnswer? {
        val engine = Engine(name)
        try {
            return engine.check().also {
                if (it?.serves != true) return@also
                fresh?.close()
                fresh = engine
            }
        } finally {
            if (fresh !== engine) engine.close()
        }
    }

    /** O motor de agora, para a cadeia, que é uma só. */
    private inner class Current : SpeechEngine {
        override val kind = EngineKind.SYSTEM_TTS
        override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult =
            current?.speak(text, onFirstAudio) ?: SpeechResult.Failed(EventCode.SPEECH_FAILED)

        override fun stop() {
            current?.stop()
        }
    }

    /** Um [SystemVoice] e a thread dele. As ordens chegam lá uma por vez e na ordem em que foram dadas. */
    private inner class Engine(private val name: String? = null) {
        private val worker = newWorker()
        var missed = false
        private val voice: Deferred<SystemVoice?> = scope.async(worker) {
            try {
                create(name)
            } catch (e: Exception) {
                null
            }
        }

        fun miss() {
            if (!missed) misses[name] = (misses[name] ?: 0) + 1
            missed = true
        }

        suspend fun check(): VoiceAnswer? {
            val answer = scope.async(worker) {
                try {
                    voice.await()?.check()
                } catch (e: Exception) {
                    null
                }
            }
            return withTimeoutOrNull(READY_LIMIT_MILLIS) { answer.await() }
        }

        suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
            // O ajuste de quem pediu esta fala.
            val rateNow = rate
            val pitchNow = pitch
            val speaking = scope.async(worker) {
                val voice = voice.await() ?: return@async SpeechResult.Failed(EventCode.SPEECH_FAILED)
                voice.speechRate = rateNow
                voice.speechPitch = pitchNow
                voice.speak(text, onFirstAudio)
            }
            try {
                return speaking.await()
            } finally {
                // Cancelar roda, na mesma hora, o que o motor faz para se calar: também isso é na thread dele.
                if (!speaking.isCompleted) scope.launch(worker) { speaking.cancel() }
            }
        }

        fun stop() = order { it.stop() }

        fun close() = order { it.close() }

        private fun order(block: (SystemVoice) -> Unit) {
            scope.launch(worker) {
                try {
                    voice.await()?.let(block)
                } catch (e: Exception) {
                    log.event(EventCode.SPEECH_FAILED)
                }
            }
        }
    }

    companion object {
        const val ATTEMPTS: Int = 8
        const val FIRST_WAIT_MILLIS: Long = 2_000L
        const val MAX_WAIT_MILLIS: Long = 60_000L
        const val MISSES: Int = 2

        /** O motor não falou. Parado por outro app, ele não falhou. */
        private val LOST = setOf(AttemptOutcome.FAILED, AttemptOutcome.WATCHDOG)

        /** Motor que nem responde se está pronto. */
        const val READY_LIMIT_MILLIS: Long = 4_000L
    }
}
