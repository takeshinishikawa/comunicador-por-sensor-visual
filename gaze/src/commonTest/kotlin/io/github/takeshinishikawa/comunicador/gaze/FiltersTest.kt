package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FiltersTest {
    private val frame = FRAME_NANOS_30FPS

    private fun variance(xs: List<Float>): Double {
        val m = xs.sumOf { it.toDouble() } / xs.size
        return xs.sumOf { (it - m) * (it - m) } / xs.size
    }

    /** Ruído normal aproximado (soma de 12 uniformes − 6), determinístico pela semente. */
    private fun noise(seed: Int, n: Int, sigma: Float): List<Float> {
        val r = Random(seed)
        return List(n) { (List(12) { r.nextFloat() }.sum() - 6f) * sigma }
    }

    @Test
    fun oneEuroFollowsStepWithoutOvershootAndFasterWithBeta() {
        fun stepResponse(params: OneEuroFilter.Params): List<Float> {
            val f = OneEuroFilter(params)
            return List(60) { i -> f.filter(if (i < 30) 0f else 1f, i * frame) }
        }
        val fast = stepResponse(OneEuroFilter.Params(beta = 0.5))
        val slow = stepResponse(OneEuroFilter.Params(beta = 0.0))
        assertTrue(fast.all { it in 0f..1f }, "sem overshoot: $fast")
        // 200 ms depois do degrau (6 quadros a 30 fps) já passou de 90% com beta > 0.
        assertTrue(fast[36] > 0.9f, "One Euro lento demais no degrau: ${fast[36]}")
        assertTrue(slow[36] < fast[36], "beta deveria acelerar o degrau (${slow[36]} x ${fast[36]})")
        assertTrue(fast.last() > 0.99f)
    }

    @Test
    fun oneEuroReducesWhiteNoiseVariance() {
        val input = noise(seed = 3, n = 900, sigma = 0.07f)
        val f = OneEuroFilter()
        val out = input.mapIndexed { i, x -> f.filter(x, i * frame) }
        val ratio = variance(out.drop(30)) / variance(input.drop(30))
        assertTrue(ratio < 0.3, "variância deveria cair (razão $ratio)")
    }

    @Test
    fun oneEuroNaNResetsAndRepeatedTimestampKeepsOutput() {
        val f = OneEuroFilter()
        f.filter(0f, 0)
        f.filter(0f, frame)
        assertTrue(f.filter(Float.NaN, 2 * frame).isNaN())
        assertEquals(1f, f.filter(1f, 3 * frame), "depois de NaN o primeiro valor passa sem filtro")
        assertEquals(1f, f.filter(5f, 3 * frame), "Δt = 0 devolve a última saída")
    }

    @Test
    fun oneEuroNegativeDeltaResets() {
        val f = OneEuroFilter()
        f.filter(0f, 10 * frame)
        f.filter(0f, 11 * frame)
        val smoothed = f.filter(1f, 12 * frame)
        assertTrue(smoothed < 1f, "com estado, o degrau é suavizado ($smoothed)")
        // Relógio voltou (fonte reiniciada): reset, e a amostra recomeça o filtro em vez de ser descartada.
        assertEquals(5f, f.filter(5f, 2 * frame), "Δt < 0 zera e a amostra passa sem filtro")
        assertEquals(5f, f.filter(5f, 3 * frame), "segue do novo começo")
    }

    @Test
    fun rampedEmaStartsAsMeanThenSettlesToAlpha() {
        val e = RampedEma(RampedEma.Params(alpha = 0.25))
        assertEquals(2f, e.filter(2f), "primeira amostra passa")
        assertEquals(3f, e.filter(4f), "rampa: média das duas")
        assertEquals(4f, e.filter(6f), "rampa: média das três")
        assertEquals(5f, e.filter(8f), "1/4 = alpha: média das quatro")
        assertEquals(5.75f, e.filter(8f), "depois da rampa, peso alpha")
        e.reset()
        assertEquals(-1f, e.filter(-1f))
    }

    @Test
    fun rampedEmaStepAndNoise() {
        val e = RampedEma(RampedEma.Params(alpha = 0.3))
        repeat(30) { e.filter(0f) }
        val step = List(10) { e.filter(1f) }
        assertTrue(step.zipWithNext().all { (a, b) -> b >= a } && step.last() > 0.95f, "degrau monotônico: $step")
        val input = noise(seed = 5, n = 900, sigma = 0.07f)
        val n = RampedEma(RampedEma.Params(alpha = 0.3))
        val out = input.map(n::filter)
        // Teórico para EMA: α/(2−α) ≈ 0,18.
        val ratio = variance(out.drop(30)) / variance(input.drop(30))
        assertTrue(ratio < 0.25, "variância deveria cair (razão $ratio)")
        assertTrue(n.filter(Float.NaN).isNaN())
    }

    @Test
    fun majorityWindowIgnoresIsolatedFlipsAndSwitchesOnMajority() {
        val m = MajorityWindow(size = 5)
        assertEquals(Direction.CENTER, m.update(Direction.CENTER))
        val flicker = listOf(Direction.LEFT, Direction.CENTER, Direction.CENTER, Direction.UP, Direction.CENTER, Direction.LEFT)
        assertTrue(flicker.map(m::update).all { it == Direction.CENTER }, "quadros isolados não trocam a saída")
        // LEFT precisa de 3 votos em 5.
        val run = List(5) { m.update(Direction.LEFT) }
        assertEquals(Direction.LEFT, run.last())
        assertEquals(Direction.CENTER, run.first())
        assertEquals(Direction.UNKNOWN, m.update(Direction.UNKNOWN), "UNKNOWN sai na hora")
        assertEquals(Direction.RIGHT, m.update(Direction.RIGHT), "depois de UNKNOWN recomeça")
    }

    @Test
    fun estimatorDefaultHasNoFilterAndFilteredOutputFlickersLess() {
        val cal = collect(calibrationSeries(seed = 7L)).result!!
        // Olhar parado perto do limiar de entrada (50% do extremo) com ruído: sem filtro (e sem a permanência mínima,
        // que esconde parte do efeito) a saída pisca quadro a quadro.
        val frames = SyntheticSeries.generate(
            SyntheticParams(
                seed = 99L, durationMillis = 20_000, blinksPerMinute = 0.0, irisSigmaX = 0.03f, irisSigmaY = 0.03f,
                targets = listOf(TargetStep(AMPLITUDE * 0.45f, BIAS_Y, 20_000)),
            ),
        ).toList()
        fun transitions(config: CalibratedDirectionEstimator.Config, v: SignalVariant): Int {
            val e = CalibratedDirectionEstimator(cal, v, config.copy(minDwellMillis = 0))
            return frames.map { e.update(it).direction }.zipWithNext().count { (a, b) -> a != b }
        }
        for (v in SignalVariant.entries) {
            val raw = transitions(CalibratedDirectionEstimator.Config(), v)
            val euro = transitions(CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.ONE_EURO), v)
            val ema = transitions(CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.EMA), v)
            val both = transitions(
                CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.ONE_EURO, majorityWindow = 5), v,
            )
            assertTrue(raw > 0, "$v: cenário deveria piscar sem filtro")
            assertTrue(euro < raw && ema < raw && both <= euro, "$v: trocas sem filtro $raw, euro $euro, ema $ema, euro+maioria $both")
        }
    }

    @Test
    fun filteredEstimatorStillRecognizesFourDirections() {
        val cal = collect(calibrationSeries(seed = 7L)).result!!
        val script = listOf(
            Direction.UP to TargetStep(0f, BIAS_Y + AMPLITUDE, 1_500),
            Direction.LEFT to TargetStep(-AMPLITUDE, BIAS_Y, 1_500),
            Direction.DOWN to TargetStep(0f, BIAS_Y - AMPLITUDE, 1_500),
            Direction.RIGHT to TargetStep(AMPLITUDE, BIAS_Y, 1_500),
            Direction.CENTER to TargetStep(0f, BIAS_Y, 1_500),
        )
        val frames = scriptedSeries(seed = 21L, steps = script.map { it.second })
        val config = CalibratedDirectionEstimator.Config(signalFilter = SignalFilter.ONE_EURO, majorityWindow = 5)
        for (v in SignalVariant.entries) {
            val e = CalibratedDirectionEstimator(cal, v, config)
            val out = frames.map { e.update(it).direction }
            val start = frames.first().tsNanos
            script.forEachIndexed { i, (expected, _) ->
                // Ignora os primeiros 500 ms de cada alvo (filtro + permanência + maioria).
                val from = start + (i * 1_500L + 500L) * 1_000_000L
                val to = start + (i + 1) * 1_500L * 1_000_000L
                val window = frames.indices.filter { frames[it].tsNanos in from until to }
                val share = window.count { out[it] == expected }.toDouble() / window.size
                assertTrue(share > 0.95, "$v com filtro: alvo $expected lido $share")
            }
        }
    }
}
