package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeadEffectTest {
    private val eye = ExactEye()

    private fun near(expected: Float, actual: Float, tolerance: Float = 0.002f) =
        assertTrue(abs(expected - actual) <= tolerance, "esperado $expected, veio $actual")

    @Test
    fun learnsTheSlopeOfAnExactGeometryOnBothAxes() {
        for (shift in listOf(0f, 0.05f)) { // o centro desses quadros não interessa
            val m = eye.motion(shift = shift)
            val e = assertNotNull(m.effect())
            near(eye.headH, e.horizontalPerRadian)
            near(eye.headV, e.verticalPerRadian)
        }
    }

    /** Cabeça virada com a câmera parada e celular andado com a cabeça parada são a mesma coisa para a íris. */
    @Test
    fun headTurnAndPhoneSlideAreTheSameAngle() {
        val turned = HeadMotion()
        for (i in 0 until 120) turned.onFrame(eye.frame(i, 8 * ExactEye.triangle(i / 60f), 8 * ExactEye.triangle(i / 45f), 0f, 0f))
        near(eye.headH, assertNotNull(turned.effect()).horizontalPerRadian)
        near(eye.headV, assertNotNull(turned.effect()).verticalPerRadian)
    }

    @Test
    fun withoutVariationOnBothAxesThereIsNoSlope() {
        assertNull(eye.motion(0f, 0f).effect())
        assertNull(eye.motion(horizontal = 0.12f, vertical = 0f).effect())
        assertNull(eye.motion(horizontal = 0f, vertical = 0.12f).effect())
        // Celular girado junto com o rosto: yaw e posição mudam, H − K não.
        val together = HeadMotion()
        for (i in 0 until 240) {
            val face = 0.12f * ExactEye.triangle(i / 60f)
            val degrees = -(ExactEye.headMinusCamera(0f, 0f, face, 0f).first * 180 / kotlin.math.PI).toFloat()
            assertTrue(together.onFrame(eye.frame(i, degrees, degrees, face, face)))
        }
        assertTrue(together.horizontalSpanDegrees < 0.01f && together.verticalSpanDegrees < 0.01f)
        assertFalse(together.hasEnough)
        assertNull(together.effect())
        assertNull(HeadMotion().effect())
    }

    @Test
    fun enoughIsSixDegreesOnBothAxesAndSixtyFrames() {
        fun turning(frames: Int, degrees: Float) = HeadMotion().also { m ->
            // Metade em cada ponta: p10 a p90 = a volta inteira.
            for (i in 0 until frames) m.onFrame(eye.frame(i, if (i % 2 == 0) 0f else degrees, if (i % 4 < 2) 0f else degrees, 0f, 0f))
        }
        assertTrue(turning(60, 6.01f).hasEnough)
        assertFalse(turning(59, 6.01f).hasEnough)
        assertFalse(turning(60, 5.99f).hasEnough)
        near(6.01f, turning(60, 6.01f).horizontalSpanDegrees)
    }

    @Test
    fun badFramesAreRejectedAndTheBufferIsFixed() {
        val m = HeadMotion(neutralOpenness = 0.3f, neutralBlink = 0.05f, config = HeadMotion.Config(capacity = 60))
        val good = eye.frame(0, 0f, 0f, 0f, 0f)
        val bad = listOf(
            FaceFeatures.noFace(0L), good.copy(openLeft = 0.02f, openRight = 0.02f, eyeBlinkLeft = 0.9f, eyeBlinkRight = 0.9f),
            good.copy(qualityFlags = QualityFlags.IRIS_UNRELIABLE), good.copy(headYaw = Float.NaN), good.copy(faceY = Float.NaN),
            good.copy(irisLeftX = Float.NaN, irisRightX = Float.NaN),
        )
        for (f in bad) assertFalse(m.onFrame(f))
        assertEquals(bad.size, m.rejected)
        assertEquals(0, m.accepted)
        m.clear()
        repeat(200) { m.onFrame(good.copy(tsNanos = it * 40_000_000L)) }
        assertEquals(60, m.accepted)
        assertEquals(59 * 40L, m.acceptedMillis)
        m.clear()
        m.onFrame(good)
        m.onFrame(good.copy(tsNanos = 5_000_000_000L)) // câmera parada 5 s não é tempo aceito
        assertEquals(100L, m.acceptedMillis)
    }
}
