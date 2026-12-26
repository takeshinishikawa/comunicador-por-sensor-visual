package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Quadros feitos à mão com o vertical direto em frações do extremo; repouso realista fica em `:tools:replay`. */
class RestCenteringTest {
    private val unit = DirectionCalibration(
        blendshapes = null,
        irisOnly = VariantCalibration(AxisCalibration(0f, 0.1f, -0.1f), AxisCalibration(0f, 0.1f, -0.1f)),
    )

    private class Rig(calibration: DirectionCalibration, config: CalibratedDirectionEstimator.Config) {
        val estimator = CalibratedDirectionEstimator(calibration, SignalVariant.IRIS_ONLY, config)
        private var ts = 0L
        private var frame = 0

        /** Olha para [vertical] por [millis], tremendo ±[tremor]; devolve a direção no fim. */
        fun look(vertical: Float, millis: Long, tremor: Float = 0.02f, horizontal: Float = 0f): Direction {
            var out = Direction.UNKNOWN
            repeat((millis * 30 / 1000).toInt()) {
                val v = vertical + if (frame++ % 2 == 0) tremor else -tremor
                out = feed(face(ts, irisX = horizontal / 10, irisY = v / 10))
            }
            return out
        }

        fun blink(millis: Long) = repeat((millis * 30 / 1000).toInt()) { feed(face(ts, irisY = -0.1f, open = 0.02f, blink = 0.9f)) }
        fun noFace(millis: Long) = repeat((millis * 30 / 1000).toInt()) { feed(FaceFeatures.noFace(ts)) }
        private fun feed(f: FaceFeatures): Direction = estimator.update(f).direction.also { ts += FRAME_NANOS_30FPS }
        val vertical: Float get() = estimator.lastNormalizedVertical
    }

    private fun rig(config: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(restCentering = RestCenteringParams())) = Rig(unit, config)

    @Test
    fun skewedRestBecomesTheCenterAndTheCalibratedValueStaysVisible() {
        for (skew in listOf(0.4f, -0.4f)) {
            val r = rig()
            r.look(skew, 10_000)
            assertTrue(abs(r.vertical) < 0.12f, "desvio $skew: ${r.vertical}")
            assertEquals(skew, r.estimator.lastVerticalFromCalibration, 0.03f)
        }
    }

    @Test
    fun offChangesNothing() {
        val r = rig(CalibratedDirectionEstimator.Config())
        r.look(0.4f, 10_000)
        assertEquals(0.4f, r.vertical, 0.03f)
        assertEquals(r.vertical, r.estimator.lastVerticalFromCalibration)
    }

    /** Sem a escala, o extremo do lado do desvio viraria 0,6 e ninguém mais alcançaria os 0,75 exigidos. */
    @Test
    fun bothExtremesStayReachableAfterSkewedRest() {
        for (skew in listOf(0.4f, -0.4f)) for (side in listOf(1f, -1f)) for (reach in listOf(1f, 0.8f)) {
            val r = rig()
            r.look(skew, 60_000)
            assertEquals(if (side > 0) Direction.UP else Direction.DOWN, r.look(side * reach, 1_000), "desvio $skew lado $side alcance $reach")
            assertTrue(abs(r.vertical) >= 0.75f, "desvio $skew lado $side alcance $reach: ${r.vertical}")
        }
    }

    /** Quem fica abaixo da exigência sem a correção não passa a alcançá-la, no lado para o qual descansa. */
    @Test
    fun theSkewedSideNeverGetsEasierThanWithoutCentering() {
        val r = rig()
        r.look(0.4f, 60_000)
        r.look(0.7f, 500, tremor = 0f)
        assertTrue(r.vertical < 0.75f, "${r.vertical}")
    }

    @Test
    fun noisyRestAsksForAStrongerLook() {
        fun seenAfter(tremor: Float) = rig().run { look(0.3f, 60_000, tremor); look(0.8f, 200, tremor = 0f); vertical }
        val quiet = seenAfter(0.02f)
        val noisy = seenAfter(0.19f)
        assertTrue(quiet > 0.75f && noisy < 0.6f, "quieto $quiet, ruidoso $noisy")
    }

    /** "Sim" repetido e campainha (~3 s): escolher de propósito não puxa o centro, forte ou a 80%. */
    @Test
    fun deliberateLooksDoNotPullTheCenter() {
        for (reach in listOf(1f, 0.8f)) {
            val r = rig()
            r.look(0f, 5_000)
            repeat(20) { r.look(reach, 2_000); r.look(0f, 2_500) }
            r.look(reach, 4_000)
            assertEquals(reach, r.vertical, 0.05f)
        }
    }

    /** Mudou de posição além da janela: o centro espera ~8 s (podia ser escolha) e depois vai atrás, até o limite. */
    @Test
    fun aRealChangeOfPositionIsAbsorbedUpToTheCap() {
        val r = rig()
        r.look(0f, 10_000)
        r.look(0.6f, 7_000)
        assertEquals(0.6f, r.vertical, 0.05f)
        assertEquals(Direction.CENTER, r.look(0.6f, 10_000))
        val far = rig()
        far.look(-2f, 60_000)
        far.look(0f, 34)
        assertEquals(0.5f, far.vertical, 0.05f) // o centro parou em -0,5
    }

    @Test
    fun lookingSidewaysDoesNotMoveTheCenter() {
        val r = rig()
        r.look(0f, 10_000)
        r.look(0.4f, 20_000, horizontal = 1f)
        r.look(0f, 100)
        assertEquals(0f, r.vertical, 0.05f)
    }

    @Test
    fun blinkAndLostFaceKeepTheCenterAndResetForgetsIt() {
        val r = rig()
        r.look(0.4f, 20_000)
        r.blink(250)
        r.look(0.4f, 100)
        assertTrue(abs(r.vertical) < 0.12f, "piscada: ${r.vertical}")
        r.noFace(5_000)
        r.look(0.4f, 100)
        assertTrue(abs(r.vertical) < 0.12f, "rosto perdido: ${r.vertical}")
        r.estimator.reset()
        r.look(0.4f, 34)
        assertEquals(0.4f, r.vertical, 0.05f)
    }
}
