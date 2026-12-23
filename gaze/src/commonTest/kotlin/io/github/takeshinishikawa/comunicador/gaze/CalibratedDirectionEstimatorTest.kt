package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CalibratedDirectionEstimatorTest {
    private val variants = SignalVariant.entries

    /** Calibração "de fábrica" (neutro em zero), equivalente a limiares fixos sem calibrar. */
    private val uncalibrated = DirectionCalibration(
        blendshapes = VariantCalibration(AxisCalibration(0f, AMPLITUDE, -AMPLITUDE), AxisCalibration(0f, 0.3f, -0.3f)),
        irisOnly = VariantCalibration(AxisCalibration(0f, AMPLITUDE, -AMPLITUDE), AxisCalibration(0f, AMPLITUDE, -AMPLITUDE)),
    )

    private fun calibrated(seed: Long = 7L): DirectionCalibration {
        val c = collect(calibrationSeries(seed))
        assertEquals(DirectionCalibrationCollector.State.DONE, c.state)
        return assertNotNull(c.result)
    }

    private fun share(frames: List<FaceFeatures>, e: CalibratedDirectionEstimator, d: Direction): Double =
        frames.count { e.update(it).direction == d }.toDouble() / frames.size

    @Test
    fun constantDownBiasDisappearsAfterCalibration() {
        val center = scriptedSeries(seed = 11L, steps = listOf(TargetStep(0f, BIAS_Y, 3_000)))
        val cal = calibrated()
        for (v in variants) {
            val before = share(center, CalibratedDirectionEstimator(uncalibrated, v), Direction.DOWN)
            assertTrue(before > 0.7, "$v sem calibrar deveria ler BAIXO no centro (leu $before)")
            val after = share(center, CalibratedDirectionEstimator(cal, v), Direction.CENTER)
            assertTrue(after > 0.95, "$v calibrado deveria ler CENTRO (leu $after)")
        }
    }

    @Test
    fun fourDirectionsRecognizedAfterCalibration() {
        val cal = calibrated()
        val script = listOf(
            Direction.UP to TargetStep(0f, BIAS_Y + AMPLITUDE, 1_500),
            Direction.LEFT to TargetStep(-AMPLITUDE, BIAS_Y, 1_500),
            Direction.DOWN to TargetStep(0f, BIAS_Y - AMPLITUDE, 1_500),
            Direction.RIGHT to TargetStep(AMPLITUDE, BIAS_Y, 1_500),
            Direction.CENTER to TargetStep(0f, BIAS_Y, 1_500),
        )
        val frames = scriptedSeries(seed = 21L, steps = script.map { it.second })
        for (v in variants) {
            val e = CalibratedDirectionEstimator(cal, v)
            val out = frames.map { e.update(it).direction }
            val start = frames.first().tsNanos
            script.forEachIndexed { i, (expected, _) ->
                // Ignora os primeiros 400 ms de cada alvo (permanência mínima + transição).
                val from = start + (i * 1_500L + 400L) * 1_000_000L
                val to = start + (i + 1) * 1_500L * 1_000_000L
                val window = frames.indices.filter { frames[it].tsNanos in from until to }
                val hits = window.count { out[it] == expected }
                assertTrue(hits >= window.size * 0.95, "$v alvo $expected: $hits/${window.size}")
            }
        }
    }

    @Test
    fun withoutBlendshapesOnlyIrisVariantWorks() {
        val c = collect(calibrationSeries(seed = 5L, blendshapes = false))
        val cal = assertNotNull(c.result)
        assertEquals(null, cal.blendshapes)
        val down = scriptedSeries(31L, listOf(TargetStep(0f, BIAS_Y - AMPLITUDE, 1_000)), blendshapes = false)
        assertTrue(share(down, CalibratedDirectionEstimator(cal, SignalVariant.IRIS_ONLY), Direction.DOWN) > 0.8)
        val blend = CalibratedDirectionEstimator(cal, SignalVariant.BLENDSHAPES)
        assertTrue(!blend.isCalibrated)
        assertTrue(down.all { blend.update(it).direction == Direction.UNKNOWN })
    }

    // Calibração de unidade: normalizado = bruto / 0,1 nos dois eixos.
    private val unit = DirectionCalibration(
        blendshapes = null,
        irisOnly = VariantCalibration(AxisCalibration(0f, 0.1f, -0.1f), AxisCalibration(0f, 0.1f, -0.1f)),
    )

    @Test
    fun hysteresisDoesNotOscillate() {
        val e = CalibratedDirectionEstimator(unit, SignalVariant.IRIS_ONLY)
        var ts = 0L
        fun step(x: Float) = e.update(face(ts, irisX = x)).direction.also { ts += FRAME_NANOS_30FPS }
        repeat(10) { step(0.06f) }
        assertEquals(Direction.RIGHT, step(0.06f))
        // Entre saída (0,3) e entrada (0,5): segura sem trocar.
        val between = (0 until 60).map { step(if (it % 2 == 0) 0.035f else 0.045f) }
        assertTrue(between.all { it == Direction.RIGHT }, "oscilou entre saída e entrada: $between")
        // Alternando abaixo da saída e acima da entrada a cada quadro: a permanência mínima não deixa trocar.
        val flicker = (0 until 60).map { step(if (it % 2 == 0) 0.02f else 0.06f) }
        assertTrue(flicker.all { it == Direction.RIGHT }, "oscilou com cintilação: $flicker")
        // Ruído em torno do centro, abaixo da entrada: nunca sai do centro.
        repeat(10) { step(0f) }
        val noise = (0 until 90).map { step(if (it % 3 == 0) 0.045f else -0.045f) }
        assertTrue(noise.all { it == Direction.CENTER }, "saiu do centro com ruído: $noise")
    }

    @Test
    fun minimumDwellFiltersShortSpikes() {
        val e = CalibratedDirectionEstimator(unit, SignalVariant.IRIS_ONLY)
        var ts = 0L
        fun step(y: Float) = e.update(face(ts, irisY = y)).direction.also { ts += FRAME_NANOS_30FPS }
        repeat(5) { step(0f) }
        // 100 ms (3 quadros) para cima: abaixo da permanência mínima (150 ms).
        val spike = (0 until 3).map { step(0.08f) }
        assertTrue(spike.all { it == Direction.CENTER })
        assertEquals(Direction.CENTER, step(0f))
        val sustained = (0 until 8).map { step(0.08f) }
        assertEquals(Direction.UP, sustained.last())
        assertEquals(Direction.CENTER, sustained.first())
    }

    @Test
    fun strongerNormalizedAxisWins() {
        val e = CalibratedDirectionEstimator(unit, SignalVariant.IRIS_ONLY, CalibratedDirectionEstimator.Config(minDwellMillis = 0))
        assertEquals(Direction.DOWN, e.update(face(0, irisX = 0.06f, irisY = -0.09f)).direction)
        e.reset()
        assertEquals(Direction.LEFT, e.update(face(1, irisX = -0.09f, irisY = 0.06f)).direction)
    }

    @Test
    fun closedEyesNoFaceAndMissingCalibrationGiveUnknown() {
        val e = CalibratedDirectionEstimator(unit, SignalVariant.IRIS_ONLY, CalibratedDirectionEstimator.Config(minDwellMillis = 0))
        assertEquals(Direction.UP, e.update(face(0, irisY = 0.08f)).direction)
        assertEquals(Direction.UNKNOWN, e.update(face(1, irisY = 0.08f, open = 0.02f)).direction)
        assertEquals(Direction.UNKNOWN, e.update(face(2, irisY = 0.08f, blink = 0.9f)).direction)
        assertEquals(Direction.UNKNOWN, e.update(FaceFeatures.noFace(3)).direction)
        assertTrue(e.lastRawVertical.isNaN())
        val none = CalibratedDirectionEstimator(null, SignalVariant.IRIS_ONLY)
        assertEquals(Direction.UNKNOWN, none.update(face(4, irisY = 0.08f)).direction)
        assertEquals(0.08f, none.lastRawVertical)
    }

    @Test
    fun invertedRawSignWorksAfterCalibration() {
        // Sinal bruto com convenção trocada: "direita" mede negativo, "cima" mede negativo.
        val inverted = DirectionCalibration(
            blendshapes = null,
            irisOnly = VariantCalibration(AxisCalibration(0.02f, -0.08f, 0.12f), AxisCalibration(0f, -0.1f, 0.1f)),
        )
        val e = CalibratedDirectionEstimator(inverted, SignalVariant.IRIS_ONLY, CalibratedDirectionEstimator.Config(minDwellMillis = 0))
        assertEquals(Direction.RIGHT, e.update(face(0, irisX = -0.07f)).direction)
        e.reset()
        assertEquals(Direction.LEFT, e.update(face(1, irisX = 0.10f)).direction)
        e.reset()
        assertEquals(Direction.UP, e.update(face(2, irisY = -0.08f)).direction)
        e.reset()
        assertEquals(Direction.CENTER, e.update(face(3, irisX = 0.02f)).direction)
    }

    @Test
    fun lookingDownWithPartiallyClosedLidStaysDown() {
        // Neutro calibrado: abertura 0,30 e eyeBlink 0,05. Olhar para baixo: pálpebra a 0,09 (abaixo do fixo 0,10) e
        // eyeBlink 0,50 — sem calibrar viraria "olho fechado".
        val withNeutral = unit.copy(neutralOpenness = 0.30f, neutralBlink = 0.05f)
        val cfg = CalibratedDirectionEstimator.Config(minDwellMillis = 0)
        val e = CalibratedDirectionEstimator(withNeutral, SignalVariant.IRIS_ONLY, cfg)
        val lookingDown = (0 until 10).map { e.update(face(it * FRAME_NANOS_30FPS, irisY = -0.08f, open = 0.09f, blink = 0.5f)) }
        assertTrue(lookingDown.all { it.direction == Direction.DOWN }, "${lookingDown.map { it.direction }}")
        assertTrue(!e.lastEyesClosed)
        // Piscada de verdade continua UNKNOWN.
        assertEquals(Direction.UNKNOWN, e.update(face(20 * FRAME_NANOS_30FPS, irisY = -0.08f, open = 0.02f, blink = 0.9f)).direction)
        assertTrue(e.lastEyesClosed)
        // Sem referência do neutro: limite fixo (0,10) → fechado.
        val fixed = CalibratedDirectionEstimator(unit, SignalVariant.IRIS_ONLY, cfg)
        assertEquals(Direction.UNKNOWN, fixed.update(face(0, irisY = -0.08f, open = 0.09f, blink = 0.5f)).direction)
    }

    @Test
    fun relativeClosureWithoutBlendshapesUsesOpennessOnly() {
        val withNeutral = unit.copy(neutralOpenness = 0.30f, neutralBlink = 0.05f)
        val e = CalibratedDirectionEstimator(withNeutral, SignalVariant.IRIS_ONLY, CalibratedDirectionEstimator.Config(minDwellMillis = 0))
        assertEquals(Direction.DOWN, e.update(face(0, irisY = -0.08f, open = 0.2f, blend = false)).direction)
        assertEquals(Direction.UNKNOWN, e.update(face(1, irisY = -0.08f, open = 0.1f, blend = false)).direction)
    }

    @Test
    fun noisyNeutralDoesNotProduceFalseUp() {
        // O "cima" mal saiu do centro (0,008) e o neutro oscila ±0,006 (MAD ≈ 0,004): sem a MAD, o ruído vira CIMA.
        fun cal(mad: Float) = DirectionCalibration(
            blendshapes = null,
            irisOnly = VariantCalibration(
                AxisCalibration(0f, 0.1f, -0.1f, neutralMad = 0.002f),
                AxisCalibration(0f, 0.008f, -0.1f, neutralMad = mad),
            ),
        )
        val frames = (0 until 180).map { i ->
            val drift = 0.006f * kotlin.math.sin(2.0 * kotlin.math.PI * i / 30.0).toFloat()
            face(i * FRAME_NANOS_30FPS, irisY = drift)
        }
        val noMad = CalibratedDirectionEstimator(cal(Float.NaN), SignalVariant.IRIS_ONLY)
        assertTrue(frames.count { noMad.update(it).direction == Direction.UP } > 0, "controle: sem MAD deveria dar CIMA falso")
        val withMad = CalibratedDirectionEstimator(cal(0.004f), SignalVariant.IRIS_ONLY)
        assertEquals(0.012f, withMad.minSpanVertical, 1e-6f)
        val out = frames.map { withMad.update(it).direction }
        assertTrue(out.none { it == Direction.UP || it == Direction.DOWN }, "direção falsa com ruído no neutro: $out")
        assertTrue(!cal(0.004f).irisOnly.vertical.positiveUsable(withMad.minSpanVertical))
    }

    @Test
    fun hysteresisReleasesAxisSwitchWhenOtherAxisIsStronger() {
        val e = CalibratedDirectionEstimator(unit, SignalVariant.IRIS_ONLY, CalibratedDirectionEstimator.Config(minDwellMillis = 0))
        assertEquals(Direction.RIGHT, e.update(face(0, irisX = 0.06f)).direction)
        // Vertical abaixo da entrada: segura DIREITA (h 0,4 ≥ saída).
        assertEquals(Direction.RIGHT, e.update(face(1, irisX = 0.04f, irisY = -0.045f)).direction)
        // Vertical acima da entrada mas menor que o horizontal: segura.
        assertEquals(Direction.RIGHT, e.update(face(2, irisX = 0.06f, irisY = -0.055f)).direction)
        // Vertical acima da entrada e maior que o horizontal: troca direto para BAIXO, sem passar pelo centro.
        assertEquals(Direction.DOWN, e.update(face(3, irisX = 0.04f, irisY = -0.08f)).direction)
        // E de volta: horizontal acima da entrada e maior que o vertical.
        assertEquals(Direction.LEFT, e.update(face(4, irisX = -0.09f, irisY = -0.04f)).direction)
    }

    /** Blendshapes com neutro em 0 (up = down = 0,1) e extremos ±0,3; neutro de olho 0,30/0,05. */
    private val blendUnit = DirectionCalibration(
        blendshapes = VariantCalibration(AxisCalibration(0f, 0.1f, -0.1f), AxisCalibration(0f, 0.3f, -0.3f)),
        irisOnly = VariantCalibration(AxisCalibration(0f, 0.1f, -0.1f), AxisCalibration(0f, 0.1f, -0.1f)),
        neutralOpenness = 0.30f,
        neutralBlink = 0.05f,
    )

    /**
     * Centro 1 s, piscada de [closedFrames] quadros, 1 quadro com a pálpebra ainda baixando (abertura 0,16 — acima do
     * limite de fechado 0,15 — e `eyeLookDown` 0,4: vertical normalizado −1) e centro 1 s. Devolve (direções, vertical
     * normalizado) por quadro e o índice do quadro de pálpebra parcial.
     */
    private fun blinkThenPartialLid(e: CalibratedDirectionEstimator, closedFrames: Int, irisX: Float = 0f): Triple<List<Direction>, List<Float>, Int> {
        val frames = mutableListOf<FaceFeatures>()
        var i = 0
        repeat(30) { frames += face(i++ * FRAME_NANOS_30FPS, irisX = irisX) }
        repeat(closedFrames) { frames += face(i++ * FRAME_NANOS_30FPS, irisX = irisX, open = 0.02f, blink = 0.9f) }
        val partial = frames.size
        frames += face(i++ * FRAME_NANOS_30FPS, irisX = irisX, down = 0.4f, open = 0.16f, blink = 0.5f)
        repeat(30) { frames += face(i++ * FRAME_NANOS_30FPS, irisX = irisX) }
        val dirs = mutableListOf<Direction>()
        val vert = mutableListOf<Float>()
        for (f in frames) {
            dirs += e.update(f).direction
            vert += e.lastNormalizedVertical
        }
        return Triple(dirs, vert, partial)
    }

    @Test
    fun blinkFreezesFiltersSoPartialLidIsNotSeedNorPushesDown() {
        val cfg = CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.ONE_EURO, majorityWindow = 5)
        val e = CalibratedDirectionEstimator(blendUnit, SignalVariant.BLENDSHAPES, cfg)
        val (dirs, vert, partial) = blinkThenPartialLid(e, closedFrames = 6) // 200 ms
        assertTrue(dirs.subList(30, partial).all { it == Direction.UNKNOWN }, "olho fechado continua UNKNOWN")
        assertTrue(!e.lastEyesClosed)
        assertTrue(vert[partial] > -cfg.enter, "pálpebra parcial suavizada pelo estado congelado (${vert[partial]})")
        assertTrue(vert.drop(partial).all { it > -cfg.enter }, "nada depois da piscada passa do limiar de BAIXO: ${vert.drop(partial)}")
        assertTrue(dirs.drop(partial).none { it == Direction.DOWN }, "${dirs.drop(partial)}")

        // Controle (comportamento anterior: zerar na piscada): o quadro parcial vira semente e lê −1 (BAIXO cheio).
        val zeroing = CalibratedDirectionEstimator(blendUnit, SignalVariant.BLENDSHAPES, cfg.copy(filterFreezeMaxMillis = 0))
        val (_, vertZero, p0) = blinkThenPartialLid(zeroing, closedFrames = 6)
        assertEquals(-1f, vertZero[p0], 1e-4f)
    }

    @Test
    fun longClosureOrFaceLossStillResets() {
        val cfg = CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.ONE_EURO, majorityWindow = 5)
        // 12 quadros = 400 ms > 300 ms: o estado antigo já não vale, o quadro seguinte recomeça o filtro.
        val e = CalibratedDirectionEstimator(blendUnit, SignalVariant.BLENDSHAPES, cfg)
        val (_, vert, partial) = blinkThenPartialLid(e, closedFrames = 12)
        assertEquals(-1f, vert[partial], 1e-4f)
        // Sem rosto zera na hora.
        val r = CalibratedDirectionEstimator(blendUnit, SignalVariant.BLENDSHAPES, cfg.copy(minDwellMillis = 0))
        repeat(10) { r.update(face(it * FRAME_NANOS_30FPS, irisX = 0.08f)) }
        assertEquals(Direction.UNKNOWN, r.update(FaceFeatures.noFace(10 * FRAME_NANOS_30FPS)).direction)
        assertEquals(Direction.CENTER, r.update(face(11 * FRAME_NANOS_30FPS)).direction)
    }

    @Test
    fun directionSurvivesShortBlinkWithoutNewDwell() {
        // Olhando para a DIREITA: piscada de 200 ms dá UNKNOWN, e ao reabrir volta DIREITA no 1º quadro (direção
        // congelada, sem esperar nova permanência de 150 ms).
        val e = CalibratedDirectionEstimator(blendUnit, SignalVariant.IRIS_ONLY)
        val (dirs, _, partial) = blinkThenPartialLid(e, closedFrames = 6, irisX = 0.08f)
        assertEquals(Direction.RIGHT, dirs[29])
        assertEquals(Direction.RIGHT, dirs[partial + 1])
    }
}
