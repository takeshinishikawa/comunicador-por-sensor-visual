package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Tolerâncias (documentadas também em core/testing/MODULE.md), escolhidas com folga ≥ 3 erros-padrão:
 * - σ por eixo: ±5% (36.000 amostras → erro-padrão de σ ≈ 0,4%).
 * - contagens de eventos (Poisson) em 60 min: piscadas e sacadas ±15%; perda de rosto ±30%.
 * - proporção de cada faixa do histograma de piscadas: ±0,07 (absoluto); duração dentro da faixa + 1 quadro.
 * - deriva: inclinação ±3%; média por alvo do roteiro (σ 0,002): ±0,005.
 * Fim de série pode cortar o último evento (não acontece com as sementes daqui; se acontecer, o teste aponta).
 */
class SyntheticSeriesTest {
    private val quiet = SyntheticParams(blinksPerMinute = 0.0, headSigmaYaw = 0f, headSigmaPitch = 0f, headSigmaRoll = 0f)

    private fun sigma(values: List<Float>): Double {
        val mean = values.sumOf { it.toDouble() } / values.size
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
    }

    /** Trechos consecutivos onde [cond] vale; devolve o tamanho de cada trecho em quadros. */
    private fun runs(frames: List<FaceFeatures>, cond: (FaceFeatures) -> Boolean): List<Int> {
        val out = mutableListOf<Int>()
        var n = 0
        frames.forEach { if (cond(it)) n++ else if (n > 0) { out += n; n = 0 } }
        if (n > 0) out += n
        return out
    }

    private fun assertNear(expected: Double, actual: Double, relTol: Double, what: String) =
        assertTrue(abs(actual - expected) <= relTol * expected, "$what: esperado $expected ± ${relTol * 100}%, obtido $actual")

    @Test
    fun prngMatchesSplitMix64Reference() {
        // Saída de referência do SplitMix64 com semente 0.
        assertEquals(-0x1ddf57c684e23251L, SplitMix64(0).nextLong()) // 0xE220A8397B1DCDAF
    }

    @Test
    fun sameSeedGivesIdenticalFfs() {
        val params = SyntheticParams(seed = 99, durationMillis = 20_000, saccadesPerMinute = 6.0, faceLossPerMinute = 2.0)
        val a = SyntheticSeries.ffsString(params)
        assertEquals(a, SyntheticSeries.ffsString(params))
        assertNotEquals(a, SyntheticSeries.ffsString(params.copy(seed = 100)))
        assertEquals(SyntheticSeries.generate(params).toList(), Ffs.read(a))
        assertTrue(a.lines()[2].startsWith("# gerador sintetico v1 seed=99"))
    }

    @Test
    fun timestampsAreExactAndMonotonic() {
        val frames = SyntheticSeries.generate(quiet.copy(durationMillis = 1_000)).toList()
        assertEquals(30, frames.size)
        assertEquals(1_000_000_000L, frames[0].tsNanos)
        assertEquals(1_000_000_000L + 29 * 1_000_000_000L / 30, frames.last().tsNanos)
        assertTrue(frames.zipWithNext().all { (a, b) -> b.tsNanos > a.tsNanos })
    }

    @Test
    fun noiseSigmaMatchesPerAxis() {
        val p = SyntheticParams(
            durationMillis = 20 * 60_000L, blinksPerMinute = 0.0,
            irisSigmaX = 0.02f, irisSigmaY = 0.005f, headSigmaYaw = 1.5f, headSigmaPitch = 0.7f, headSigmaRoll = 0.2f,
        )
        val f = SyntheticSeries.generate(p).toList()
        assertNear(0.02, sigma(f.map { it.irisLeftX }), 0.05, "σ íris x")
        assertNear(0.005, sigma(f.map { it.irisLeftY }), 0.05, "σ íris y")
        assertNear(1.5, sigma(f.map { it.headYaw }), 0.05, "σ yaw")
        assertNear(0.7, sigma(f.map { it.headPitch }), 0.05, "σ pitch")
        assertNear(0.2, sigma(f.map { it.headRoll }), 0.05, "σ roll")
    }

    @Test
    fun blinkRateAndHistogramMatch() {
        val bins = listOf(BlinkBin(100, 200, 0.7), BlinkBin(500, 1_500, 0.3))
        val p = quiet.copy(durationMillis = 60 * 60_000L, blinksPerMinute = 15.0, blinkHistogram = bins)
        val f = SyntheticSeries.generate(p).toList()
        val blinks = runs(f) { it.openLeft < 0.1f }
        val availableMinutes = (f.size - blinks.sum()) / (30.0 * 60.0)
        assertNear(15.0, blinks.size / availableMinutes, 0.15, "piscadas/min")
        val ms = blinks.map { it * 1000.0 / 30 }
        val frame = 1000.0 / 30
        assertTrue(ms.all { (it >= 100 && it < 200 + frame) || (it >= 500 && it < 1_500 + frame) }, "duração fora das faixas")
        val shortShare = ms.count { it < 400 }.toDouble() / ms.size
        assertTrue(abs(shortShare - 0.7) <= 0.07, "proporção da 1ª faixa: $shortShare")
        assertTrue(f.filter { it.openLeft < 0.1f }.all { it.eyeBlinkLeft > 0.5f })
    }

