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

class PoseCompensationTest {
    private val pose = NeutralPose(headYaw = 2f, headPitch = -3f, headZ = 45f, faceX = 0.05f, faceY = -0.1f)

    /** Extremos a ~10° pela íris (0,06 / 0,35 rad): o ganho dos blendshapes usa o piso de 12°. */
    private val calibration = DirectionCalibration(
        blendshapes = VariantCalibration(AxisCalibration(0f, 0.2f, -0.2f), AxisCalibration(0f, 0.2f, -0.2f), HorizontalSource.BLENDSHAPES),
        irisOnly = VariantCalibration(AxisCalibration(0f, 0.06f, -0.06f), AxisCalibration(0f, 0.06f, -0.06f)),
        neutralOpenness = 0.3f, neutralBlink = 0.05f,
        neutralPose = pose,
    )
    private val on = CalibratedDirectionEstimator.Config(poseCompensation = true)
    private val instant = on.copy(poseParams = PoseCompensationParams(smoothingMillis = 0L, deadZone = 0f))

    private fun at(i: Int, yaw: Float = 2f, pitch: Float = -3f, z: Float = 45f, x: Float = 0.05f, y: Float = -0.1f, base: FaceFeatures = face(0L, up = 0f, down = 0f)) =
        base.copy(tsNanos = i * FRAME_NANOS_30FPS, headYaw = yaw, headPitch = pitch, headZ = z, faceX = x, faceY = y)

    private fun estimator(variant: SignalVariant, config: CalibratedDirectionEstimator.Config = on, cal: DirectionCalibration = calibration) =
        CalibratedDirectionEstimator(cal, variant, config)

    @Test
    fun offOrWithoutNeutralPoseIsIdenticalToToday() {
        val frames = calibrationSeries(5L).mapIndexed { i, f -> if (f.facePresent) f.copy(headYaw = 8f, headZ = 60f, faceX = 0.2f + i * 1e-4f) else f }
        for (v in SignalVariant.entries) for (filter in SignalFilter.entries) {
            val plain = CalibratedDirectionEstimator.Config(signalFilter = filter)
            val today = estimator(v, plain, calibration.copy(neutralPose = null))
            val off = estimator(v, plain)
            val oldCalibration = estimator(v, plain.copy(poseCompensation = true), calibration.copy(neutralPose = null))
            assertFalse(off.compensatesPose || oldCalibration.compensatesPose)
            for (f in frames) {
                val expected = today.update(f)
                for (e in listOf(off, oldCalibration)) {
                    assertEquals(expected, e.update(f))
                    assertEquals(today.lastNormalizedVertical, e.lastNormalizedVertical)
                    assertEquals(0f, e.lastPoseShiftHorizontal)
                }
            }
        }
    }

    @Test
    fun headTurnedShiftsNeutralToTheOtherSide() {
        for (v in SignalVariant.entries) {
            val e = estimator(v, instant)
            e.update(at(0))
            assertEquals(0f, e.lastPoseShiftHorizontal)
            assertEquals(0f, e.lastPoseShiftVertical)
            e.update(at(1, yaw = 7f))
            assertTrue(e.lastPoseShiftHorizontal < -0.1f, "$v: cabeça à direita põe o olho à esquerda na órbita (${e.lastPoseShiftHorizontal})")
            assertEquals(0f, e.lastPoseShiftVertical)
            e.update(at(2, pitch = -8f))
            assertTrue(e.lastPoseShiftVertical > 0.1f, "$v: queixo abaixado põe o olho para cima na órbita")
        }
        // Blendshapes: ganho = 0,2 por 12°; 5° de cabeça = 5/12 do extremo.
        val e = estimator(SignalVariant.BLENDSHAPES, instant)
        e.update(at(0, yaw = 7f))
        assertTrue(abs(e.lastPoseShiftHorizontal + 5f / 12f) < 1e-3f, "${e.lastPoseShiftHorizontal}")
    }

