package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

enum class Beep {
    SELECTED, TARGET_DONE, FINISHED, FAILED,

    /** Curto, repetido enquanto alguém leva o celular ao lugar. */
    GUIDE,
}

/** Voz e sons do aparelho. Pode lançar: quem trata é o [VoiceDesk]. Cancelar uma chamada para o som dela. */
interface VoiceOutput {
    /** Fala e volta no fim; `false` = nenhuma voz falou. Uma fala por vez. */
    suspend fun say(text: String, rate: Float): Boolean

    /** Som curto que chama quem cuida. */
    suspend fun attention()

    /** O mesmo som no canal de alarme, para quando o da voz está sem som. */
    suspend fun attentionOnAlarm()

    /** Não bloqueia. */
    fun beep(beep: Beep)
}

/**
 * Quem fala agora: a frase da pessoa sempre ganha. Ela corta a orientação em curso, e a orientação espera a frase acabar. A
 * campainha toca em outro canal, então nada daqui a interrompe.
 *
 * Toda fala começa depois de a chamada voltar ([scope] despacha), e o aviso de fim não vem se ela foi trocada ou parada.
 *
 * @param rate velocidade das frases; a orientação sai [GUIDE_SPEEDUP] vezes mais rápida e segue o mesmo ajuste de ritmo.
 */
class VoiceDesk(
    private val output: VoiceOutput,
    private val scope: CoroutineScope,
    private val log: SafeLog,
    private val rate: () -> Float,
) {
    private var phrase: Job? = null
    private var guide: Job? = null

    val isSpeakingPhrase: Boolean get() = phrase?.isActive == true
    val isGuiding: Boolean get() = guide?.isActive == true

    fun phrase(text: String, attention: Boolean, onEnd: (heard: Boolean) -> Unit) {
        stopGuide()
        stopPhrase()
        phrase = scope.launch {
            if (attention) safely { output.attention() }
            onEnd(safely { output.say(text, rate()) } ?: false)
        }
    }

    /**
     * @param onAlarm o som de [attention] sai pelo canal de alarme: chama mesmo com a voz sem som.
     * @return esta fala: cancelar cala só ela, e não a orientação que já a tiver trocado.
     */
    fun guide(text: String, attention: Boolean = false, onAlarm: Boolean = false, onEnd: (heard: Boolean) -> Unit = {}): Job {
        stopGuide()
        val before = phrase
        return scope.launch {
            before?.join()
            if (attention) safely { if (onAlarm) output.attentionOnAlarm() else output.attention() }
            onEnd(safely { output.say(text, (rate() * GUIDE_SPEEDUP).coerceIn(AppSettings.SPEECH_RATE)) } ?: false)
        }.also { guide = it }
    }

    /** Sai em outro canal: não corta fala nem é cortado por ela. Cancelar o cala. */
    fun attentionOnAlarm(): Job = scope.launch { safely { output.attentionOnAlarm() } }

    fun beep(beep: Beep) {
        if (isSpeakingPhrase) return
        try {
            output.beep(beep)
        } catch (e: Exception) {
            log.event(EventCode.SPEECH_FAILED)
        }
    }

    fun stopPhrase() {
        phrase?.cancel()
    }

    fun stopGuide() {
        guide?.cancel()
    }

    private suspend fun <T : Any> safely(block: suspend () -> T): T? =
        try {
            // Voz que volta normalmente mesmo cancelada não pode dar por encerrada a fala que a trocou.
            block().also { currentCoroutineContext().ensureActive() }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive() // o cancelamento de quem chama se propaga
            log.event(EventCode.SPEECH_FAILED)
            null
        }

    companion object {
        /** O mesmo da guia do laboratório no A56 (velocidade "rápida"). */
        const val GUIDE_SPEEDUP: Float = 1.6f
    }
}
