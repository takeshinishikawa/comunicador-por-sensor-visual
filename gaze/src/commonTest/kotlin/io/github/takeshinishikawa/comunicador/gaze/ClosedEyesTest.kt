package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A regra de [ClosedEyes] quadro a quadro; o efeito nas escolhas está em `ClosedEyesTest` de `:tools:replay`. */
class ClosedEyesTest {
    private val axis = AxisCalibration(neutral = 0f, positive = 0.1f, negative = -0.1f, neutralMad = 0.001f)
    private val calibration = DirectionCalibration(
        blendshapes = null, irisOnly = VariantCalibration(axis, axis),
        neutralOpenness = 0.30f, neutralBlink = 0.05f, downOpenness = 0.20f, downBlink = 0.40f,
    )
    private val eyes = Eyes(calibration)

    /** Os limites: fechado abaixo de 0,14 ou acima de 0,55; reabre em 0,155 e 0,5125; prova em 0,25 e 0,225. */
    private class Eyes(calibration: DirectionCalibration) {
        val estimator = AppDirectionReading.estimator(calibration)
        var millis = 0L

        /** [forMillis] de quadros iguais a 25 por segundo; devolve as direções lidas. */
        fun see(forMillis: Long, open: Float, blink: Float, y: Float = 0f, x: Float = 0f): List<Direction> = List((forMillis / 40).toInt()) {
            millis += 40
            estimator.update(face(millis * 1_000_000L, irisX = x, irisY = y, open = open, blink = blink)).direction
        }

        fun down(forMillis: Long) = see(forMillis, 0.20f, 0.40f, y = -0.1f)
        fun center(forMillis: Long) = see(forMillis, 0.30f, 0.05f)
        fun shut(forMillis: Long) = see(forMillis, 0.02f, 0.9f, y = -0.1f)
    }

    private fun List<Direction>.allUnknown() = all { it == Direction.UNKNOWN }

    @Test
    fun oneSignalClearlyBeyondDownIsEnoughAndDownItselfIsNot() {
        eyes.center(400)
        assertEquals(Direction.DOWN, eyes.down(400).last())
        for ((open, blink) in listOf(0.13f to 0.40f, 0.20f to 0.56f, 0.30f to 0.9f, 0.05f to 0.05f)) {
            eyes.center(1_000)
            assertTrue(eyes.see(80, open, blink, y = -0.1f).allUnknown(), "$open, $blink")
            assertTrue(eyes.estimator.lastEyesClosed)
        }
        for ((open, blink) in listOf(0.15f to 0.40f, 0.20f to 0.54f)) {
            eyes.center(1_000)
            assertEquals(Direction.DOWN, eyes.see(400, open, blink, y = -0.1f).last(), "$open, $blink")
        }
    }

    /** Fora de BAIXO decide o critério de antes: um sinal só não cala a campainha nem os lados, nem quando a pálpebra está baixa. */
    @Test
    fun oneSignalCountsOnlyWhileTheGazeReadsDown() {
        for ((open, blink) in listOf(0.13f to 0.40f, 0.20f to 0.56f, 0.02f to 0.05f)) {
            eyes.center(1_000)
            assertEquals(Direction.UP, eyes.see(400, open, blink, y = 0.1f).last(), "$open, $blink")
            assertEquals(Direction.LEFT, eyes.see(400, open, blink, x = -0.1f).last(), "$open, $blink")
            assertEquals(Direction.CENTER, eyes.see(400, open, blink, y = -0.029f).last(), "$open, $blink")
            for (y in listOf(-0.031f, Float.NaN)) {
                eyes.see(40, open, blink, y = y)
                assertTrue(eyes.estimator.lastEyesClosed, "$open, $blink, $y: já conta para ficar em BAIXO")
            }
        }
        for (y in listOf(0f, 0.1f)) { // os dois sinais além do neutro (0,15 e 0,62)
            eyes.center(1_000)
            assertTrue(eyes.see(80, 0.14f, 0.63f, y = y).allUnknown())
        }
    }

    /** A média dos dois olhos decide, como na calibração: um olho sempre mais fechado que o outro não cala o app. */
    @Test
    fun oneDroopingEyeIsReadByTheAverage() {
        fun read(left: Float, right: Float) = AppDirectionReading.estimator(calibration).let { e ->
            List(20) { e.update(face(it * 40_000_000L, irisY = -0.1f, blink = 0.40f).copy(openLeft = left, openRight = right)).direction }.last()
        }
        assertEquals(Direction.DOWN, read(0.10f, 0.30f))
        assertEquals(Direction.UNKNOWN, read(0.02f, 0.20f))
        assertEquals(Direction.DOWN, read(Float.NaN, 0.20f))
    }

