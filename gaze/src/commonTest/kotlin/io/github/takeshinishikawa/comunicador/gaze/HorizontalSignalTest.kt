package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Eixo horizontal (L04 guiado): sinal de `eyeLookIn/Out` na convenção do ARKit, independência da convenção de lado
 * depois da calibração e escolha do sinal de maior amplitude para a variante com blendshapes.
 */
class HorizontalSignalTest {
    private fun ts(i: Int) = i * FRAME_NANOS_30FPS

    @Test
    fun blendshapeHorizontalFollowsArkitConvention() {
        // ARKit: eyeLookInLeft e eyeLookOutRight = olhar para a direita do usuário.
        val right = face(0, hBlend = 0.6f)
        assertEquals(0.6f, right.eyeLookInLeft)
        assertEquals(0.6f, right.eyeLookOutRight)
        assertTrue(DirectionSignals.horizontalBlendshapes(right) > 0.5f)
        val left = face(0, hBlend = -0.6f)
        assertTrue(DirectionSignals.horizontalBlendshapes(left) < -0.5f)
        assertEquals(0f, DirectionSignals.horizontalBlendshapes(face(0)))
        assertTrue(DirectionSignals.horizontalBlendshapes(face(0, blend = false)).isNaN())
    }

    @Test
    fun swappedEyeLabelsInvertTheWholeSignalWithoutCancelling() {
        // Se o modelo trocar "Left"/"Right" (olho direito rotulado como esquerdo), os dois olhos invertem juntos.
        val f = face(0, hBlend = 0.6f)
        val swapped = f.copy(
            eyeLookInLeft = f.eyeLookInRight, eyeLookOutLeft = f.eyeLookOutRight,
            eyeLookInRight = f.eyeLookInLeft, eyeLookOutRight = f.eyeLookOutLeft,
        )
        val a = DirectionSignals.horizontalBlendshapes(f)
        val b = DirectionSignals.horizontalBlendshapes(swapped)
        assertEquals(-a, b)
        assertTrue(abs(b) > 0.5f)
    }

    /** Calibração de um eixo horizontal com o alvo da direita em [right] e o da esquerda em [left]. */
    private fun calibration(right: Float, left: Float, neutral: Float = 0f) = DirectionCalibration(
        blendshapes = null,
        irisOnly = VariantCalibration(
            AxisCalibration(neutral, positive = right, negative = left, neutralMad = 0.001f),
            AxisCalibration(0f, positive = 0.1f, negative = -0.1f, neutralMad = 0.001f),
        ),
    )

    @Test
    fun usersRightIsRightWhateverTheRawSignConvention() {
        // Convenção do extrator (direita = +) e convenção invertida: a calibração por lado medido decide.
        for ((rightRaw, leftRaw) in listOf(0.08f to -0.08f, -0.08f to 0.08f)) {
            val est = CalibratedDirectionEstimator(calibration(rightRaw, leftRaw), SignalVariant.IRIS_ONLY)
            var last = Direction.UNKNOWN
            for (i in 0..15) last = est.update(face(ts(i), irisX = rightRaw)).direction
            assertEquals(Direction.RIGHT, last, "bruto da direita = $rightRaw")
            est.reset()
            for (i in 0..15) last = est.update(face(ts(i), irisX = leftRaw)).direction
            assertEquals(Direction.LEFT, last, "bruto da esquerda = $leftRaw")
        }
    }

    @Test
    fun choosesTheHorizontalWithTheLargerCalibratedSpan() {
        // Números do A56 em retrato: íris com faixa −0,016…+0,001 em torno de −0,008 (≈ 1,7× o mínimo de 0,005).
        val iris = AxisCalibration(-0.008f, positive = 0.001f, negative = -0.016f, neutralMad = 0.001f)
        val wideBlend = AxisCalibration(0.02f, positive = 0.35f, negative = -0.30f, neutralMad = 0.01f)
        assertEquals(HorizontalSource.BLENDSHAPES, DirectionCalibration.chooseHorizontal(iris, wideBlend).second)
        val narrowBlend = AxisCalibration(0.0f, positive = 0.04f, negative = -0.035f, neutralMad = 0.01f)
        assertEquals(HorizontalSource.IRIS, DirectionCalibration.chooseHorizontal(iris, narrowBlend).second)
        assertEquals(HorizontalSource.IRIS, DirectionCalibration.chooseHorizontal(iris, null).second)
        // Extremos do mesmo lado do neutro: qualidade 0, não é escolhido.
        val sameSide = AxisCalibration(0f, positive = 0.5f, negative = 0.4f)
        assertEquals(0f, DirectionCalibration.axisQuality(sameSide, 0.03f))
    }

