package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.voice.EngineKind
import io.github.takeshinishikawa.comunicador.voice.SpeechEngine
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Um motor de voz do sistema. Qualquer chamada, inclusive parar, pode prender a thread: só [VoiceChain] o usa. */
interface SystemVoice : SpeechEngine {
    var speechRate: Float
    var speechPitch: Float

    /** Há voz utilizável. Vale para quando o motor começou: não percebe se ele morrer depois. */
    suspend fun awaitReady(): Boolean

    fun close()
}

/**
 * Voz do sistema e, quando ela falha, [lastResort] (texto e bipe).
 *
 * - **Voz que morre volta:** o serviço de voz pode ser atualizado ou parado com o app aberto, e o motor antigo nunca mais
 *   fala. Uma fala que não saiu por ele manda fazer outro, sem esperar por isso: a fala seguinte já usa o novo, se ficou
 *   pronto. Até [ATTEMPTS] tentativas, cada vez mais espaçadas; a próxima fala que falhar recomeça.
 * - **Serviço preso prende só o motor dele:** cada motor tem a sua thread ([newWorker]), e nada dele é chamado na de quem
 *   pede para falar ou parar.
 *
 * Uma fala por vez; cancelar a chamada para o som.
 *
 * @param create chamado na thread do motor; lançar = não há motor.
 * @param scope precisa de `SupervisorJob`.
 * @param lane onde o estado daqui anda, uma tarefa por vez.
 */
class VoiceChain(
    private val create: () -> SystemVoice,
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

    /** A última fala não saiu pela voz do sistema. */
    private var broken = false
    private var renewing: Job? = null
    private var waitMillis = 0L
    private var lastTryAt = 0L
    private var rate = 1f
    private var pitch = 1f
    private val speech = SpeechOrchestrator(listOf(Current(), lastResort), clock, log)

    /** Prepara a voz e, se ela não serve, procura de novo já: a pessoa pode ter acabado de instalar uma. Chame ao abrir. */
    suspend fun refresh(): Unit = withContext(lane) {
        val engine = current ?: return@withContext run { current = Engine() }
        if (fresh != null || (!broken && engine.isReady())) return@withContext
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
        val spoke = speech.speakDetailed(text).spokenBy == EngineKind.SYSTEM_TTS
        broken = !spoke
        if (spoke) {
            renewing?.cancel()
            waitMillis = 0
        } else if (renewing?.isActive != true && fresh == null) {
            renew()
        }
        spoke
    }

    private fun renew() {
        renewing = scope.launch(lane) {
            repeat(ATTEMPTS) {
                delay(waitMillis - (clock.nowNanos() - lastTryAt) / 1_000_000L)
                lastTryAt = clock.nowNanos()
                waitMillis = (waitMillis * 2).coerceIn(FIRST_WAIT_MILLIS, MAX_WAIT_MILLIS)
                val engine = Engine()
                try {
                    if (engine.isReady()) {
                        fresh = engine
                        return@launch
                    }
                } finally {
                    if (fresh !== engine) engine.close()
                }
            }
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
    private inner class Engine {
        private val worker = newWorker()
        private val voice: Deferred<SystemVoice?> = scope.async(worker) {
            try {
                create()
            } catch (e: Exception) {
                null
            }
        }

        suspend fun isReady(): Boolean {
            val answer = scope.async(worker) { voice.await()?.awaitReady() == true }
            return withTimeoutOrNull(READY_LIMIT_MILLIS) { answer.await() } == true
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

        /** Motor que nem responde se está pronto. */
        const val READY_LIMIT_MILLIS: Long = 4_000L
    }
}
