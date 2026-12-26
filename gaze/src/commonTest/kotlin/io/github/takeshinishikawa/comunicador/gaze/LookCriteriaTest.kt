package io.github.takeshinishikawa.comunicador.gaze

import kotlin.test.Test
import kotlin.test.assertEquals

/** Os vereditos nos limites exatos da tabela escrita antes do teste. */
class LookCriteriaTest {
    private fun stage(planned: Int, reference: Float, error: Float, targets: Int = planned, difference: Float = error - reference) =
        StageScore(planned, targets, error, PairedDifference(targets, error, reference, difference, 0.1f))

    private fun still(difference: Float = 0f, targets: Int = 24) = stage(24, 1.5f, 1.5f + difference, targets, difference)
    private fun moved(reference: Float, error: Float, targets: Int = 12) = stage(12, reference, error, targets)

    @Test
    fun headEffect() {
        fun judge(reference: Float, error: Float, worse: Float = 0f) = LookCriteria.head(still(worse), moved(reference, error))
        assertEquals(Verdict.PASSED, judge(6f, 3f))
        assertEquals(Verdict.FAILED, judge(6.2f, 3.01f)) // menos da metade, mas acima de 3 cm
        assertEquals(Verdict.FAILED, judge(5f, 2.51f)) // abaixo de 3 cm, mas mais que a metade
        assertEquals(Verdict.PASSED, judge(6f, 3f, worse = 0.1f))
        assertEquals(Verdict.FAILED, judge(6f, 3f, worse = 0.11f))
        assertEquals(Verdict.PASSED, judge(4.6f, 2.3f)) // 4,6 já julga
        assertEquals(Verdict.FAILED, judge(4.6f, 2.31f))
        assertEquals(Verdict.SMALL_MOVEMENT, judge(4.59f, 3f))
        assertEquals(Verdict.SMALL_MOVEMENT, judge(4.59f, 1f))
        assertEquals(Verdict.FAILED, judge(4.59f, 3.01f))
    }

    @Test
    fun recenter() {
        fun judge(error: Float, worse: Float = 0f, perceived: Boolean = true) = LookCriteria.recenter(still(worse), moved(4f, error), perceived)
        assertEquals(Verdict.PASSED, judge(2.3f))
        assertEquals(Verdict.FAILED, judge(2.31f))
        assertEquals(Verdict.PASSED, judge(2.3f, worse = 0.1f))
        assertEquals(Verdict.FAILED, judge(2.3f, worse = 0.11f))
        assertEquals(Verdict.SMALL_MOVEMENT, judge(2.3f, perceived = false)) // não agiu: não pode passar
        assertEquals(Verdict.FAILED, judge(2.31f, perceived = false))
    }

    @Test
    fun homography() {
        fun judge(still: Float, moved: Float) = LookCriteria.homography(still(still), moved(4f, 4f + moved))
        assertEquals(Verdict.PASSED, judge(-0.2f, 0.1f))
        assertEquals(Verdict.FAILED, judge(-0.19f, 0f))
        assertEquals(Verdict.FAILED, judge(-0.2f, 0.11f))
    }

    @Test
    fun lessThanEightyPercentMeasuredIsNotMeasuredInAnyStage() {
        for (judge in listOf<(StageScore, StageScore) -> Verdict>(LookCriteria::head, LookCriteria::homography, { s, m -> LookCriteria.recenter(s, m, true) })) {
            val good = still(-0.2f, targets = 20)
            assertEquals(Verdict.PASSED, judge(good, moved(6f, 2f, targets = 10)))
            assertEquals(Verdict.NOT_MEASURED, judge(still(-0.2f, targets = 19), moved(6f, 2f)))
            assertEquals(Verdict.NOT_MEASURED, judge(good, moved(6f, 2f, targets = 9)))
            assertEquals(Verdict.NOT_MEASURED, judge(good, StageScore(12, 0, Float.NaN, null)))
        }
    }

    @Test
    fun bigAreas() {
        assertEquals(Verdict.PASSED, LookCriteria.areas(AreaScore(12, 12, 11)))
        assertEquals(Verdict.FAILED, LookCriteria.areas(AreaScore(12, 12, 10)))
        assertEquals(Verdict.FAILED, LookCriteria.areas(AreaScore(12, 10, 10))) // o não medido não é acerto
        assertEquals(Verdict.NOT_MEASURED, LookCriteria.areas(AreaScore(12, 9, 9)))
    }

    /** [misses] erros tirados dos lados, mais [cornerMisses] num canto só. */
    private fun eight(runs: Int, misses: Int = 0, cornerMisses: Int = 0, measured: Int = 24 * runs): EightWayScore {
        val hits = EightWay.entries.filter { it != EightWay.CENTER }.associateWith { 3 * runs }.toMutableMap()
        hits[EightWay.DOWN_LEFT] = 3 * runs - cornerMisses
        var left = misses
        for (w in listOf(EightWay.UP, EightWay.LEFT)) {
            val take = minOf(left, 3 * runs)
            hits[w] = 3 * runs - take
            left -= take
        }
        return EightWayScore(runs, 24 * runs, measured, hits, closed = 0, unseparated = 0)
    }

    @Test
    fun eightDirectionsNeedTwoRuns() {
        assertEquals(Verdict.PASSED, LookCriteria.eightWay(eight(1) + eight(1, misses = 4)))
        assertEquals(Verdict.FAILED, LookCriteria.eightWay(eight(2, misses = 5)))
        assertEquals(Verdict.PASSED, LookCriteria.eightWay(eight(2, cornerMisses = 2)))
        assertEquals(Verdict.FAILED, LookCriteria.eightWay(eight(2, cornerMisses = 3)))
        assertEquals(Verdict.NOT_MEASURED, LookCriteria.eightWay(eight(1))) // perfeita, mas é uma só
        assertEquals(Verdict.NOT_MEASURED, LookCriteria.eightWay(eight(1, misses = 4)))
        assertEquals(Verdict.FAILED, LookCriteria.eightWay(eight(1, misses = 5))) // a segunda já não salva
        assertEquals(Verdict.FAILED, LookCriteria.eightWay(eight(1, cornerMisses = 3)))
        assertEquals(Verdict.NOT_MEASURED, LookCriteria.eightWay(eight(2, misses = 6, measured = 38)))
        assertEquals(Verdict.FAILED, LookCriteria.eightWay(eight(2, misses = 6, measured = 39)))
    }
}
