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
}
