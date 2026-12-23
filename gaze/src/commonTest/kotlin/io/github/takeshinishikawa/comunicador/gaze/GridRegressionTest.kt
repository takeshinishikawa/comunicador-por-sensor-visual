package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GridRegressionTest {
    /** Ponto colhido "perfeito": sinais = função exata do alvo (sem ruído). */
    private fun exactSample(t: GridTarget, screen: ScreenGeometry = PHONE_PORTRAIT, curved: Boolean = false): GridPointSample {
        val (gx, gy0) = gazeAt(screen, screen.xCm(t.xFrac), screen.yCm(t.yFrac))
        val gy = if (curved && gy0 < BIAS_Y) BIAS_Y + (gy0 - BIAS_Y) * 0.4f else gy0
        val m = FloatArray(GridSignals.COUNT)
        m[GridSignals.H_IRIS] = gx
        m[GridSignals.V_IRIS] = gy
        m[GridSignals.H_BLEND] = 2f * gx
        m[GridSignals.V_BLEND] = 2f * gy0
        return GridPointSample(t, m, 36)
    }

    @Test
    fun screenGeometryConvertsDpiToCm() {
        assertTrue(abs(PHONE_PORTRAIT.widthCm - 7.125f) < 0.01f)
        assertTrue(abs(PHONE_PORTRAIT.heightCm - 15.437f) < 0.01f)
        assertTrue(abs(PHONE_PORTRAIT.xCm(0.5f) - 3.5625f) < 0.01f)
    }

    @Test
    fun exactLinearDataIsRecoveredAndFivePointsStayInDegreeOne() {
        val samples = GridLayouts.fivePoints().map { exactSample(it) }
        for (variant in SignalVariant.entries) {
            val m = assertNotNull(GridRegression.fit(samples, PHONE_PORTRAIT, variant))
            assertEquals(1, m.degree)
            assertEquals(setOf(1), m.looMeanErrorByDegree.keys) // 2º grau nem é avaliado com 5 pontos
            for (t in GRID_3X4_CENTERS) {
                val p = assertNotNull(m.predict(exactSample(t)))
                val e = abs(p.xCm - PHONE_PORTRAIT.xCm(t.xFrac)) + abs(p.yCm - PHONE_PORTRAIT.yCm(t.yFrac))
                assertTrue(e < 0.1f, "$variant $t erro $e") // só o encolhimento do ridge (λ = 0,01)
            }
            assertTrue(m.looMeanErrorCm < 0.2f, "$variant LOO ${m.looMeanErrorCm}")
        }
    }

    @Test
    fun looPicksSecondDegreeOnlyWhenTheMapIsCurved() {
        val linear = GridLayouts.ninePoints().map { exactSample(it) }
        val curved = GridLayouts.ninePoints().map { exactSample(it, curved = true) }
        val lin = assertNotNull(GridRegression.fit(linear, PHONE_PORTRAIT, SignalVariant.IRIS_ONLY))
        val cur = assertNotNull(GridRegression.fit(curved, PHONE_PORTRAIT, SignalVariant.IRIS_ONLY))
        val curBlend = assertNotNull(GridRegression.fit(curved, PHONE_PORTRAIT, SignalVariant.BLENDSHAPES))
        println("GRADE LOO linear=${lin.looMeanErrorByDegree} curvo(iris)=${cur.looMeanErrorByDegree} curvo(blend)=${curBlend.looMeanErrorByDegree}")
        assertEquals(1, lin.degree)
        assertEquals(2, cur.degree) // pálpebra encolhe só a metade de baixo: o 2º grau corrige
        assertTrue(cur.looMeanErrorCm < cur.looMeanErrorByDegree.getValue(1))
    }

    @Test
    fun missingSignalsOrTooFewPoints() {
        val five = GridLayouts.fivePoints().map { exactSample(it) }
        assertNull(GridRegression.fit(five.take(3), PHONE_PORTRAIT, SignalVariant.IRIS_ONLY))
        val noBlend = collectGrid(gridSeries(1L, GridLayouts.fivePoints(), blendshapes = false), GridLayouts.fivePoints())
        val cal = assertNotNull(GridRegression.fitBoth(assertNotNull(noBlend.result), PHONE_PORTRAIT))
        assertNull(cal.blendshapes)
        assertEquals(SignalVariant.IRIS_ONLY, cal.primaryVariant)
        assertNull(cal.irisOnly.predict(io.github.takeshinishikawa.comunicador.core.model.FaceFeatures.noFace(0L)))
    }

    /**
     * Erro em cm das **duas variantes** sobre as mesmas amostras sintéticas (sanidade, não evidência): sem e com a
     * pálpebra do retrato, 5 e 9 pontos, avaliado numa série nova nos 12 centros da grade 3×4. As linhas `GRADE`
     * ficam no log da CI para a decisão do fim da F0.
     */
    @Test
    fun bothVariantsReportErrorInCmOnSyntheticSessions() {
        val test = gridSeries(seed = 99L, targets = GRID_3X4_CENTERS, fixationSigmaCm = 0f) // erro contra onde o olho olhou
        val testLid = portraitLid(test, seed = 99L)
        val err = HashMap<String, Double>()
        for ((name, lid) in listOf("plano" to false, "palpebra-retrato" to true)) {
            for ((layoutName, layout) in listOf("5" to GridLayouts.fivePoints(), "9" to GridLayouts.ninePoints())) {
                val raw = gridSeries(seed = 11L, targets = layout)
                val frames = if (lid) portraitLid(raw, seed = 11L) else raw
                val c = collectGrid(frames, layout)
                val cal = assertNotNull(GridRegression.fitBoth(assertNotNull(c.result), PHONE_PORTRAIT, neutralOpenness = c.neutralOpenness))
                for (variant in SignalVariant.entries) {
                    val m = assertNotNull(cal.forVariant(variant))
                    val e = gridError(m, if (lid) testLid else test, GRID_3X4_CENTERS)
                    println(
                        "GRADE cenario=$name pontos=$layoutName variante=$variant grau=${m.degree} " +
                            "erroLooCm=${cm(m.looMeanErrorCm.toDouble())} maxLooCm=${cm(m.looMaxErrorCm.toDouble())} " +
                            "erro3x4Cm=${cm(e.meanCm)} max3x4Cm=${cm(e.maxCm)} porQuadroCm=${cm(e.perFrameCm)}",
                    )
                    // Sanidade: célula 3×4 em 7,1 × 15,4 cm tem ~2,4 × 3,9 cm; erro médio por alvo bem abaixo de meia célula.
                    assertTrue(e.meanCm < 1.2, "$name $layoutName $variant erro ${e.meanCm}")
                    err["$name/$layoutName/$variant/loo"] = m.looMeanErrorCm.toDouble()
                    err["$name/$layoutName/$variant/3x4"] = e.meanCm
                }
            }
        }
        // Com a pálpebra do retrato, a variante com eyeLook* fica melhor (como no A56); sem ela, as duas empatam porque
        // o gerador faz eyeLook* = 2 × íris com o mesmo ruído (limitação do gerador: não diz qual sinal é melhor).
        for (n in listOf("5", "9")) for (kind in listOf("loo", "3x4")) {
            val b = err.getValue("palpebra-retrato/$n/BLENDSHAPES/$kind")
            val i = err.getValue("palpebra-retrato/$n/IRIS_ONLY/$kind")
            assertTrue(b < i, "pálpebra $n pontos $kind: blend $b × íris $i")
        }
    }
}
