package io.github.takeshinishikawa.comunicador.voice

import android.media.AudioManager
import android.media.ToneGenerator
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import kotlinx.coroutines.delay

/**
 * Último motor da cadeia: mostra o texto em destaque ([show], chamado na thread de quem fala; a UI decide como
 * exibir) e toca um bipe. Nunca falha: se o bipe não estiver disponível, o texto continua em destaque.
 */
class TextBeepEngine(private val show: (String) -> Unit) : SpeechEngine {
    override val kind: EngineKind = EngineKind.TEXT_AND_BEEP

    override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
        show(text)
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME) }.getOrNull()
        try {
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, BEEP_MILLIS.toInt())
            onFirstAudio()
            delay(BEEP_MILLIS)
        } finally {
            tone?.release()
        }
        return SpeechResult.Completed(0, BEEP_MILLIS)
    }

    override fun stop() = Unit

    private companion object {
        const val TONE_VOLUME = 90
        const val BEEP_MILLIS = 400L
    }
}
