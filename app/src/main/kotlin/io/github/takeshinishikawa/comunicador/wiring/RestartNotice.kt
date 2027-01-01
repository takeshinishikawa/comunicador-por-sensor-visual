package io.github.takeshinishikawa.comunicador.wiring

import kotlinx.coroutines.Job

/**
 * O que a voz diz quando o app volta de uma falha, só com o canal livre:
 * - voltou: [REOPENED], uma vez; cortado, sai inteiro depois, [MAX_TRIES] vezes ao todo;
 * - modo seguro: [SAFE_MODE], a cada [CALL_MILLIS] e, da [QUICK_CALLS]ª em diante, a cada [SLOW_CALL_MILLIS], até alguém tocar na
 *   tela. Quem só usa o olhar ficou sem ele, e não tem outro jeito de chamar.
 *
 * Mesma thread do [AppController], que chama [onTick] com o app à frente.
 *
 * @param speak começa a falar, com o som de atenção, ou devolve `null` se o canal está ocupado; avisa o fim, menos se for cortada.
 */
class RestartNotice(reopened: Boolean, safeMode: Boolean, private val speak: (text: String, onEnd: () -> Unit) -> Job?) {
    /** Modo seguro, e ninguém tocou ainda. */
    private var calling = safeMode
    private var calls = 0
    private var triesLeft = if (reopened && !safeMode) MAX_TRIES else 0
    private var voice: Job? = null
    private var since = 0L
    private var nextAt = Long.MIN_VALUE

    val isSpeaking: Boolean get() = voice?.isActive == true

    fun onTick(nowMillis: Long) {
        if (isSpeaking) {
            if (nowMillis - since >= VOICE_LIMIT_MILLIS) hush() // voz que não termina
            return
        }
        if ((!calling && triesLeft == 0) || nowMillis < nextAt) return
        voice = speak(if (calling) SAFE_MODE else REOPENED) { triesLeft = 0 } ?: return
        since = nowMillis
        nextAt = nowMillis + when {
            !calling -> RETRY_MILLIS
            ++calls < QUICK_CALLS -> CALL_MILLIS
            else -> SLOW_CALL_MILLIS
        }
        if (triesLeft > 0) triesLeft--
    }

    /** Há alguém por perto: o chamado do modo seguro não se repete. */
    fun touched() {
        if (!calling) return
        calling = false
        hush()
    }

    /** Cala a fala em curso. */
    fun hush() {
        voice?.cancel()
    }

    companion object {
        const val REOPENED = "O comunicador reiniciou."
        const val MAX_TRIES = 3
        const val RETRY_MILLIS = 5_000L
        const val SAFE_MODE = "O comunicador falhou várias vezes e o olhar está desligado. Toque na tela."
        const val QUICK_CALLS = 4
        const val CALL_MILLIS = 30_000L
        const val SLOW_CALL_MILLIS = 120_000L
        const val VOICE_LIMIT_MILLIS = 20_000L
    }
}
