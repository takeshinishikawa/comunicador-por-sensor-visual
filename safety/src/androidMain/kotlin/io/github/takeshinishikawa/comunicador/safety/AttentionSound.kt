package io.github.takeshinishikawa.comunicador.safety

import android.media.AudioAttributes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Som curto de atenção das frases com `alertCaregiver`, no volume da voz. Não é a campainha: toca uma vez, sem estado. */
class AttentionSound {
    /** Toca e volta quando termina (menos de 1 s); cancelar para o som. Não lança: sem áudio, só não toca. */
    suspend fun play(): Unit = withContext(Dispatchers.Default) {
        val track = loadTrack(Tones.attention(), ATTRIBUTES) ?: return@withContext
        try {
            track.play()
            delay(Tones.ATTENTION_MILLIS + OUTPUT_DELAY_MILLIS)
        } catch (e: IllegalStateException) {
            if (e is CancellationException) throw e
        } finally {
            track.release()
        }
    }

    private companion object {
        /** Folga para o fim da faixa sair do alto-falante antes de soltá-la. */
        const val OUTPUT_DELAY_MILLIS = 150L

        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
