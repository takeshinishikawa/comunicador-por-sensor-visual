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

    /** Duração em ms de [samples] amostras mono a [sampleRate] Hz. */
    fun durationMillis(samples: Long, sampleRate: Int): Long = samples * 1_000L / sampleRate

    /** RTF = tempo de síntese / duração do áudio (< 1 = mais rápido que o tempo real). 0 se não houver áudio. */
    fun realTimeFactor(synthNanos: Long, samples: Long, sampleRate: Int): Double =
        if (samples <= 0L) 0.0 else (synthNanos / 1e9) / (samples.toDouble() / sampleRate)
}