    /** Coleta guiada: centro, cima, baixo, esquerda, direita; horizontal da íris estreito e do blendshape largo. */
    private fun narrowIrisCalibration(): DirectionCalibration {
        val c = DirectionCalibrationCollector()
        var i = 0
        fun hold(millis: Long, irisX: Float, hBlend: Float, up: Float, down: Float, irisY: Float) {
            val frames = (millis * 30 / 1000).toInt() + 1
            repeat(frames) {
                val jitter = if (i % 2 == 0) 0.0005f else -0.0005f
                c.onFrame(face(ts(i), irisX = irisX + jitter, irisY = irisY, up = up, down = down, hBlend = hBlend))
                i++
            }
        }
        hold(2_000, -0.008f, 0f, 0.1f, 0.1f, 0f)
        hold(1_500, -0.008f, 0f, 0.5f, 0.0f, 0.06f)
        hold(1_500, -0.008f, 0f, 0.0f, 0.5f, -0.06f)
        hold(1_500, -0.016f, -0.4f, 0.1f, 0.1f, 0f)
        hold(1_500, 0.001f, 0.4f, 0.1f, 0.1f, 0f)
        hold(200, -0.008f, 0f, 0.1f, 0.1f, 0f)
        assertEquals(DirectionCalibrationCollector.State.DONE, c.state)
        return c.result!!
    }

    @Test
    fun collectorPicksBlendshapeHorizontalWhenIrisIsNarrow() {
        val cal = narrowIrisCalibration()
        val blend = cal.blendshapes!!
        assertEquals(HorizontalSource.BLENDSHAPES, blend.horizontalSource)
        assertEquals(HorizontalSource.IRIS, cal.irisOnly.horizontalSource)
        assertTrue(cal.horizontalBlendshapes != null)
        assertTrue(cal.weakSides().isEmpty(), "lados fracos: ${cal.weakSides()}")
        val est = CalibratedDirectionEstimator(cal, SignalVariant.BLENDSHAPES)
        assertEquals(HorizontalSource.BLENDSHAPES, est.horizontalSource)
        var last = Direction.UNKNOWN
        for (k in 0..15) last = est.update(face(ts(k), irisX = -0.008f, hBlend = 0.4f)).direction
        assertEquals(Direction.RIGHT, last)
        est.reset()
        for (k in 0..15) last = est.update(face(ts(k), irisX = -0.008f, hBlend = -0.4f)).direction
        assertEquals(Direction.LEFT, last)
    }

    @Test
    fun weakSidesAreReportedPerVariant() {
        // Íris com a direita fraca, eyeLookIn/Out completo: só a variante só íris reporta a direita.
        val axisV = AxisCalibration(0f, positive = 0.1f, negative = -0.1f, neutralMad = 0.001f)
        val irisH = AxisCalibration(0f, positive = 0.001f, negative = -0.08f, neutralMad = 0.001f)
        val blendH = AxisCalibration(0f, positive = 0.4f, negative = -0.4f, neutralMad = 0.01f)
        val cal = DirectionCalibration(
            blendshapes = VariantCalibration(blendH, axisV, HorizontalSource.BLENDSHAPES),
            irisOnly = VariantCalibration(irisH, axisV),
        )
        assertTrue(cal.weakSides(SignalVariant.BLENDSHAPES).isEmpty())
        assertEquals(cal.weakSides(), cal.weakSides(SignalVariant.BLENDSHAPES))
        assertEquals(setOf(Direction.RIGHT), cal.weakSides(SignalVariant.IRIS_ONLY))
        // Variante não calibrada: nada a reportar.
        assertTrue(calibration(0.08f, -0.08f).weakSides(SignalVariant.BLENDSHAPES).isEmpty())
    }

    @Test
    fun weakSidesReportsTheSidesThePrimaryVariantCannotSee() {
        val cal = calibration(right = 0.002f, left = -0.08f)
        assertEquals(setOf(Direction.RIGHT), cal.weakSides())
        assertEquals(SignalVariant.IRIS_ONLY, cal.primaryVariant)
    }
}
