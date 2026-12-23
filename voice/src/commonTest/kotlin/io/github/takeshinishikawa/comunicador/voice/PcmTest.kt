package io.github.takeshinishikawa.comunicador.voice

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    private fun tone(amplitude: Int, n: Int, silenceBefore: Int = 0) =
        ShortArray(silenceBefore + n) { i -> if (i < silenceBefore) 0 else (if (i % 2 == 0) amplitude else -amplitude).toShort() }

    @Test
    fun wavRoundTripsAndRejectsOtherFormats() {
        val pcm = shortArrayOf(0, 1000, -1000, 32767)
        val parsed = Pcm.parseWav(Pcm.wav(pcm, 16_000))!!
        assertContentEquals(pcm, parsed.pcm)
        assertEquals(16_000, parsed.sampleRate)
        val stereo = Pcm.wav(pcm, 16_000).copyOf().also { it[22] = 2 } // canais = 2
        assertEquals(null, Pcm.parseWav(stereo))
        assertEquals(null, Pcm.parseWav(ByteArray(10)))
    }

    @Test
    fun activeRmsIgnoresSilence() {
        val loud = tone(1000, 2_000)
        val loudWithSilence = tone(1000, 2_000, silenceBefore = 19_200) // múltiplo do quadro de 20 ms
        assertEquals(1000.0, Pcm.activeRms(loud, 16_000), 1.0)
        assertEquals(1000.0, Pcm.activeRms(loudWithSilence, 16_000), 1.0)
        assertEquals(0.0, Pcm.activeRms(ShortArray(1000), 16_000))
    }

    @Test
    fun equalizeBringsSamplesToSameRmsWithoutClipping() {
        val quiet = Pcm.WavPcm(tone(500, 4_000), 16_000)
        val loud = Pcm.WavPcm(tone(8_000, 4_000, silenceBefore = 8_000), 22_050)
        val out = Pcm.equalizeRms(listOf(quiet, loud))
        val a = Pcm.activeRms(out[0].pcm, 16_000)
        val b = Pcm.activeRms(out[1].pcm, 22_050)
        assertEquals(Pcm.DEFAULT_TARGET_RMS, a, 2.0)
        assertEquals(a, b, 2.0)
        assertEquals(22_050, out[1].sampleRate)
    }

    @Test
    fun equalizeLowersTargetWhenASampleWouldClip() {
        // Pico alto e RMS baixo (um estalo): o alvo cai para o que ela alcança sem saturar, e todas ficam iguais.
        val spiky = ShortArray(3_200) { i -> if (i == 100) 30_000 else if (i % 2 == 0) 400 else -400 }
        val out = Pcm.equalizeRms(listOf(Pcm.WavPcm(spiky, 16_000), Pcm.WavPcm(tone(2_000, 3_200), 16_000)))
        val a = Pcm.activeRms(out[0].pcm, 16_000)
        val b = Pcm.activeRms(out[1].pcm, 16_000)
        assertEquals(a, b, 2.0)
        assertTrue(Pcm.peak(out[0].pcm) <= 32_767)
        assertTrue(a < Pcm.DEFAULT_TARGET_RMS)
    }
}

