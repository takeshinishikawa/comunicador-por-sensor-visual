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
        motion: HeadMotion? = eye.motion(shift = 0.03f),
        still: List<GridPointSample> = stillTargets().map { eye.sample(it) },
        moved: List<GridPointSample> = GRID_3X4_CENTERS.map { aside(it) },
        calibration: List<GridPointSample> = nine,
    ) = LookTrial.evaluate(PHONE_PORTRAIT, calibration, still, moved, motion)

    private fun near(expected: Float, actual: Float, tolerance: Float) =
        assertTrue(abs(expected - actual) <= tolerance, "esperado $expected, veio $actual")

    /**
     * O efeito aprendido desfaz o movimento mesmo com o centro deslocado nos quadros em que foi aprendido (`shift`): se o
     * intercepto entrasse na correção, o erro mudaria com ele.
     */
    @Test
    fun headEffectUndoesTheMoveWithoutRecentering() {
        val r = evaluate()
        val head = r.models.getValue(LookModel.HEAD)
        assertTrue(r.models.getValue(LookModel.TODAY).moved.meanErrorCm > 5f)
        assertTrue(head.moved.meanErrorCm < 0.15f, "${head.moved}")
        assertTrue(head.still.meanErrorCm < 0.15f, "${head.still}")
        assertEquals(evaluate(motion = eye.motion(shift = 0f)).models.getValue(LookModel.HEAD).moved.meanErrorCm, head.moved.meanErrorCm, 0.01f)
        assertEquals(Verdict.PASSED, r.verdicts[LookChange.HEAD])
        assertTrue(r.models.getValue(LookModel.HOMOGRAPHY_HEAD).moved.meanErrorCm < 0.02f)
        assertTrue(r.models.getValue(LookModel.HOMOGRAPHY).moved.meanErrorCm > 5f)
        for (m in listOf(LookModel.HOMOGRAPHY_HEAD, LookModel.HEAD_RECENTER)) { // comparados à mudança 1 sozinha, não a hoje
            assertEquals(head.moved.meanErrorCm, assertNotNull(r.models.getValue(m).moved.versus).referenceErrorCm, 1e-5f)
        }
        // Razão cabeça/olhar com o sinal: −0,2 ÷ (0,009 × 45) e −0,15 ÷ (0,007 × 45).
        near(-0.494f, r.head.horizontalRatio, 0.01f)
        near(-0.476f, r.head.verticalRatio, 0.01f)
        near(0.009f, r.irisPerCmHorizontal, 1e-5f)
        near(-0.007f, r.irisPerCmVertical, 1e-5f)
        near(0.741f, r.tremorHorizontalCm, 0.002f)
        near(0.741f, r.tremorVerticalCm, 0.002f)
    }

    /** Quem vira um pouco a cabeça para cada um dos 9 pontos: os modelos com a mudança 1 são ajustados na íris já corrigida. */
    @Test
    fun aHeadThatFollowsTheNinePointsDoesNotSpoilTheModel() {
        val following = GridLayouts.ninePoints().map { eye.sample(it, yaw = 6 * (it.xFrac - 0.5f) / 0.8f, pitch = -6 * (it.yFrac - 0.5f) / 0.8f) }
        val r = evaluate(calibration = following)
        for ((m, limit) in listOf(LookModel.HEAD to 0.15f, LookModel.HOMOGRAPHY_HEAD to 0.02f)) {
            val score = r.models.getValue(m)
            assertTrue(score.still.meanErrorCm < limit && score.moved.meanErrorCm < limit, "$m: ${score.still} ${score.moved}")
        }
    }

    /** Ponto fixo com o celular andando: antes erra pelo movimento; depois, aprendido na outra metade, quase nada. */
    @Test
    fun errorWhileMovingIsMeasuredOnFramesTheEffectDidNotLearnFrom() {
        val e = assertNotNull(evaluate(motion = eye.motion()).head.whileMoving)
        assertTrue(e.beforeCm > 1f && e.afterCm < 0.1f, "$e")
        // Uma relação que muda de sinal entre os blocos não se generaliza: medir onde aprendeu esconderia isso.
        val fake = HeadMotion()
        for (i in 0 until 240) {
            val swing = ExactEye.triangle(i / 60f)
            val f = eye.frame(i, 6 * swing, 6 * ExactEye.triangle(i / 48f), 0f, 0f)
            val sign = if (f.tsNanos / 500_000_000L % 2 == 0L) 1f else -1f
            fake.onFrame(f.copy(irisLeftX = f.irisLeftX + sign * swing * 0.05f, irisRightX = f.irisRightX + sign * swing * 0.05f))
        }
        val bad = assertNotNull(evaluate(motion = fake).head.whileMoving)
        assertTrue(bad.afterCm > bad.beforeCm, "$bad")
    }

    @Test
    fun withoutTheEffectOnlyItsModelsAreNotMeasured() {
        for (m in listOf(null, HeadMotion(), eye.motion(vertical = 0f))) {
            val r = evaluate(motion = m)
            assertFalse(r.head.measured)
            assertNull(r.head.whileMoving)
            assertTrue(r.head.horizontalRatio.isNaN())
            for (id in listOf(LookModel.HEAD, LookModel.HEAD_RECENTER, LookModel.HOMOGRAPHY_HEAD)) {
                assertEquals(0, r.models.getValue(id).still.measured)
                assertEquals(0, r.models.getValue(id).moved.measured)
            }
            assertEquals(Verdict.NOT_MEASURED, r.verdicts[LookChange.HEAD])
            assertEquals(Verdict.NOT_MEASURED, r.verdicts[LookChange.HOMOGRAPHY_HEAD])
            assertEquals(Verdict.PASSED, r.verdicts[LookChange.RECENTER])
            assertEquals(24, r.models.getValue(LookModel.TODAY).still.measured)
            assertEquals(12, r.models.getValue(LookModel.HOMOGRAPHY).moved.measured)
        }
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
        assertEquals(12, oneMissing.models.getValue(LookModel.TODAY).moved.measured)
        assertEquals(11, oneMissing.models.getValue(LookModel.HEAD).moved.measured)
        assertEquals(11, assertNotNull(oneMissing.models.getValue(LookModel.HEAD).moved.versus).targets)

        // Um dos 9 pontos sem pose: não há modelo com a mudança 1, e o relatório diz o mesmo que o veredito.
        val hole = evaluate(calibration = GridLayouts.ninePoints().mapIndexed { i, t -> eye.sample(t, pose = i != 4) })
        assertFalse(hole.head.measured)
        assertEquals(0, hole.models.getValue(LookModel.HEAD).still.measured)
        assertEquals(Verdict.NOT_MEASURED, hole.verdicts[LookChange.HEAD])
        assertEquals(24, hole.models.getValue(LookModel.TODAY).still.measured)

        val none = evaluate(
            calibration = GridLayouts.ninePoints().map { eye.sample(it, pose = false) },
            still = stillTargets().map { eye.sample(it, pose = false) }, moved = GRID_3X4_CENTERS.map { aside(it, pose = false) },
        )
        assertNull(none.calibrationToMoved)
        assertNull(none.headRangeStill)
        assertFalse(none.head.measured)
        assertEquals(24, none.models.getValue(LookModel.HOMOGRAPHY).still.measured)
        assertEquals(Verdict.NOT_MEASURED, none.verdicts[LookChange.RECENTER])
        assertEquals(Verdict.NOT_MEASURED, none.verdicts[LookChange.HEAD])
    }

    @Test
    fun anInterruptedOrEmptyTestIsNotMeasured() {
        for (r in listOf(evaluate(calibration = emptyList(), still = emptyList(), moved = emptyList()), evaluate(calibration = nine.take(3)))) {
            assertEquals(0, r.models.getValue(LookModel.TODAY).still.measured)
            for ((change, verdict) in r.verdicts) assertEquals(Verdict.NOT_MEASURED, verdict, "$change")
        }
        val cut = evaluate(moved = GRID_3X4_CENTERS.take(9).map { aside(it) })
        assertEquals(12, cut.models.getValue(LookModel.HEAD).moved.planned)
        assertEquals(Verdict.NOT_MEASURED, cut.verdicts[LookChange.HEAD])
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
