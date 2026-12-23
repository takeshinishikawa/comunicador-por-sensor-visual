package io.github.takeshinishikawa.comunicador.voice

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PcmTest {
    @Test
    fun normalizesToPeakLikePiper() {
        val pcm = Pcm.floatToPcm16(floatArrayOf(0f, 0.5f, -0.25f, 0.125f))
        assertContentEquals(shortArrayOf(0, 32767, -16383, 8192), pcm) // -16383,5 arredonda para cima (roundToInt)
    }

    @Test
    fun quietSignalIsNotAmplifiedBeyondMinimumPeak() {
        // Pico abaixo de 0,01: escala fixa 32767/0,01 (não amplifica ruído até o máximo).
        val pcm = Pcm.floatToPcm16(floatArrayOf(0.001f, -0.002f))
        assertContentEquals(shortArrayOf(3277, -6553), pcm)
    }

    @Test
    fun withoutNormalizationClampsAndHandlesNaN() {
        val pcm = Pcm.floatToPcm16(floatArrayOf(1.5f, -2f, 0.5f, Float.NaN), normalizePeak = false)
        assertContentEquals(shortArrayOf(32767, -32767, 16384, 0), pcm)
    }

    @Test
    fun emptyInputGivesEmptyOutput() {
        assertEquals(0, Pcm.floatToPcm16(FloatArray(0)).size)
    }

    @Test
    fun durationAndRealTimeFactor() {
        assertEquals(1_000L, Pcm.durationMillis(22_050, 22_050))
        assertEquals(0.25, Pcm.realTimeFactor(synthNanos = 500_000_000L, samples = 44_100, sampleRate = 22_050), 1e-9)
        assertEquals(0.0, Pcm.realTimeFactor(1L, 0, 22_050))
    }

    @Test
    fun wavHeaderIsPcm16Mono() {
        val wav = Pcm.wav(shortArrayOf(1, -2), sampleRate = 22_050)
        assertEquals(48, wav.size)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVE", wav.decodeToString(8, 12))
        assertEquals("data", wav.decodeToString(36, 40))
        fun le32(at: Int) = (0 until 4).sumOf { (wav[at + it].toInt() and 0xFF) shl (8 * it) }
        fun le16(at: Int) = (wav[at].toInt() and 0xFF) or (wav[at + 1].toInt() shl 8)
        assertEquals(40, le32(4)) // 36 + dados
        assertEquals(1, le16(20)) // PCM
        assertEquals(1, le16(22)) // mono
        assertEquals(22_050, le32(24))
        assertEquals(44_100, le32(28))
        assertEquals(16, le16(34))
        assertEquals(4, le32(40))
        assertEquals(1, le16(44))
        assertEquals(-2, le16(46).toShort().toInt())
    }
}
