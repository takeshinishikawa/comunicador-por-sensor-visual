package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.core.model.ScreenPoint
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

    /** Uma posição parada de 2,2 s, com carimbos longe de múltiplos de 0,5 s. */
    private fun position(faceX: Float, faceY: Float, startMillis: Long, frames: Int = 67) = HeadMotion().also { m ->
        for (i in 0 until frames) m.onFrame(eye.frame(0, 0f, 0f, faceX, faceY).copy(tsNanos = startMillis * 1_000_000L + i * FRAME_NANOS_30FPS))
    }

    @Test
    fun appendJoinsCompletePositionsAndNothingElse() {
        val parts = listOf(position(-0.18f, -0.18f, 1_130), position(0.18f, 0.18f, 9_770))
        val all = HeadMotion(config = HeadMotion.Config(minMillis = 4_000))
        assertTrue(all.append(parts[0]))
        assertFalse(all.hasEnough)
        position(0.3f, -0.3f, 5_000) // jogada fora: ninguém a junta
        assertTrue(all.append(parts[1]))
        assertEquals(134, all.accepted)
        assertEquals(parts.sumOf { it.acceptedMillis }, all.acceptedMillis) // os 6 s entre as duas não contam
        near(eye.headH, assertNotNull(all.effect()).horizontalPerRadian)

        // Quadros entregues depois continuam a contagem.
        assertTrue(all.onFrame(eye.frame(0, 0f, 0f, 0f, 0f).copy(tsNanos = 60_000_000_000L)))
        assertEquals(parts.sumOf { it.acceptedMillis }, all.acceptedMillis)
        val rejecting = HeadMotion().also { it.onFrame(FaceFeatures.noFace(0L)) }
        assertTrue(all.append(rejecting))
        assertEquals(135, all.accepted)
        assertEquals(1, all.rejected)
        assertTrue(all.onFrame(eye.frame(0, 0f, 0f, 0f, 0f).copy(tsNanos = 61_000_000_000L)))
        assertEquals(parts.sumOf { it.acceptedMillis }, all.acceptedMillis) // nem o que passou durante a junção

        val small = HeadMotion(config = HeadMotion.Config(capacity = 100))
        assertTrue(small.append(parts[0]))
        assertFalse(small.append(parts[1]))
        assertEquals(67, small.accepted)
        assertEquals(parts[0].acceptedMillis, small.acceptedMillis)
        small.clear()
        assertTrue(small.append(parts[1]))
    }

    /** Cada posição nas duas metades, e nenhum bloco de 0,5 s com duas posições (a média delas esconderia o erro). */
    @Test
    fun positionsStayWholeInTheErrorWhileMoving() {
        val target = GridTarget(0.5f, 0.5f)
        val centerH = eye.iris(PHONE_PORTRAIT.xCm(0.5f), PHONE_PORTRAIT.yCm(0.5f), 0f, 0f, 0f, 0f)
        val neutral = assertNotNull(HeadAngles.of(NeutralPose(0f, 0f, 45f, 0f, 0f)))
        fun read(s: GridPointSample) = ScreenPoint(
            PHONE_PORTRAIT.xCm(0.5f) + (s.median(GridSignals.H_IRIS) - centerH.first) / eye.perCmH,
            PHONE_PORTRAIT.yCm(0.5f) + (s.median(GridSignals.V_IRIS) - centerH.second) / eye.perCmV, 0f,
        )
        fun error(m: HeadMotion) = assertNotNull(m.errorWhileMoving(target, PHONE_PORTRAIT, neutral) { ::read })
        // Erros iguais em módulo e contrários: um bloco misturado daria menos que o de cada posição.
        val (h, v) = ExactEye.headMinusCamera(0f, 0f, 0.18f, 0.18f)
        val each = kotlin.math.hypot(eye.headH * h / eye.perCmH, eye.headV * v / eye.perCmV)
        for (frames in listOf(67, 70, 74)) {
            val all = HeadMotion()
            for (i in 0 until 4) all.append(position(if (i % 2 == 0) -0.18f else 0.18f, if (i % 2 == 0) -0.18f else 0.18f, 1_130L + i * 7_310, frames))
            near(each, error(all).beforeCm, 0.001f)
            near(0f, error(all).afterCm, 0.01f)
        }
        // Só duas posições: as duas têm de estar nas duas metades para haver variação em cada uma.
        val two = HeadMotion()
        two.append(position(-0.18f, -0.18f, 0))
        two.append(position(0.18f, 0.18f, 0))
        near(each, error(two).beforeCm, 0.001f)
    }
}
