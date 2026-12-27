package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A avaliação inteira com resposta conhecida ([ExactEye]). O encolhimento da regressão de hoje (λ) deixa ~0,1 cm sem culpa de ninguém. */
class LookTrialTest {
    private val eye = ExactEye()
    private val nine = GridLayouts.ninePoints().map { eye.sample(it) }

    /** Celular 9 cm para o lado: rosto e ângulo mudam juntos. */
    private fun aside(t: GridTarget, pose: Boolean = true) = eye.sample(t, yaw = 3f, pitch = -4f, faceX = 0.16f, faceY = 0.03f, pose = pose)

    private fun evaluate(
        still: List<GridPointSample> = stillTargets().map { eye.sample(it) },
        moved: List<GridPointSample> = GRID_3X4_CENTERS.map { aside(it) },
        calibration: List<GridPointSample> = nine,
    ) = LookTrial.evaluate(PHONE_PORTRAIT, calibration, still, moved)

    private fun near(expected: Float, actual: Float, tolerance: Float) =
        assertTrue(abs(expected - actual) <= tolerance, "esperado $expected, veio $actual")

    /** Celular 9 cm ao lado: recentrar desfaz o erro, a homografia sozinha não; escala e tremor saem dos 9 pontos. */
    @Test
    fun recenteringUndoesTheMove() {
        val r = evaluate()
        assertTrue(r.models.getValue(LookModel.TODAY).moved.meanErrorCm > 5f)
        assertTrue(r.models.getValue(LookModel.HOMOGRAPHY).moved.meanErrorCm > 5f)
        assertTrue(r.models.getValue(LookModel.RECENTER).moved.meanErrorCm < 0.15f, "${r.models[LookModel.RECENTER]}")
        assertEquals(Verdict.PASSED, r.verdicts[LookChange.RECENTER])
        for (m in listOf(LookModel.HOMOGRAPHY, LookModel.RECENTER)) {
            assertEquals(r.models.getValue(LookModel.TODAY).moved.meanErrorCm, assertNotNull(r.models.getValue(m).moved.versus).referenceErrorCm, 1e-5f)
        }
        near(0.009f, r.irisPerCmHorizontal, 1e-5f)
        near(-0.007f, r.irisPerCmVertical, 1e-5f)
        near(0.741f, r.tremorHorizontalCm, 0.002f)
        near(0.741f, r.tremorVerticalCm, 0.002f)
    }

    /** "Hoje" é a [GridRegression] de sempre, alvo a alvo. */
    @Test
    fun todayIsTheUnchangedRegression() {
        val still = stillTargets().mapIndexed { i, t -> eye.sample(t, missXCm = i % 3 - 1f, missYCm = i % 2f) }
        val model = assertNotNull(GridRegression.fit(nine, PHONE_PORTRAIT, SignalVariant.IRIS_ONLY))
        val score = GridScore.of(model, still, still.map { GridCells().cellAt(it.target.xFrac, it.target.yFrac) }, GridCells())
        val today = evaluate(still = still).models.getValue(LookModel.TODAY)
        assertEquals(score.meanErrorCm, today.still.meanErrorCm, 1e-4f)
        assertEquals(score.biasXCm, assertNotNull(today.stillReading).horizontal.biasCm, 1e-4f)
        assertEquals(score.biasYCm, today.stillReading!!.vertical.biasCm, 1e-4f)
    }

    /** Fixações a ±1 cm: cada alvo recentrado por outro erra 0 (mesmo lado) ou 2 (lado oposto); a conta fecha na mão. */
    @Test
    fun recenteringAveragesEveryPairAndOnlyActsWhenTheMoveIsPerceived() {
        fun crooked(targets: List<GridTarget>, yaw: Float) = targets.mapIndexed { i, t -> eye.sample(t, yaw = yaw, missXCm = if (i % 2 == 0) 1f else -1f) }
        fun run(yaw: Float) = evaluate(still = crooked(stillTargets(), 0f), moved = crooked(GRID_3X4_CENTERS, yaw))
        val r = run(3.01f)
        val m = r.models.getValue(LookModel.RECENTER)
        near(6 * 2f / 11, m.moved.meanErrorCm, 0.06f)
        near(1f, m.still.meanErrorCm, 0.06f) // parado não mexeu: fica como hoje
        assertEquals(0f, assertNotNull(m.still.versus).differenceCm)
        near(12 * 2f / 23, r.alwaysRecenterStill.meanErrorCm, 0.06f)
        assertTrue(assertNotNull(r.calibrationToMoved).isPerceived)

        val small = run(2.99f)
        assertFalse(assertNotNull(small.calibrationToMoved).isPerceived)
        assertEquals(small.models.getValue(LookModel.TODAY).moved.meanErrorCm, small.models.getValue(LookModel.RECENTER).moved.meanErrorCm)
        assertEquals(Verdict.SMALL_MOVEMENT, small.verdicts[LookChange.RECENTER])

        val farther = evaluate(moved = GRID_3X4_CENTERS.map { eye.sample(it, z = eye.distance + 4f) })
        assertTrue(assertNotNull(farther.calibrationToMoved).isPerceived)
        near(4f, assertNotNull(farther.stillToMoved).distanceCm, 1e-3f)
    }

