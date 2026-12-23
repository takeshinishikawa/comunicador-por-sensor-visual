package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DriftCorrectionTest {
    private val center = listOf(GridTarget(0.5f, 0.5f))

    @Test
    fun offsetAccumulatesAndOnlyTranslates() {
        val layout = GridLayouts.fivePoints()
        val c = collectGrid(gridSeries(seed = 5L, targets = layout), layout)
        val cal = assertNotNull(GridRegression.fitBoth(assertNotNull(c.result), PHONE_PORTRAIT))
        val sample = assertNotNull(collectGrid(gridSeries(seed = 6L, targets = center, gazeOffsetX = 0.01f), center).result).single()
        val once = assertNotNull(DriftCorrection.correct(cal.irisOnly, sample))
        val p = assertNotNull(once.predict(sample))
        assertTrue(abs(p.xCm - PHONE_PORTRAIT.xCm(0.5f)) < 1e-3f && abs(p.yCm - PHONE_PORTRAIT.yCm(0.5f)) < 1e-3f)
        // Corrigir de novo com o mesmo ponto não muda nada (deslocamento soma o resíduo, que agora é zero).
        val twice = assertNotNull(DriftCorrection.correct(once, sample))
        assertTrue(abs(twice.offsetXCm - once.offsetXCm) < 1e-3f && abs(twice.offsetYCm - once.offsetYCm) < 1e-3f)
        assertEquals(cal.irisOnly.looMeanErrorCm, once.looMeanErrorCm)
        assertEquals(cal.irisOnly.degree, once.degree)
    }

    private class DriftRun(val original: Double, val withDrift: Double, val corrected: Double) {
        val ratio: Double get() = corrected / original
    }

    /**
     * Calibra, mede o erro nos 12 centros 3×4 (original), desloca o olhar (cabeça escorregou ~1,3 cm na horizontal e
     * ~1,1 cm na vertical da tela), mede de novo (com deriva), colhe **1 ponto** (centro) com a deriva e corrige.
     */
    private fun driftRun(seed: Long, layout: List<GridTarget>, variant: SignalVariant, pointFixationCm: Float, pointMillis: Long): DriftRun {
        val dx = 0.012f
        val dy = -0.010f
        val c = collectGrid(gridSeries(seed = 100L + seed, targets = layout), layout)
        val cal = assertNotNull(GridRegression.fitBoth(assertNotNull(c.result), PHONE_PORTRAIT, neutralOpenness = c.neutralOpenness))
        val m = assertNotNull(cal.forVariant(variant))
        val original = gridError(m, gridSeries(seed = 200L + seed, targets = GRID_3X4_CENTERS, fixationSigmaCm = 0f), GRID_3X4_CENTERS).meanCm
        val drifted = gridSeries(seed = 300L + seed, targets = GRID_3X4_CENTERS, fixationSigmaCm = 0f, gazeOffsetX = dx, gazeOffsetY = dy)
        val withDrift = gridError(m, drifted, GRID_3X4_CENTERS).meanCm
        val point = collectGrid(
            gridSeries(
                seed = 400L + seed, targets = center, pointMillis = pointMillis, fixationSigmaCm = pointFixationCm,
                gazeOffsetX = dx, gazeOffsetY = dy,
            ),
            center, neutralOpenness = cal.neutralOpenness, config = GridCalibrationCollector.Config(pointMillis = pointMillis),
        )
        val fixed = assertNotNull(DriftCorrection.correct(m, assertNotNull(point.result).single()))
        return DriftRun(original, withDrift, gridError(fixed, drifted, GRID_3X4_CENTERS).meanCm)
    }

    private val layouts = listOf("5" to GridLayouts.fivePoints(), "9" to GridLayouts.ninePoints())
    private val seeds = 1L..20L

    /** Roda as [seeds] e imprime `DERIVA` por semente e o resumo (média, 90º percentil e pior razão). */
    private fun runSeeds(label: String, layoutName: String, layout: List<GridTarget>, variant: SignalVariant, fixationCm: Float, millis: Long): List<DriftRun> {
        val runs = seeds.map { s ->
            driftRun(s, layout, variant, fixationCm, millis).also { r ->
                println(
                    "DERIVA $label pontos=$layoutName variante=$variant semente=$s originalCm=${cm(r.original)} " +
                        "comDerivaCm=${cm(r.withDrift)} corrigidoCm=${cm(r.corrected)} razao=${cm(r.ratio)}",
                )
                assertTrue(r.withDrift > 1.5 * r.original, "a deriva do teste precisa piorar o erro (semente $s)")
                assertTrue(r.corrected < r.withDrift, "corrigir não pode piorar a deriva (semente $s)")
            }
        }
        val ratios = runs.map { it.ratio }.sorted()
        println(
            "DERIVA $label resumo pontos=$layoutName variante=$variant originalMedioCm=${cm(runs.map { it.original }.average())} " +
                "corrigidoMedioCm=${cm(runs.map { it.corrected }.average())} razaoMedia=${cm(ratios.average())} " +
                "p90=${cm(ratios[ratios.size * 9 / 10 - 1])} pior=${cm(ratios.last())} acimaDe1_2=${ratios.count { it > 1.2 }}/${ratios.size}",
        )
        return runs
    }

    /**
     * DoD da TK-063 (erro medido contra onde o olho de fato olhou): com o ponto de deriva bem medido (sem erro de
     * fixação, 3 s de mediana), o erro volta em média a ≤ 1,2 × o original nas duas variantes (20 sementes).
     * **Por semente não vale sempre** (~15–30% passam de 1,2): o resíduo do modelo no próprio ponto de deriva vira
     * viés da grade inteira — às vezes ajuda (razão < 1), às vezes atrapalha.
     */
    @Test
    fun onePointCorrectionBringsErrorBackWithin20PercentOnAverage() {
        for ((layoutName, layout) in layouts) for (variant in SignalVariant.entries) {
            val runs = runSeeds("ideal", layoutName, layout, variant, fixationCm = 0f, millis = 3_000L)
            val mean = runs.map { it.ratio }.average()
            assertTrue(mean <= 1.2, "pontos=$layoutName $variant razão média $mean")
        }
    }

    /**
     * Caso realista (registro para o portão, não meta): o ponto único tem o mesmo erro de fixação da calibração (σ
     * 0,35 cm por eixo, 1,5 s). Corrigir sempre melhora em relação a não corrigir e o erro absoluto fica bem abaixo de
     * meia célula 3×4 (~1,2 cm), mas a razão média sobe a ~1,3–1,6: o erro de **um** olhar vira viés da grade inteira.
     */
    @Test
    fun realisticSinglePointInheritsFixationError() {
        for ((layoutName, layout) in layouts) for (variant in SignalVariant.entries) {
            val runs = runSeeds("realista", layoutName, layout, variant, fixationCm = 0.35f, millis = 1_500L)
            val corrected = runs.map { it.corrected }.average()
            assertTrue(corrected < 1.0, "pontos=$layoutName $variant erro corrigido médio $corrected cm")
        }
    }
}
