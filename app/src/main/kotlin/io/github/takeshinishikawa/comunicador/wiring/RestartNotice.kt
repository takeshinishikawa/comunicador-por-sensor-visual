package io.github.takeshinishikawa.comunicador.wiring

import kotlinx.coroutines.Job

/**
 * O aviso por voz de que o app acabou de voltar de uma falha. Só fala com o canal livre; cortado, sai inteiro depois, [MAX_TRIES] vezes
 * ao todo. Mesma thread do [AppController], que chama [onTick] com o app à frente.
 *
 * @param speak começa a falar, com o som de atenção, ou devolve `null` se o canal está ocupado; avisa o fim, menos se for cortada.
 */
class RestartNotice(reopened: Boolean, private val speak: (text: String, onEnd: () -> Unit) -> Job?) {
    private var triesLeft = if (reopened) MAX_TRIES else 0
    private var voice: Job? = null
    private var since = 0L

    val isSpeaking: Boolean get() = voice?.isActive == true

    fun onTick(nowMillis: Long) {
        if (isSpeaking) {
            if (nowMillis - since >= VOICE_LIMIT_MILLIS) hush() // voz que não termina
            return
        }
        if (triesLeft == 0 || (voice != null && nowMillis - since < RETRY_MILLIS)) return
        voice = speak(REOPENED) { triesLeft = 0 } ?: return
        since = nowMillis
        triesLeft--
    }

    /** Cala a fala em curso. */
    fun hush() {
        voice?.cancel()
    }

    companion object {
        const val REOPENED = "O comunicador reiniciou."
        const val MAX_TRIES = 3
        const val RETRY_MILLIS = 5_000L
        const val VOICE_LIMIT_MILLIS = 20_000L
    }
}
