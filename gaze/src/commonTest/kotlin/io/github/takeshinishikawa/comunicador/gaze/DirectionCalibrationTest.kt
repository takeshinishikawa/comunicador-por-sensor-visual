package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DirectionCalibrationTest {
    @Test
    fun axisNormalizesEachSideWithItsOwnScale() {
        val a = AxisCalibration(neutral = -0.16f, positive = 0.14f, negative = -0.36f)
        assertEquals(0f, a.normalize(-0.16f, 0.03f))
        assertTrue(abs(a.normalize(0.14f, 0.03f) - 1f) < 1e-5f)
        assertTrue(abs(a.normalize(-0.36f, 0.03f) + 1f) < 1e-5f)
        assertTrue(abs(a.normalize(-0.26f, 0.03f) + 0.5f) < 1e-5f)
        assertTrue(a.normalize(Float.NaN, 0.03f).isNaN())
    }

    @Test
    fun smallOrSameSideSpansAreNotUsable() {
        val small = AxisCalibration(0f, 0.002f, -0.1f)
        assertFalse(small.positiveUsable(0.005f))
        assertTrue(small.negativeUsable(0.005f))
        assertEquals(0f, small.normalize(0.01f, 0.005f)) // lado inutilizável = sem evidência
        val sameSide = AxisCalibration(0f, 0.3f, 0.1f) // os dois extremos acima do neutro
        assertTrue(sameSide.positiveUsable(0.03f))
        assertFalse(sameSide.negativeUsable(0.03f))
        assertFalse(sameSide.isComplete(0.03f))
    }

    @Test
    fun collectorTakesMediansOfBothVariantsAndRejectsBlinks() {
        val c = collect(calibrationSeries(seed = 3L, blinksPerMinute = 30.0))
        assertEquals(DirectionCalibrationCollector.State.DONE, c.state)
        val cal = assertNotNull(c.result)
        val h = cal.irisOnly.horizontal
        val vi = cal.irisOnly.vertical
        assertTrue(abs(h.neutral) < 0.01f && abs(h.positive - AMPLITUDE) < 0.01f && abs(h.negative + AMPLITUDE) < 0.01f, "$h")
        assertTrue(abs(vi.neutral - BIAS_Y) < 0.01f && abs(vi.positiveSpan - AMPLITUDE) < 0.015f, "$vi")
        val blend = assertNotNull(cal.blendshapes)
        val vb = blend.vertical
        // Gerador: blendshape = clamp01(2·olhar). Centro −0,08 → −0,16; cima +0,07 → +0,14; baixo −0,23 → −0,46.
        assertTrue(abs(vb.neutral + 0.16f) < 0.03f && abs(vb.positive - 0.14f) < 0.03f && abs(vb.negative + 0.46f) < 0.03f, "$vb")
        assertEquals(cal.irisOnly.horizontal, blend.horizontal)
    }

    @Test
    fun collectorRedoesTargetWithoutFaceAndFailsAfterMaxAttempts() {
        val c = DirectionCalibrationCollector()
        var ts = 0L
        fun feed(millis: Long, make: (Long) -> FaceFeatures) {
            val end = ts + millis * 1_000_000L
            while (ts < end) {
                c.onFrame(make(ts))
                ts += FRAME_NANOS_30FPS
            }
        }
        feed(2_100) { face(it) } // centro ok
        assertEquals(Direction.UP, c.currentTarget)
        feed(1_600) { FaceFeatures.noFace(it) } // cima sem rosto → refaz
        assertEquals(Direction.UP, c.currentTarget)
        assertEquals(2, c.attempt)
        feed(1_600) { face(it, open = 0.02f, blink = 0.9f) } // olhos fechados → refaz de novo
        assertEquals(3, c.attempt)
        feed(1_600) { FaceFeatures.noFace(it) }
        assertEquals(DirectionCalibrationCollector.State.FAILED, c.state)
        assertNull(c.result)
    }

    @Test
    fun collectorFollowsTargetOrderAndProgress() {
        val c = DirectionCalibrationCollector()
        assertEquals(listOf(Direction.CENTER, Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT), c.targets)
        c.onFrame(face(0))
        c.onFrame(face(1_000_000_000L))
        assertTrue(abs(c.progress - 0.5f) < 1e-3f)
        assertEquals(Direction.CENTER, c.currentTarget)
    }

    @Test
    fun collectorStoresNeutralNoiseOpennessAndBlink() {
        val cal = assertNotNull(collect(calibrationSeries(seed = 4L, blinksPerMinute = 30.0)).result)
        // Ruído do gerador: σ = 0,01 por eixo → MAD ≈ 0,0067.
        val mad = cal.irisOnly.horizontal.neutralMad
        assertTrue(mad in 0.004f..0.01f, "MAD h $mad")
        assertTrue(cal.irisOnly.vertical.neutralMad in 0.004f..0.01f)
        assertTrue(assertNotNull(cal.blendshapes).vertical.neutralMad.isFinite())
        assertEquals(0.30f, cal.neutralOpenness, 1e-4f)
        assertEquals(0.05f, cal.neutralBlink, 1e-4f)
        // Amplitude mínima efetiva sobe com a MAD (3×), mas a amplitude real (0,15) segue utilizável.
        assertTrue(cal.irisOnly.horizontal.minSpanFor(0.005f) > 0.012f)
        assertTrue(cal.irisOnly.horizontal.isComplete(cal.irisOnly.horizontal.minSpanFor(0.005f)))
    }

    @Test
    fun collectorKeepsDownTargetWithPartiallyClosedLid() {
        val c = DirectionCalibrationCollector()
        var ts = 0L
        fun feed(millis: Long, make: (Long) -> FaceFeatures) {
            val end = ts + millis * 1_000_000L
            while (ts < end) {
                c.onFrame(make(ts))
                ts += FRAME_NANOS_30FPS
            }
        }
        feed(2_100) { face(it, open = 0.30f, blink = 0.05f) }
        feed(1_600) { face(it, irisY = 0.1f) }
        // Olhando para baixo: pálpebra a 0,09 e eyeBlink 0,5 (o limite fixo rejeitaria todos os quadros).
        feed(1_600) { face(it, irisY = -0.1f, down = 0.6f, open = 0.09f, blink = 0.5f) }
        assertEquals(Direction.LEFT, c.currentTarget)
        assertEquals(1, c.attempt)
        feed(1_600) { face(it, irisX = -0.1f) }
        feed(1_600) { face(it, irisX = 0.1f) }
        assertEquals(DirectionCalibrationCollector.State.DONE, c.state)
        val cal = assertNotNull(c.result)
        assertEquals(-0.1f, cal.irisOnly.vertical.negative, 1e-4f)
        assertEquals(0.30f, cal.neutralOpenness, 1e-4f)
    }

    @Test
    fun madRaisesMinimumSpan() {
        val a = AxisCalibration(0f, 0.008f, -0.1f, neutralMad = 0.004f)
        assertEquals(0.012f, a.minSpanFor(0.005f), 1e-6f)
        assertEquals(0.005f, AxisCalibration(0f, 0.008f, -0.1f).minSpanFor(0.005f))
        assertFalse(a.positiveUsable(a.minSpanFor(0.005f)))
        assertTrue(a.positiveUsable(0.005f))
    }
}