    /** A mudança conta desde os 9 pontos, que é o que o app conhece; a deriva até os alvos parados não a esconde nem a inventa. */
    @Test
    fun theMoveIsPerceivedAgainstTheNinePointsNotTheStillTargets() {
        fun run(yaw: Float) = evaluate(still = stillTargets().map { eye.sample(it, yaw = 2f) }, moved = GRID_3X4_CENTERS.map { eye.sample(it, yaw = yaw) })
        val drifted = run(4f) // 4° dos 9 pontos, 2° dos parados
        near(4f, assertNotNull(drifted.calibrationToMoved).horizontalDegrees, 1e-3f)
        near(2f, assertNotNull(drifted.stillToMoved).horizontalDegrees, 1e-3f)
        assertTrue(drifted.models.getValue(LookModel.TODAY).moved.meanErrorCm > 1f)
        assertTrue(drifted.models.getValue(LookModel.RECENTER).moved.meanErrorCm < 0.15f)
        assertEquals(Verdict.PASSED, drifted.verdicts[LookChange.RECENTER])

        val back = run(-1.5f) // 1,5° dos 9 pontos, 3,5° dos parados
        assertEquals(back.models.getValue(LookModel.TODAY).moved.meanErrorCm, back.models.getValue(LookModel.RECENTER).moved.meanErrorCm)
        assertEquals(Verdict.SMALL_MOVEMENT, back.verdicts[LookChange.RECENTER])
    }

    @Test
    fun axisReadingSplitsBiasGainAndSpread() {
        // Quem olha só 80% do caminho em x, a partir do centro, e 0,5 cm abaixo.
        val still = stillTargets().map { eye.sample(it, missXCm = -0.2f * (PHONE_PORTRAIT.xCm(it.xFrac) - PHONE_PORTRAIT.widthCm / 2), missYCm = 0.5f) }
        val a = assertNotNull(evaluate(still = still).models.getValue(LookModel.TODAY).stillReading)
        near(0f, a.horizontal.biasCm, 0.02f)
        near(0.8f, a.horizontal.gain, 0.02f)
        near(0.5f, a.vertical.biasCm, 0.02f)
        near(1f, a.vertical.gain, 0.02f)
        assertTrue(a.horizontal.spreadCm < 0.02f && a.vertical.spreadCm < 0.02f)
        val shaky = stillTargets().mapIndexed { i, t -> eye.sample(t, missYCm = if (i % 2 == 0) 1f else -1f) }
        near(1f, assertNotNull(evaluate(still = shaky).models.getValue(LookModel.TODAY).stillReading).vertical.spreadCm, 0.1f)
    }

    /** Só os 12 alvos que são centros da 2×3 contam, e a previsão fora da tela vale a área da borda. */
    @Test
    fun bigAreasTakeTheNearestOne() {
        val areas = (0 until LookTrial.AREAS.count).map(LookTrial.AREAS::target)
        fun hits(miss: (GridTarget) -> Pair<Float, Float>) = evaluate(
            still = stillTargets().map { t -> miss(t).let { eye.sample(t, missXCm = it.first, missYCm = it.second) } },
        ).models.getValue(LookModel.TODAY).areas
        assertEquals(AreaScore(12, 12, 12), hits { 0f to 0f })
        assertEquals(AreaScore(12, 12, 12), hits { t -> (if (t.xFrac < 0.5f) -5f else 5f) to 0f }) // bem fora da tela
        assertEquals(AreaScore(12, 12, 12), hits { t -> if (t in areas) 0f to 0f else 0f to 20f }) // os da 3×4 não contam
        assertEquals(AreaScore(12, 12, 10), hits { t -> if (t == areas[0]) 4f to 0f else 0f to 0f })
    }

    /** Alvo sem pose não derruba os outros; sem pose nenhuma, o que depende dela não é medido e nada explode. */
    @Test
    fun missingPoseOnlyRemovesWhatNeedsIt() {
        val oneMissing = evaluate(moved = GRID_3X4_CENTERS.mapIndexed { i, t -> aside(t, pose = i != 0) })
        assertEquals(12, oneMissing.models.getValue(LookModel.RECENTER).moved.versus?.targets)

        val none = evaluate(
            calibration = GridLayouts.ninePoints().map { eye.sample(it, pose = false) },
            still = stillTargets().map { eye.sample(it, pose = false) }, moved = GRID_3X4_CENTERS.map { aside(it, pose = false) },
        )
        assertNull(none.calibrationToMoved)
        assertNull(none.headRangeStill)
        assertEquals(24, none.models.getValue(LookModel.HOMOGRAPHY).still.measured)
        assertEquals(Verdict.NOT_MEASURED, none.verdicts[LookChange.RECENTER])
    }

    @Test
    fun anInterruptedOrEmptyTestIsNotMeasured() {
        for (r in listOf(evaluate(calibration = emptyList(), still = emptyList(), moved = emptyList()), evaluate(calibration = nine.take(3)))) {
            assertEquals(0, r.models.getValue(LookModel.TODAY).still.measured)
            for ((change, verdict) in r.verdicts) assertEquals(Verdict.NOT_MEASURED, verdict, "$change")
        }
        val cut = evaluate(moved = GRID_3X4_CENTERS.take(9).map { aside(it) })
        assertEquals(12, cut.models.getValue(LookModel.RECENTER).moved.planned)
        assertEquals(Verdict.NOT_MEASURED, cut.verdicts[LookChange.RECENTER])
    }

    @Test
    fun pairedDifferenceHasItsStandardError() {
        // Parado, o de hoje e a homografia olham os mesmos alvos: a diferença é a do encolhimento da regressão.
        val r = evaluate()
        val d = assertNotNull(r.models.getValue(LookModel.HOMOGRAPHY).still.versus)
        assertEquals(24, d.targets)
        assertEquals(d.meanErrorCm - d.referenceErrorCm, d.differenceCm, 1e-5f)
        assertTrue(d.differenceCm < 0f && d.standardErrorCm > 0f && d.standardErrorCm < 0.05f, "$d")
        assertNull(r.models.getValue(LookModel.TODAY).still.versus)
    }
}
