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
        feed(1_600) { face(it, open = 0.02f) } // olhos fechados → refaz de novo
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
}
