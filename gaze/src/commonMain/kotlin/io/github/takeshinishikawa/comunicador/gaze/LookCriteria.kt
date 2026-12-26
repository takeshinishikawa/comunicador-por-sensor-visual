package io.github.takeshinishikawa.comunicador.gaze

enum class Verdict { PASSED, FAILED, NOT_MEASURED, SMALL_MOVEMENT }

/** O que o teste do olhar julga. As 8 direções ficam à parte ([LookCriteria.eightWay]): precisam de duas execuções. */
enum class LookChange { HEAD, RECENTER, HOMOGRAPHY, HOMOGRAPHY_HEAD, AREAS_2X3 }

/**
 * Critérios do teste do olhar, **escritos antes do teste** (26/12/2026; `docs/f0/gaze_notas.md`): não mudam depois do resultado. Uma
 * execução não decide; duas confirmam. As comparações com a referência usam os alvos que os dois modelos mediram; se forem
 * menos de [MIN_MEASURED] dos previstos, em qualquer etapa, não julga.
 */
object LookCriteria {
    const val MIN_MEASURED: Float = 0.8f
    const val MAX_WORSE_CM: Float = 0.1f
    const val HEAD_MOVED_MAX_CM: Float = 3.0f
    const val HEAD_MOVED_MAX_RATIO: Float = 0.5f

    /** Abaixo disto o de hoje errou pouco depois de mexer: metade seria menos que o melhor já medido (2,3 cm). */
    const val SMALL_MOVEMENT_BELOW_CM: Float = 4.6f
    const val RECENTER_MOVED_MAX_CM: Float = 2.3f
    const val HOMOGRAPHY_MIN_GAIN_CM: Float = 0.2f
    const val AREAS_MIN_HITS: Float = 0.9f
    const val EIGHT_WAY_PLANNED: Int = 48
    const val EIGHT_WAY_MIN_HITS: Int = 44
    const val EIGHT_WAY_MIN_CORNER_HITS: Int = 4

    /** Folga para o arredondamento de `Float` no limite exato. */
    private const val EPS = 1e-4f

    fun judge(r: LookResult): Map<LookChange, Verdict> {
        fun of(m: LookModel) = r.models.getValue(m)
        return mapOf(
            LookChange.HEAD to head(of(LookModel.HEAD).still, of(LookModel.HEAD).moved),
            LookChange.RECENTER to
                recenter(of(LookModel.RECENTER).still, of(LookModel.RECENTER).moved, r.calibrationToMoved?.isPerceived == true),
            LookChange.HOMOGRAPHY to homography(of(LookModel.HOMOGRAPHY).still, of(LookModel.HOMOGRAPHY).moved),
            LookChange.HOMOGRAPHY_HEAD to homography(of(LookModel.HOMOGRAPHY_HEAD).still, of(LookModel.HOMOGRAPHY_HEAD).moved),
            LookChange.AREAS_2X3 to areas(checkNotNull(of(LookModel.TODAY).areas)),
        )
    }

    /** Mudança 1. Com movimento pequeno e erro ≤ 3 cm não julga, nem para aprovar. */
    fun head(still: StageScore, moved: StageScore): Verdict = judged(still, moved) { s, m ->
        when {
            m.referenceErrorCm < SMALL_MOVEMENT_BELOW_CM - EPS && m.meanErrorCm <= HEAD_MOVED_MAX_CM + EPS -> Verdict.SMALL_MOVEMENT
            else -> passed(
                m.meanErrorCm <= HEAD_MOVED_MAX_CM + EPS && m.meanErrorCm <= HEAD_MOVED_MAX_RATIO * m.referenceErrorCm + EPS && notWorse(s),
            )
        }
    }

    /**
     * Mudança 3. Se a mudança de pose nem foi percebida depois de mexer, ela não agiu: o que passaria vira
     * [Verdict.SMALL_MOVEMENT], porque um PASSOU ali seria do modelo de hoje.
     */
    fun recenter(still: StageScore, moved: StageScore, movementPerceived: Boolean): Verdict = judged(still, moved) { s, m ->
        when {
            !(m.meanErrorCm <= RECENTER_MOVED_MAX_CM + EPS && notWorse(s)) -> Verdict.FAILED
            movementPerceived -> Verdict.PASSED
            else -> Verdict.SMALL_MOVEMENT
        }
    }

    /** Homografia, contra a referência dela ([LookModel.reference]). */
    fun homography(still: StageScore, moved: StageScore): Verdict =
        judged(still, moved) { s, m -> passed(s.differenceCm <= -HOMOGRAPHY_MIN_GAIN_CM + EPS && notWorse(m)) }

    fun areas(score: AreaScore): Verdict =
        if (!enough(score.measured, score.planned)) Verdict.NOT_MEASURED else passed(score.hits >= AREAS_MIN_HITS * score.planned - EPS)

    /**
     * Oito direções: julga as **duas execuções somadas** ([EightWayScore.plus]). Com uma só, reprova se a segunda já não puder
     * salvar; senão [Verdict.NOT_MEASURED]. O descanso de 2 min sem escolha é outro teste.
     */
    fun eightWay(score: EightWayScore): Verdict {
        require(score.planned <= EIGHT_WAY_PLANNED) { "no máximo duas execuções" }
        val left = EIGHT_WAY_PLANNED - score.planned
        val leftPerWay = left / 8
        val possible = score.totalHits + left >= EIGHT_WAY_MIN_HITS &&
            EightWay.entries.filter { it.isCorner }.all { score.hitsAt(it) + leftPerWay >= EIGHT_WAY_MIN_CORNER_HITS }
        return when {
            !enough(score.measured, score.planned) -> Verdict.NOT_MEASURED
            !possible -> Verdict.FAILED
            left > 0 -> Verdict.NOT_MEASURED
            else -> Verdict.PASSED
        }
    }

    private inline fun judged(still: StageScore, moved: StageScore, verdict: (PairedDifference, PairedDifference) -> Verdict): Verdict {
        val s = still.versus
        val m = moved.versus
        if (s == null || m == null || !enough(s.targets, still.planned) || !enough(m.targets, moved.planned)) return Verdict.NOT_MEASURED
        return verdict(s, m)
    }

    private fun notWorse(d: PairedDifference) = d.differenceCm <= MAX_WORSE_CM + EPS

    private fun enough(measured: Int, planned: Int) = measured >= MIN_MEASURED * planned - EPS

    private fun passed(ok: Boolean) = if (ok) Verdict.PASSED else Verdict.FAILED
}
