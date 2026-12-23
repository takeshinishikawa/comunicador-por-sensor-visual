package io.github.takeshinishikawa.comunicador.voice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Conversões de áudio puras (testáveis na JVM). */
object Pcm {
    private const val MAX_PCM16 = 32767f

    /** Piper: pico mínimo considerado (evita amplificar silêncio). */
    private const val MIN_PEAK = 0.01f

    /**
     * Float (saída do VITS) → PCM 16-bit, normalizando pelo pico como o Piper (`32767 / max(0,01, pico)`), com
     * saturação em ±32767. Com [normalizePeak] falso, só escala ±1,0 → ±32767.
     */
    fun floatToPcm16(samples: FloatArray, normalizePeak: Boolean = true): ShortArray {
        var peak = 0f
        if (normalizePeak) for (s in samples) peak = max(peak, abs(s))
        val scale = if (normalizePeak) MAX_PCM16 / max(MIN_PEAK, peak) else MAX_PCM16
        return ShortArray(samples.size) { i ->
            val v = samples[i] * scale
            when {
                v.isNaN() -> 0
                v >= MAX_PCM16 -> 32767
                v <= -MAX_PCM16 -> -32767
                else -> v.roundToInt()
            }.toShort()
        }
    }

    /** Arquivo WAV (RIFF, PCM 16-bit little-endian, mono) com [pcm] a [sampleRate] Hz. */
    fun wav(pcm: ShortArray, sampleRate: Int): ByteArray {
        val dataBytes = pcm.size * 2
        val out = ByteArray(WAV_HEADER_BYTES + dataBytes)
        var p = 0
        fun ascii(s: String) { for (c in s) out[p++] = c.code.toByte() }
        fun le32(v: Int) { for (k in 0 until 4) out[p++] = (v ushr (8 * k)).toByte() }
        fun le16(v: Int) { for (k in 0 until 2) out[p++] = (v ushr (8 * k)).toByte() }
        ascii("RIFF"); le32(36 + dataBytes); ascii("WAVE")
        ascii("fmt "); le32(16); le16(1); le16(1); le32(sampleRate); le32(sampleRate * 2); le16(2); le16(16)
        ascii("data"); le32(dataBytes)
        for (s in pcm) le16(s.toInt())
        return out
    }

    private const val WAV_HEADER_BYTES = 44

    /** Duração em ms de [samples] amostras mono a [sampleRate] Hz. */
    fun durationMillis(samples: Long, sampleRate: Int): Long = samples * 1_000L / sampleRate

    /** RTF = tempo de síntese / duração do áudio (< 1 = mais rápido que o tempo real). 0 se não houver áudio. */
    fun realTimeFactor(synthNanos: Long, samples: Long, sampleRate: Int): Double =
        if (samples <= 0L) 0.0 else (synthNanos / 1e9) / (samples.toDouble() / sampleRate)
}