    @Test
    fun phoneTiltedInPlaceNeedsNoCorrection() {
        // Celular inclina 6°: ângulo da cabeça e direção do rosto na imagem mudam juntos (tan 6° em unidades de faceY).
        val y0 = kotlin.math.atan(-(-0.1f) * TAN) // direção da câmera vista do olho
        val y1 = -kotlin.math.tan(y0 - 6f * RAD) / TAN
        for (v in SignalVariant.entries) {
            val e = estimator(v, instant)
            e.update(at(0, pitch = -9f, y = y1))
            assertTrue(abs(e.lastPoseShiftVertical) < 1e-3f, "$v: ${e.lastPoseShiftVertical}")
        }
    }

    @Test
    fun distanceOnlyMattersWhenScreenCenterIsKnown() {
        for (v in SignalVariant.entries) {
            val unknown = estimator(v, instant)
            unknown.update(at(0, z = 70f))
            assertEquals(0f, unknown.lastPoseShiftVertical)
            val portrait = estimator(v, instant.copy(poseParams = PoseCompensationParams.forScreen(15f, 0).copy(smoothingMillis = 0L, deadZone = 0f)))
            portrait.update(at(0, z = 70f))
            assertTrue(portrait.lastPoseShiftVertical > 0.05f, "$v: de longe, o centro abaixo da câmera fica menos abaixo")
            assertEquals(0f, portrait.lastPoseShiftHorizontal)
        }
    }

    @Test
    fun screenCenterFollowsRotation() {
        fun center(rotation: Int, height: Float = 16f) = PoseCompensationParams.forScreen(height, rotation).let { it.screenCenterRightCm to it.screenCenterUpCm }
        assertEquals(0f to -8f, center(0))
        assertEquals(8f to 0f, center(90))
        assertEquals(0f to 8f, center(180))
        assertEquals(-8f to 0f, center(270))
        assertEquals(PoseCompensationParams(), PoseCompensationParams.forScreen(Float.NaN, 0).copy(screenCenterUpCm = 0f))
    }

    @Test
    fun rawSignalWithInvertedSideIsCorrectedToTheSameSide() {
        fun flip(a: AxisCalibration) = AxisCalibration(a.neutral, a.negative, a.positive, a.neutralMad)
        fun flip(c: VariantCalibration) = c.copy(horizontal = flip(c.horizontal), vertical = flip(c.vertical))
        val inverted = calibration.copy(blendshapes = flip(calibration.blendshapes!!), irisOnly = flip(calibration.irisOnly))
        for (v in SignalVariant.entries) {
            val a = estimator(v, instant)
            val b = estimator(v, instant, inverted)
            val f = at(0, yaw = 6f, pitch = -6f, x = 0.1f)
            a.update(f)
            b.update(f)
            assertEquals(a.lastPoseShiftHorizontal, b.lastPoseShiftHorizontal)
            assertEquals(a.lastPoseShiftVertical, b.lastPoseShiftVertical)
        }
    }

    @Test
    fun correctionIsLimitedAndWeakAxisIsNotCorrected() {
        for (v in SignalVariant.entries) {
            val e = estimator(v, instant)
            e.update(at(0, yaw = 80f, pitch = -80f))
            assertTrue(abs(e.lastPoseShiftHorizontal) <= 1.2501f && abs(e.lastPoseShiftVertical) <= 1.2501f)
        }
        val weak = AxisCalibration(0f, 0.001f, -0.001f)
        val e = estimator(SignalVariant.IRIS_ONLY, instant, calibration.copy(irisOnly = calibration.irisOnly.copy(horizontal = weak)))
        e.update(at(0, yaw = 20f))
        assertEquals(0f, e.lastPoseShiftHorizontal)
    }

    @Test
    fun deadZoneIgnoresSmallChangesWithoutAStepAtItsEdge() {
        // Ganho dos blendshapes: 12° = 1 extremo; zona morta de 0,1 = 1,2°.
        val config = on.copy(poseParams = PoseCompensationParams(smoothingMillis = 0L))
        val e = estimator(SignalVariant.BLENDSHAPES, config)
        for ((degrees, expected) in listOf(1.1f to 0f, 1.3f to 0.1f / 12f, 4.2f to 0.25f, -4.2f to -0.25f)) {
            e.update(at(0, yaw = 2f + degrees))
            assertTrue(abs(e.lastPoseShiftHorizontal + expected) < 1e-3f, "$degrees° → ${e.lastPoseShiftHorizontal}")
        }
    }

