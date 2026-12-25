package io.github.takeshinishikawa.comunicador.safety

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** Carrega [pcm] numa faixa pronta para tocar, ou `null` se o aparelho recusar (a chamada continua sem som). */
internal fun loadTrack(pcm: ShortArray, attributes: AudioAttributes): AudioTrack? {
    var track: AudioTrack? = null
    return try {
        track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(Tones.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * Short.SIZE_BYTES)
            .build()
        check(track.write(pcm, 0, pcm.size) == pcm.size)
        track
    } catch (e: RuntimeException) {
        track?.release()
        null
    }
}

/**
 * O som da campainha no canal de **alarme** (volume próprio, toca com o aparelho no silencioso). Entre as repetições a
 * faixa continua tocando com volume zero: enquanto há áudio, o Android não deixa o processador dormir com a tela apagada,
 * e o app não tem permissão para pedir isso de outro jeito.
 */
internal class AlarmTone : BellSound {
    private val pcm by lazy { Tones.bellCycle() }
    private var track: AudioTrack? = null

    override fun ring() {
        // Faixa nova a cada repetição: recupera sozinha se o serviço de áudio do Android tiver reiniciado.
        stop()
        val fresh = loadTrack(pcm, ATTRIBUTES) ?: return
        track = fresh
        fresh.setLoopPoints(0, pcm.size, LOOPS)
        fresh.play()
    }

    override fun quiet() {
        track?.setVolume(0f)
    }

    override fun stop() {
        track?.release()
        track = null
    }

    internal companion object {
        /** Voltas de 1 s, o dobro de uma repetição: se quem comanda morrer, o som acaba sozinho. */
        const val LOOPS: Int = (2 * BellController.REPEAT_MILLIS / 1_000).toInt()

        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
