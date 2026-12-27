package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PositionChangeTest {
    private val from = NeutralPose(headYaw = 3f, headPitch = 12f, headZ = 40f, faceX = 0.02f, faceY = -0.1f)

    private fun frame(yaw: Float = 3f, pitch: Float = 12f, z: Float = 40f, x: Float = 0.02f, y: Float = -0.1f) =
        FaceFeatures.noFace(0L).copy(facePresent = true, headYaw = yaw, headPitch = pitch, headRoll = 0f, headZ = z, faceX = x, faceY = y)

    /** O lugar do rosto na imagem que muda a direção da câmera em [degrees] a partir de [face]. */
    private fun slid(face: Float, degrees: Float): Float {
        val k = kotlin.math.atan(face * PoseCompensation.TAN_PER_FACE_UNIT) + degrees * (PI / 180.0).toFloat()
        return tan(k) / PoseCompensation.TAN_PER_FACE_UNIT
    }

    @Test
    fun headTurnAndPhoneSlideCountTheSame() {
        assertEquals(7f, PositionChange.sideDegrees(frame(yaw = 10f), from), 0.01f)
        assertEquals(7f, PositionChange.sideDegrees(frame(x = slid(0.02f, 7f)), from), 0.01f)
        assertEquals(-9f, PositionChange.heightDegrees(frame(pitch = 3f), from), 0.01f)
        assertEquals(-9f, PositionChange.heightDegrees(frame(y = slid(-0.1f, -9f)), from), 0.01f)
    }

    @Test
    fun phoneTiltedInPlaceDoesNotCount() {
        val tilted = frame(yaw = 13f, x = slid(0.02f, -10f), pitch = 2f, y = slid(-0.1f, 10f))
        assertTrue(abs(PositionChange.sideDegrees(tilted, from)) < 0.01f && abs(PositionChange.heightDegrees(tilted, from)) < 0.01f)
        assertTrue(PositionChange.isWithin(PositionLimits.BACK, tilted, from))
    }

    @Test
    fun eachAxisLeavesOnBothSides() {
        val l = PositionLimits.LEAVE
        for (sign in listOf(-1f, 1f)) {
            assertTrue(PositionChange.isWithin(l, frame(yaw = 3f + sign * 4.9f), from))
            assertFalse(PositionChange.isWithin(l, frame(yaw = 3f + sign * 5.1f), from))
            assertTrue(PositionChange.isWithin(l, frame(pitch = 12f + sign * 7.9f), from))
            assertFalse(PositionChange.isWithin(l, frame(pitch = 12f + sign * 8.1f), from))
            assertTrue(PositionChange.isWithin(l, frame(z = 40f * (1f + sign * 0.19f)), from))
            assertFalse(PositionChange.isWithin(l, frame(z = 40f * (1f + sign * 0.21f)), from))
        }
    }

    @Test
    fun withoutPoseItIsNeverInPlace() {
        assertFalse(PositionChange.isWithin(PositionLimits.RECENTER, FaceFeatures.noFace(0L), from))
        assertFalse(PositionChange.isWithin(PositionLimits.RECENTER, frame(yaw = Float.NaN), from))
        assertFalse(PositionChange.isWithin(PositionLimits.RECENTER, frame(), from.copy(headZ = Float.NaN)))
    }

    @Test
    fun adviceNamesTheWorstTilt() {
        assertNull(PhoneAdvice.of(10f, 14.9f, -14f))
        assertNull(PhoneAdvice.of(Float.NaN, Float.NaN, Float.NaN))
        assertEquals(PhoneAdvice.LOW, PhoneAdvice.of(16f, 22f, 0f))
        assertEquals(PhoneAdvice.HIGH, PhoneAdvice.of(0f, -20f, 3f))
        assertEquals(PhoneAdvice.ASIDE, PhoneAdvice.of(-25f, 20f, 0f))
        assertEquals(PhoneAdvice.CROOKED, PhoneAdvice.of(0f, Float.NaN, -18f))
    }
}