    @Test
    fun poseSpikeIsSmoothedAndMissingPoseHoldsTheLastCorrection() {
        val e = estimator(SignalVariant.BLENDSHAPES)
        for (i in 0 until 30) assertEquals(Direction.CENTER, e.update(at(i)).direction)
        // Um quadro com a pose errada em 12° (um extremo inteiro) não chega perto do limiar.
        e.update(at(30, yaw = 14f))
        assertTrue(abs(e.lastPoseShiftHorizontal) < 0.25f, "${e.lastPoseShiftHorizontal}")
        for (i in 31 until 90) e.update(at(i, yaw = 7f))
        val settled = e.lastPoseShiftHorizontal
        assertTrue(abs(settled + 5f / 12f - 0.1f) < 0.01f, "$settled") // descontada a zona morta
        for (i in 90 until 150) {
            e.update(at(i, yaw = Float.NaN, pitch = Float.NaN, z = Float.NaN))
            assertEquals(settled, e.lastPoseShiftHorizontal)
        }
    }

    @Test
    fun blinkFreezesAndFaceLossOrLongClosureRestarts() {
        val closed = face(0L, up = 0f, down = 0f, open = 0.02f, blink = 0.9f)
        val e = estimator(SignalVariant.BLENDSHAPES)
        for (i in 0 until 60) e.update(at(i, yaw = 7f))
        val before = e.lastPoseShiftHorizontal
        for (i in 60 until 65) { // piscada de ~170 ms com a pose estragada
            assertEquals(Direction.UNKNOWN, e.update(at(i, yaw = 25f, base = closed)).direction)
            assertEquals(before, e.lastPoseShiftHorizontal)
        }
        // Ao reabrir, o tempo fechado não conta: o 1º quadro pesa como um quadro só.
        e.update(at(65, yaw = 14f))
        assertTrue(abs(e.lastPoseShiftHorizontal - before) < 0.15f, "$before → ${e.lastPoseShiftHorizontal}")

        for (i in 66 until 90) e.update(at(i, yaw = 7f, base = closed)) // 800 ms fechado
        e.update(at(90, yaw = 2f))
        assertEquals(0f, e.lastPoseShiftHorizontal, "recomeça na pose atual, sem arrastar a antiga")

        for (i in 91 until 120) e.update(at(i, yaw = 7f))
        e.update(FaceFeatures.noFace(120 * FRAME_NANOS_30FPS))
        assertEquals(0f, e.lastPoseShiftHorizontal)
        e.update(at(121, yaw = 2f))
        assertEquals(0f, e.lastPoseShiftHorizontal)
    }

    @Test
    fun collectorKeepsOnlyMedianPoseOfTheCenter() {
        fun collected(change: (Int, FaceFeatures) -> FaceFeatures): DirectionCalibration =
            assertNotNull(collect(calibrationSeries(3L).mapIndexed(change)).result)
        // Centro = 2 s; os quadros antes de 0,5 s não contam, nem a cabeça nos outros alvos; valor absurdo isolado some.
        val cal = collected { i, f ->
            when {
                !f.facePresent -> f
                i < 15 || i >= 60 -> f.copy(headYaw = 40f, headPitch = 40f, headZ = 90f, faceX = 1f, faceY = 1f)
                i % 10 == 0 -> f.copy(headYaw = -60f, headPitch = 60f, headZ = 5f, faceX = -1f, faceY = 1f)
                else -> f.copy(headYaw = 2f, headPitch = -3f, headZ = 45f, faceX = 0.05f, faceY = -0.1f)
            }
        }
        assertEquals(pose, cal.neutralPose)
        assertNull(collected { _, f -> f.copy(headYaw = Float.NaN) }.neutralPose, "sem pose, sem compensação")
        assertNull(collected { i, f -> if (i % 3 == 0) f else f.copy(headZ = Float.NaN) }.neutralPose, "pose em menos da metade")
    }

    private companion object {
        const val RAD = 0.017453292f
        /** Tangente por unidade de `faceX`: campo de 63° no lado menor, como o MediaPipe supõe. */
        val TAN = 2f * kotlin.math.tan(31.5f * RAD)
    }
}