    @Test
    fun aBlinkKeepsTheDirectionAndALongClosureDoesNot() {
        eyes.center(400)
        eyes.down(400)
        eyes.shut(400)
        assertEquals(Direction.DOWN, eyes.down(40).single())
        eyes.shut(600)
        assertTrue(eyes.down(3_000).allUnknown(), "a pálpebra só voltou à altura do BAIXO")
        assertTrue(eyes.estimator.lastEyesClosed)
        eyes.center(400)
        assertEquals(Direction.DOWN, eyes.down(400).last())
    }

    /** Quem não ergue mais a pálpebra como na calibração (cansaço) não fica sem olhar: só BAIXO espera, 300 ms fora dele. */
    @Test
    fun aTiredLidLeavesTheDoubtByLookingAwayFromDown() {
        eyes.center(400)
        eyes.shut(2_000)
        assertEquals(Direction.CENTER, eyes.see(200, 0.19f, 0.42f).last())
        assertTrue(eyes.down(1_000).allUnknown(), "200 ms fora de BAIXO não são prova")
        assertEquals(Direction.UP, eyes.see(400, 0.19f, 0.42f, y = 0.1f).last())
        assertEquals(Direction.DOWN, eyes.down(400).last())
    }

    @Test
    fun closingAgainRightAwayIsNotABlink() {
        eyes.center(400)
        eyes.shut(120)
        eyes.down(200)
        eyes.shut(120)
        assertTrue(eyes.down(2_000).allUnknown())
        eyes.center(400)
        // Com prova de olho aberto no meio, são duas piscadas.
        eyes.shut(120)
        eyes.center(160)
        eyes.shut(120)
        assertEquals(Direction.CENTER, eyes.center(40).single())
    }

    @Test
    fun reopeningTakesMoreThanCrossingTheLimitAndProofMoreThanAFlash() {
        eyes.center(400)
        eyes.shut(200)
        assertTrue(eyes.see(200, 0.145f, 0.40f, y = -0.1f).allUnknown(), "acima de 0,14, onde fechou, e abaixo de 0,155")
        assertTrue(eyes.see(200, 0.20f, 0.53f, y = -0.1f).allUnknown(), "abaixo de 0,55, onde fechou, e acima de 0,5125")
        repeat(10) {
            eyes.shut(200)
            assertTrue(eyes.see(80, 0.30f, 0.05f, y = -0.1f).allUnknown(), "dois quadros abertos no meio do fechamento")
        }
    }

    @Test
    fun aLostFaceIsNoProofThatTheEyesOpenedButResetForgets() {
        eyes.center(400)
        eyes.shut(1_000)
        eyes.estimator.update(FaceFeatures.noFace(++eyes.millis * 1_000_000L))
        eyes.see(600, 0.19f, 0.42f, y = Float.NaN) // nem a íris que não se lê
        assertTrue(eyes.down(1_000).allUnknown())
        eyes.estimator.reset()
        assertEquals(Direction.DOWN, eyes.down(400).last())
    }

    @Test
    fun withoutDownTheLimitsComeFromTheCenterAndOneSignalIsStillEnough() {
        val old = Eyes(calibration.copy(downOpenness = Float.NaN, downBlink = Float.NaN)) // 0,15 e 0,62
        old.center(400)
        assertEquals(Direction.DOWN, old.see(400, 0.16f, 0.60f, y = -0.1f).last())
        old.center(1_000)
        assertTrue(old.see(80, 0.14f, 0.40f, y = -0.1f).allUnknown())
        old.center(1_000)
        assertTrue(old.see(80, 0.20f, 0.63f, y = -0.1f).allUnknown())
        val blind = AppDirectionReading.estimator(calibration)
        assertEquals(Direction.DOWN, List(20) { blind.update(face(it * 40_000_000L, irisY = -0.1f, open = Float.NaN, blend = false)).direction }.last())
    }

    /** O laboratório e as outras leituras não mudam. */
    @Test
    fun onlyTheAppReadingUsesIt() {
        assertEquals(null, CalibratedDirectionEstimator.Config().closedEyes)
        assertFalse(AppDirectionReading.config().closedEyes == null)
        val plain = CalibratedDirectionEstimator(calibration, SignalVariant.IRIS_ONLY)
        assertEquals(Direction.DOWN, List(20) { plain.update(face(it * 40_000_000L, irisY = -0.1f, open = 0.02f, blink = 0.55f)).direction }.last())
    }
}
