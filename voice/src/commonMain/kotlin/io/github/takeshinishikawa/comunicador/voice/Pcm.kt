package io.github.takeshinishikawa.comunicador.voice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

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

    /** PCM 16-bit mono lido de um WAV ([pcm] a [sampleRate] Hz). */
    class WavPcm(val pcm: ShortArray, val sampleRate: Int)

    /**
     * Lê um WAV RIFF PCM 16-bit **mono** (o que o TTS do sistema costuma gravar). Devolve `null` para outro formato
     * (estéreo, 8/24/32 bits, float, comprimido) ou arquivo inválido. `data` com tamanho inválido (gravação em stream)
     * vai até o fim do arquivo.
     */
    fun parseWav(bytes: ByteArray): WavPcm? {
        fun le16(p: Int) = (bytes[p].toInt() and 0xFF) or ((bytes[p + 1].toInt() and 0xFF) shl 8)
        fun le32(p: Int) = le16(p) or (le16(p + 2) shl 16)
        fun tag(p: Int, t: String) = p + 4 <= bytes.size && (0 until 4).all { bytes[p + it] == t[it].code.toByte() }
        if (bytes.size < 12 || !tag(0, "RIFF") || !tag(8, "WAVE")) return null
        var p = 12
        var rate = -1
        var formatOk = false
        while (p + 8 <= bytes.size) {
            val size = le32(p + 4)
            val body = p + 8
            if (tag(p, "fmt ")) {
                if (body + 16 > bytes.size) return null
                formatOk = le16(body) == 1 && le16(body + 2) == 1 && le16(body + 14) == 16
                rate = le32(body + 4)
            } else if (tag(p, "data")) {
                if (!formatOk || rate <= 0) return null
                val end = if (size <= 0 || body.toLong() + size > bytes.size) bytes.size else body + size
                val n = (end - body) / 2
                return WavPcm(ShortArray(n) { le16(body + 2 * it).toShort() }, rate)
            }
            if (size < 0) return null
            p = body + size + (size and 1) // chunks alinhados em 2 bytes
        }
        return null
    }

    /** Quadros de 20 ms abaixo de -40 dBFS (silêncio/respiração) ficam fora de [activeRms]. */
    private const val ACTIVE_FRAME_MIN_RMS = MAX_PCM16 / 100f

    /**
     * RMS só dos trechos com fala (quadros de 20 ms com RMS ≥ -40 dBFS), em unidades de PCM 16-bit; 0 se não houver
     * fala. Ignorar o silêncio evita que motores com mais silêncio no começo/fim pareçam mais baixos.
     */
    fun activeRms(pcm: ShortArray, sampleRate: Int): Double {
        val frame = maxOf(1, sampleRate / 50)
        var sum = 0.0
        var count = 0L
        var start = 0
        while (start < pcm.size) {
            val end = min(pcm.size, start + frame)
            var frameSum = 0.0
            for (i in start until end) frameSum += pcm[i].toDouble() * pcm[i]
            if (sqrt(frameSum / (end - start)) >= ACTIVE_FRAME_MIN_RMS) {
                sum += frameSum
                count += end - start
            }
            start = end
        }
        return if (count == 0L) 0.0 else sqrt(sum / count)
    }

    /** Pico absoluto (0..32768). */
    fun peak(pcm: ShortArray): Int = pcm.maxOfOrNull { abs(it.toInt()) } ?: 0

    /** Multiplica por [gain] com saturação em ±32767. */
    fun applyGain(pcm: ShortArray, gain: Double): ShortArray = ShortArray(pcm.size) { i ->
        (pcm[i] * gain).roundToInt().coerceIn(-32767, 32767).toShort()
    }

    /** dBFS de um RMS em unidades de PCM 16-bit (-inf → -120). */
    fun dbfs(rms: Double): Double = if (rms <= 0.0) -120.0 else 20.0 * log10(rms / MAX_PCM16)

    /**
     * Iguala o volume de várias amostras (teste cego: volume diferente enviesa a escolha). Alvo = o menor entre
     * [targetRms] e o maior RMS que **todas** alcançam sem saturar (ganho limitado pelo pico de cada uma); cada amostra
     * recebe o ganho que leva o seu [activeRms] ao alvo. Amostras sem fala ficam como estão.
     */
    fun equalizeRms(samples: List<WavPcm>, targetRms: Double = DEFAULT_TARGET_RMS): List<WavPcm> {
        val stats = samples.map { activeRms(it.pcm, it.sampleRate) to peak(it.pcm) }
        val reachable = stats.filter { (rms, pk) -> rms > 0 && pk > 0 }.minOfOrNull { (rms, pk) -> rms * MAX_PCM16 / pk }
        val target = min(targetRms, reachable ?: targetRms)
        return samples.mapIndexed { i, s ->
            val rms = stats[i].first
            if (rms <= 0.0) s else WavPcm(applyGain(s.pcm, target / rms), s.sampleRate)
        }
    }

    /** -20 dBFS: alvo de volume das amostras exportadas. */
    const val DEFAULT_TARGET_RMS: Double = 3276.7
}

