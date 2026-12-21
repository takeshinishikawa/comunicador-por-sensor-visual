package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProvisionalDirectionEstimatorTest {
    private fun face(
        irisX: Float = 0f,
        irisY: Float = 0f,
        up: Float = 0.1f,
        down: Float = 0.1f,
        blend: Boolean = true,
        open: Float = 0.3f,
        blink: Float = 0.05f,
        ts: Long = 1,
    ): FaceFeatures {
        val nan = Float.NaN
        fun b(v: Float) = if (blend) v else nan
        return FaceFeatures(
            tsNanos = ts, facePresent = true,
            irisLeftX = irisX, irisLeftY = irisY, irisRightX = irisX, irisRightY = irisY,
            openLeft = open, openRight = open, hasBlendshapes = blend,
            eyeLookInLeft = b(0f), eyeLookOutLeft = b(0f), eyeLookUpLeft = b(up), eyeLookDownLeft = b(down),
            eyeLookInRight = b(0f), eyeLookOutRight = b(0f), eyeLookUpRight = b(up), eyeLookDownRight = b(down),
            eyeBlinkLeft = b(blink), eyeBlinkRight = b(blink),
            headYaw = 0f, headPitch = 0f, headRoll = 0f, headZ = 45f,
            irisDiameterPx = 12f, faceLuma = nan, qualityFlags = QualityFlags.NONE,
        )
    }

    @Test
    fun fourDirectionsAndCenter() {
        val e = ProvisionalDirectionEstimator()
        assertEquals(Direction.CENTER, e.update(face()).direction)
        assertEquals(Direction.RIGHT, e.update(face(irisX = 0.12f)).direction)
        e.reset()
        assertEquals(Direction.LEFT, e.update(face(irisX = -0.12f)).direction)
        e.reset()
        assertEquals(Direction.UP, e.update(face(up = 0.6f, down = 0.05f)).direction)
        e.reset()
        assertEquals(Direction.DOWN, e.update(face(up = 0.0f, down = 0.6f)).direction)
    }

    @Test
    fun hysteresisHoldsBetweenExitAndEnter() {
        val e = ProvisionalDirectionEstimator()
        assertEquals(Direction.CENTER, e.update(face(irisX = 0.06f)).direction) // abaixo da entrada
        assertEquals(Direction.RIGHT, e.update(face(irisX = 0.09f)).direction)
        assertEquals(Direction.RIGHT, e.update(face(irisX = 0.06f)).direction) // acima da saída: segura
        assertEquals(Direction.CENTER, e.update(face(irisX = 0.04f)).direction) // abaixo da saída: solta
    }

    @Test
    fun strongerAxisWinsWhenEntering() {
        val e = ProvisionalDirectionEstimator()
        // h normalizado 1,25 vs v normalizado 2,0 → UP.
        assertEquals(Direction.UP, e.update(face(irisX = 0.10f, up = 0.6f, down = 0.1f)).direction)
    }

    @Test
    fun withoutBlendshapesUsesIrisVertical() {
        val e = ProvisionalDirectionEstimator()
        assertEquals(Direction.UP, e.update(face(irisY = 0.07f, blend = false)).direction)
        e.reset()
        assertEquals(Direction.DOWN, e.update(face(irisY = -0.07f, blend = false)).direction)
    }

    @Test
    fun closedEyesOrNoFaceAreUnknownAndResetToCenter() {
        val e = ProvisionalDirectionEstimator()
        assertEquals(Direction.RIGHT, e.update(face(irisX = 0.12f)).direction)
        assertEquals(Direction.UNKNOWN, e.update(face(irisX = 0.12f, blink = 0.9f)).direction)
        assertEquals(Direction.UNKNOWN, e.update(face(open = 0.02f, blend = false)).direction)
        assertEquals(Direction.UNKNOWN, e.update(FaceFeatures.noFace(5)).direction)
        assertEquals(Direction.CENTER, e.update(face(irisX = 0.06f)).direction) // não lembra o RIGHT anterior
    }

    @Test
    fun confidenceInRangeAndSignalsExposed() {
        val e = ProvisionalDirectionEstimator()
        val s = e.update(face(irisX = 0.2f, ts = 77))
        assertEquals(77, s.tsNanos)
        assertTrue(s.confidence in 0f..1f)
        assertEquals(0.2f, e.lastHorizontal)
        assertEquals(0f, e.lastVertical)
    }
}
