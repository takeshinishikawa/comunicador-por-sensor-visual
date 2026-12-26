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

        /** Sem quadro nenhum: app em segundo plano, câmera desligada. */
        fun away(millis: Long) { ts += millis * 1_000_000L }

        fun blink(millis: Long) = repeat((millis * 30 / 1000).toInt()) { feed(face(ts, irisY = -0.1f, open = 0.02f, blink = 0.9f)) }
        fun noFace(millis: Long) = repeat((millis * 30 / 1000).toInt()) { feed(FaceFeatures.noFace(ts)) }
        private fun feed(f: FaceFeatures): Direction = estimator.update(f).direction.also { ts += FRAME_NANOS_30FPS }
        val vertical: Float get() = estimator.lastNormalizedVertical
    }

    private fun rig(config: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(restCentering = RestCenteringParams())) = Rig(unit, config)

    /** O que a correção devolve: com o descanso perto do limiar, a direção ficava presa num lado e nada mais armava. */
    @Test
    fun skewedRestReadsAsCenterAndTheCalibratedValueStaysVisible() {
        for (skew in listOf(0.4f, -0.4f)) {
            val fixed = rig(CalibratedDirectionEstimator.Config())
            val r = rig()
            for (it in listOf(fixed, r)) { it.look(skew, 10_000); it.look(skew * 1.3f, 300, tremor = 0f); it.look(skew, 1_000) }
            assertEquals(if (skew > 0) Direction.UP else Direction.DOWN, fixed.look(skew, 34))
            assertEquals(Direction.CENTER, r.look(skew, 34), "desvio $skew: ${r.vertical}")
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

    /**
     * A garantia de que nada fica mais fácil: seja qual for o caminho do olhar, o valor usado é zero ou do mesmo lado do
     * calibrado, e nunca maior. Descansos de −1 a 1, tremores de 0 a 0,3, trocados ao acaso.
     */
    @Test
    fun theSignalIsNeverStrongerThanTheCalibratedOne() {
        val random = kotlin.random.Random(7)
        val r = rig()
        repeat(400) {
            val at = random.nextFloat() * 2 - 1
            val tremor = random.nextFloat() * 0.3f
            repeat(random.nextInt(1, 40)) {
                r.look(at, 100, tremor)
                val raw = r.estimator.lastVerticalFromCalibration
                assertTrue(r.vertical * raw >= 0f && abs(r.vertical) <= abs(raw), "calibrado $raw, usado ${r.vertical}")
            }
        }
    }

    /** Os 0,75 que `:interaction` exige: no extremo calibrado sempre dá, por mais torto e trêmulo que seja o descanso. */
    @Test
    fun theCalibratedExtremeIsAlwaysEnough() {
        for (skew in listOf(0.2f, 0.4f, 0.6f)) for (tremor in listOf(0.02f, 0.15f, 0.3f)) for (up in listOf(1f, -1f)) {
            val r = rig()
            r.look(up * skew, 60_000, tremor)
            r.look(up, 34, tremor = 0f)
            assertTrue(abs(r.vertical) >= 0.75f, "desvio ${up * skew}, tremor $tremor: ${r.vertical}")
        }
    }

    /** Descanso torto e quieto não custa nada a quem só chega a 80%; e o lado oposto nunca muda. */
    @Test
    fun quietSkewedRestAsksForNothingMoreAndTheOtherSideIsUntouched() {
        for (up in listOf(1f, -1f)) {
            val r = rig()
            r.look(0.4f * up, 60_000)
            r.look(0.76f * up, 34, tremor = 0f)
            assertTrue(abs(r.vertical) >= 0.75f, "${r.vertical}")
            r.look(-0.6f * up, 34, tremor = 0f)
            assertEquals(-0.6f * up, r.vertical, 0.001f)
        }
    }

    @Test
    fun shakyOrVerySkewedRestAsksForAStrongerLookOnItsOwnSide() {
        fun seenAfter(rest: Float, tremor: Float) = rig().run { look(rest, 60_000, tremor); look(0.8f, 34, tremor = 0f); vertical }
        assertTrue(seenAfter(0.3f, 0.02f) >= 0.75f)
        assertTrue(seenAfter(0.3f, 0.25f) < 0.72f, "trêmulo: ${seenAfter(0.3f, 0.25f)}")
        assertTrue(seenAfter(0.55f, 0.02f) < 0.72f, "muito torto: ${seenAfter(0.55f, 0.02f)}")
    }

    /** Escolher de propósito, por mais que se repita e com olhada mais longa que a pausa, não ensina descanso. */
    @Test
    fun deliberateLooksTeachNothing() {
        for (reach in listOf(1f, 0.8f)) for ((look, pause) in listOf(1_800L to 1_500L, 3_300L to 1_500L, 4_800L to 1_500L)) {
            val r = rig()
            r.look(0f, 5_000)
            repeat(20) { r.look(reach, look); r.look(0f, pause) }
            r.look(reach, 34, tremor = 0f)
            assertEquals(reach, r.vertical, 0.01f)
        }
    }

    @Test
    fun lookingSidewaysDoesNotMoveTheCenter() {
        val r = rig()
        r.look(0f, 10_000)
        r.look(0.4f, 20_000, horizontal = 1f)
        r.look(0f, 100)
        r.look(0.3f, 34, tremor = 0f)
        assertEquals(0.3f, r.vertical, 0.01f)
    }

    /** Celular fora do lugar: descansando quase no extremo, vale o sinal calibrado, até a pessoa voltar a descansar perto do meio. */
    @Test
    fun restTooFarToFixTurnsTheCorrectionOff() {
        val r = rig()
        r.look(0.4f, 20_000)
        r.look(0.9f, 60_000)
        r.look(0.5f, 34, tremor = 0f)
        assertTrue(r.vertical < 0.47f, "um minuto ainda pode ser gesto: ${r.vertical}")
        r.look(0.9f, 90_000)
        r.look(0.5f, 34, tremor = 0f)
        assertEquals(0.5f, r.vertical, 0.01f)
        r.look(0.4f, 40_000)
        r.look(0.5f, 34, tremor = 0f)
        assertTrue(r.vertical < 0.47f, "de volta: ${r.vertical}")
    }

    /** O descanso é lembrado numa piscada ou perda curta; ausência longa pode ser outra posição, ou outra pessoa. */
    @Test
    fun shortLossKeepsTheRestAndLongAbsenceForgetsIt() {
        val losses = listOf<Triple<String, Boolean, Rig.() -> Unit>>(
            Triple("piscada", true) { blink(250) },
            Triple("rosto fora 5 s", true) { noFace(5_000) },
            Triple("câmera parada 5 s", true) { away(5_000) },
            Triple("rosto fora 11 s", false) { noFace(11_000) },
            Triple("segundo plano 1 min", false) { away(60_000) },
            Triple("reset", false) { estimator.reset() },
        )
        for ((what, keeps, lose) in losses) {
            val r = rig()
            r.look(0.4f, 20_000)
            r.lose()
            r.look(0.4f, 34, tremor = 0f)
            if (keeps) assertTrue(r.vertical < 0.36f, "$what: ${r.vertical}") else assertEquals(0.4f, r.vertical, 0.01f, what)
        }
    }
}