    @Test
    fun saccadeAndFaceLossRatesMatch() {
        val sac = SyntheticSeries.generate(
            quiet.copy(durationMillis = 60 * 60_000L, saccadesPerMinute = 10.0, saccadeAmplitude = 0.2f),
        ).toList()
        val jumps = runs(sac) { abs(it.irisLeftX) > 0.1f || abs(it.irisLeftY) > 0.1f }
        assertNear(10.0, jumps.size / ((sac.size - jumps.sum()) / 1800.0), 0.15, "sacadas/min")
        assertTrue(jumps.all { it == SyntheticSeries.framesFor(200, 30) })

        val loss = SyntheticSeries.generate(quiet.copy(durationMillis = 60 * 60_000L, faceLossPerMinute = 2.0)).toList()
        val gaps = runs(loss) { !it.facePresent }
        assertNear(2.0, gaps.size / ((loss.size - gaps.sum()) / 1800.0), 0.30, "perdas de rosto/min")
        assertTrue(gaps.all { it == SyntheticSeries.framesFor(500, 30) })
        assertTrue(loss.filterNot { it.facePresent }.all { it.irisLeftX.isNaN() })
    }

    @Test
    fun driftAndTargetScriptMatch() {
        val drift = SyntheticSeries.generate(quiet.copy(durationMillis = 10 * 60_000L, driftPerMinuteX = 0.03f)).toList()
        val firstMin = drift.take(1800).map { it.irisLeftX.toDouble() }.average()
        val lastMin = drift.takeLast(1800).map { it.irisLeftX.toDouble() }.average()
        assertNear(0.03, (lastMin - firstMin) / 9.0, 0.03, "deriva/min")

        val script = listOf(TargetStep(0.2f, 0f, 2_000), TargetStep(0f, -0.15f, 3_000))
        val p = quiet.copy(durationMillis = 6_000, targets = script, irisSigmaX = 0.002f, irisSigmaY = 0.002f)
        val f = SyntheticSeries.generate(p).toList()
        fun mean(from: Int, to: Int, get: (FaceFeatures) -> Float) = f.subList(from, to).map { get(it).toDouble() }.average()
        assertTrue(abs(mean(0, 60) { it.irisLeftX } - 0.2) < 0.005)
        assertTrue(abs(mean(60, 150) { it.irisLeftY } + 0.15) < 0.005)
        assertTrue(abs(mean(150, 180) { it.irisLeftX }) < 0.005) // depois do roteiro: centro
        assertTrue(f.take(60).all { it.eyeLookInLeft > 0.2f && it.eyeLookOutRight > 0.2f })
    }

    @Test
    fun blendshapesOffUsesNanAndFlag() {
        val f = SyntheticSeries.generate(quiet.copy(durationMillis = 500, blendshapes = false)).toList()
        assertTrue(f.all { !it.hasBlendshapes && it.eyeLookUpLeft.isNaN() && it.eyeBlinkRight.isNaN() })
        assertTrue(f.all { io.github.takeshinishikawa.comunicador.core.model.QualityFlags.BLENDSHAPES_OFF in it.qualityFlags })
    }

    @Test
    fun blinkRampAndLidDropAreOptionalAndDefaultSeriesIsUnchanged() {
        val base = SyntheticParams(seed = 5L, durationMillis = 60_000, blinkHistogram = listOf(BlinkBin(300, 400, 1.0)))
        // Opções desligadas explicitamente = mesma série (mesmos sorteios e valores).
        assertEquals(
            SyntheticSeries.ffsString(base),
            SyntheticSeries.ffsString(base.copy(blinkRampMillis = 0, lidDownOpenFactor = 1f, lidDownBlink = Float.NaN)),
        )
        // Rampa: aparecem aberturas intermediárias; ainda há quadros totalmente fechados nas piscadas de 300–400 ms.
        val ramped = SyntheticSeries.generate(base.copy(blinkRampMillis = 80)).toList()
        assertTrue(ramped.any { it.openLeft > 0.03f && it.openLeft < 0.29f }, "rampa sem quadros intermediários")
        assertTrue(ramped.any { it.openLeft == 0.02f })
        assertTrue(ramped.all { it.eyeBlinkLeft in 0.05f..0.9f })
        // Pálpebra para baixo: olhar no extremo de baixo dá abertura × fator e eyeBlink no valor pedido; centro não muda.
        val lid = SyntheticParams(
            seed = 6L, durationMillis = 2_000, blinksPerMinute = 0.0, irisSigmaY = 0f,
            targets = listOf(TargetStep(0f, 0f, 1_000), TargetStep(0f, -0.15f, 1_000)),
            lidDownOpenFactor = 0.5f, lidDownBlink = 0.6f,
        )
        val frames = SyntheticSeries.generate(lid).toList()
        assertEquals(0.30f, frames.first().openLeft, 1e-6f)
        assertEquals(0.05f, frames.first().eyeBlinkLeft, 1e-6f)
        assertEquals(0.15f, frames.last().openLeft, 1e-6f)
        assertEquals(0.6f, frames.last().eyeBlinkLeft, 1e-6f)
    }
}
