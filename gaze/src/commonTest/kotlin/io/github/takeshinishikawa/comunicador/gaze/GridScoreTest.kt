package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GridScoreTest {
    private val cells = GridCells()

    /** Modelo sem ruído: mapeia exatamente o olhar sintético ([gazeAt]) para a tela. */
    private val model: CalibrationModel = assertNotNull(
        GridRegression.fit(
            GridLayouts.fivePoints().map { sample(it) }, PHONE_PORTRAIT, SignalVariant.IRIS_ONLY,
            GridRegression.Config(lambdaDegree1 = 1e-9),
        ),
    )

    /** Amostra de quem olha [dxCm]/[dyCm] ao lado do alvo. */
    private fun sample(t: GridTarget, dxCm: Float = 0f, dyCm: Float = 0f): GridPointSample {
        val (x, y) = gazeAt(PHONE_PORTRAIT, PHONE_PORTRAIT.xCm(t.xFrac) + dxCm, PHONE_PORTRAIT.yCm(t.yFrac) + dyCm)
        return GridPointSample(t, floatArrayOf(x, y, Float.NaN, Float.NaN), 20)
    }

    @Test
    fun cellAtCoversTheAreaAndToleratesTheEdgeOnlyWhenAsked() {
        for (c in 0 until cells.count) {
            val t = cells.target(c)
            assertEquals(c, cells.cellAt(t.xFrac, t.yFrac))
            assertEquals(c / 3, cells.rowOf(c))
        }
        assertEquals(-1, cells.cellAt(-0.1f, -0.1f)) // fora da área não acerta
        val half = GridCells.EDGE_TOLERANCE
        assertEquals(0, cells.cellAt(-0.1f, -0.1f, half)) // até meia célula fora: célula da borda
        assertEquals(11, cells.cellAt(1.1f, 1.1f, half))
        assertEquals(-1, cells.cellAt(-0.2f, 0.5f, half)) // 0,6 célula para fora: nada
        assertEquals(-1, cells.cellAt(0.5f, 1.2f, half))
        assertEquals(-1, cells.cellAt(Float.NaN, 0.5f))
    }

    @Test
    fun shuffledVisitsEveryCellWithoutImmediateRepeats() {
        for (seed in 0 until 200) {
            val order = cells.shuffled(2, Random(seed))
            assertEquals(24, order.size)
            for (c in 0 until 12) assertEquals(2, order.count { it == c })
            assertTrue(order.zipWithNext().none { (a, b) -> a == b }, "semente $seed: $order")
        }
    }

    @Test
    fun scoresHitsErrorsAndBiasPerRow() {
        val planned = (0 until 12).toList()
        // Linha 0 exata; linha 1 a 1 cm para a direita (acerta: meia célula ≈ 1,19 cm); linha 2 a 1,5 cm (erra);
        // linha 3 sem amostras.
        val samples = planned.filter { it < 9 }.map { c -> sample(cells.target(c), dxCm = floatArrayOf(0f, 1f, 1.5f)[cells.rowOf(c)]) }
        val s = GridScore.of(model, samples, planned, cells)
        assertEquals(12, s.planned)
        assertEquals(9, s.measured)
        // Na linha 2, a coluna da direita sai da área: não é acerto, só entra na conta com tolerância de borda.
        assertEquals(listOf(3, 3, 0, 0), s.rows.map { it.hits })
        assertEquals(0.5f, s.hitRate)
        assertEquals(7, s.hitsWithEdge)
        assertTrue(abs(s.rows[0].meanErrorCm) < 0.01f)
        assertTrue(abs(s.rows[1].meanErrorCm - 1f) < 0.01f)
        assertTrue(s.rows[3].meanErrorCm.isNaN())
        assertTrue(abs(s.biasXCm - 2.5f / 3f) < 0.01f && abs(s.biasYCm) < 0.01f)
        assertTrue(abs(s.maxErrorCm - 1.5f) < 0.01f)
        assertTrue(abs(s.topRowsErrorCm(2) - 0.5f) < 0.01f)
    }

    @Test
    fun criteriaAreAbsoluteAndNeedMostTargetsMeasured() {
        val criteria = GridCriteria()
        val planned = (0 until 12).toList()
        // Meia célula do menor lado: 7,1 cm / 3 / 2.
        assertTrue(abs(criteria.maxDriftErrorCm(PHONE_PORTRAIT, cells) - 1.19f) < 0.01f)
        val good = GridScore.of(model, planned.map { sample(cells.target(it), dxCm = 1f) }, planned, cells)
        assertTrue(criteria.hitRateOk(good) && criteria.topRowsOk(good) && criteria.driftOk(good, PHONE_PORTRAIT, cells))
        val far = GridScore.of(model, planned.map { sample(cells.target(it), dyCm = 1.6f) }, planned, cells)
        assertTrue(criteria.hitRateOk(far)) // célula tem 3,9 cm de altura: acerta mesmo longe
        assertFalse(criteria.topRowsOk(far))
        assertFalse(criteria.driftOk(far, PHONE_PORTRAIT, cells))
        // Poucos alvos medidos nunca aprovam, por melhor que seja o erro deles.
        val few = GridScore.of(model, planned.filter { it % 3 == 0 }.map { sample(cells.target(it)) }, planned, cells)
        assertFalse(criteria.hitRateOk(few) || criteria.topRowsOk(few) || criteria.driftOk(few, PHONE_PORTRAIT, cells))
        val none = GridScore.of(model, emptyList(), planned, cells)
        assertFalse(criteria.hitRateOk(none) || criteria.topRowsOk(none) || criteria.driftOk(none, PHONE_PORTRAIT, cells))
    }

    @Test
    fun averagingFixationsReducesDriftBias() {
        val c = GridTarget(0.5f, 0.5f)
        val fixations = listOf(sample(c, dxCm = 0.6f), sample(c, dxCm = -0.3f), sample(c, dxCm = -0.3f))
        val one = assertNotNull(DriftCorrection.correct(model, fixations.first()))
        val three = assertNotNull(DriftCorrection.correct(model, fixations))
        assertTrue(abs(one.offsetXCm + 0.6f) < 0.01f)
        assertTrue(abs(three.offsetXCm) < 0.01f)
        assertEquals(null, DriftCorrection.correct(model, emptyList()))
    }
}
