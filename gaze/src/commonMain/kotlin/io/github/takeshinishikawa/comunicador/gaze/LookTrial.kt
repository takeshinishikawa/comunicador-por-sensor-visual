package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.ScreenPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Modelos comparados pelo teste do olhar, sobre as **mesmas amostras**, e contra quem cada um é medido ([reference]): o mesmo
 * modelo sem a mudança.
 */
enum class LookModel(val reference: LookModel?) {
    /** [GridRegression] só íris nos 9 pontos, como sempre foi. */
    TODAY(null),

    /** Mudança 1: [HeadEffect]. */
    HEAD(TODAY),

    /** Mudança 3: recentrar com uma fixação, só com mudança de pose percebida. */
    RECENTER(TODAY),
    HEAD_RECENTER(HEAD),
    HOMOGRAPHY(TODAY),
    HOMOGRAPHY_HEAD(HEAD),
}

/**
 * Um modelo contra a referência nos [targets] alvos que **os dois** mediram. [differenceCm] = média de (erro do modelo − erro da
 * referência), < 0 = melhorou; [standardErrorCm] = erro padrão pareado (ao recentrar é aproximado: os pares dividem fixações).
 */
data class PairedDifference(
    val targets: Int,
    val meanErrorCm: Float,
    val referenceErrorCm: Float,
    val differenceCm: Float,
    val standardErrorCm: Float,
)

/** Erro de um modelo numa etapa; sem o modelo, [measured] = 0 e erro `NaN`. [versus] `null` = é a referência ou nada em comum. */
data class StageScore(val planned: Int, val measured: Int, val meanErrorCm: Float, val versus: PairedDifference?)

/**
 * Previsto × alvo num eixo, em cm (x > 0 direita, y > 0 **para baixo**): desvio médio, ganho (inclinação da reta; 1 = ideal) e
 * espalhamento (desvio padrão do que sobra da reta).
 */
data class AxisReading(val biasCm: Float, val gain: Float, val spreadCm: Float)

data class ScreenReading(val horizontal: AxisReading, val vertical: AxisReading)

/** Alvos da grade 2×3 certos com "vale a área mais próxima"; o alvo não medido não é acerto. */
data class AreaScore(val planned: Int, val measured: Int, val hits: Int)

/** [stillReading]/[movedReading] só em [LookModel.TODAY] e [LookModel.HEAD]; [areas] `null` nos que recentram (parados, dão o mesmo). */
data class ModelScore(
    val still: StageScore,
    val moved: StageScore,
    val stillReading: ScreenReading? = null,
    val movedReading: ScreenReading? = null,
    val areas: AreaScore? = null,
)

/** Quanto a cabeça mudou em relação ao celular: `H − K` por eixo (graus) e distância (cm). */
data class HeadChange(val horizontalDegrees: Float, val verticalDegrees: Float, val distanceCm: Float) {
    /** Mudança que quem usa o app faria o app perceber: ≥ 3° num eixo ou ≥ 4 cm. */
    val isPerceived: Boolean
        get() = abs(horizontalDegrees) >= PERCEIVED_DEGREES || abs(verticalDegrees) >= PERCEIVED_DEGREES || abs(distanceCm) >= PERCEIVED_CM

    companion object {
        const val PERCEIVED_DEGREES: Float = 3f
        const val PERCEIVED_CM: Float = 4f
    }
}

/**
 * O que a etapa do celular andando mostrou. [measured] `false` = a mudança 1 fica "não medida": faltou tempo aceito ou
 * movimento, ou a pose de algum dos 9 pontos.
 */
data class HeadEffectReport(
    val measured: Boolean,
    val frames: Int,
    val acceptedMillis: Long,
    /** Tempo aceito que a etapa exigia ([HeadMotion.Config.minMillis]). */
    val requiredMillis: Long,
    val horizontalSpanDegrees: Float,
    val verticalSpanDegrees: Float,
    /**
     * Efeito da cabeça ÷ efeito do olhar na íris, por radiano, com sinal. Plausível: negativo, perto de −0,6 ([HeadEffect]).
     * Positivo ou bem maior que 1 em módulo é sinal de medida ruim. `NaN` se não medido.
     */
    val horizontalRatio: Float,
    val verticalRatio: Float,
    val whileMoving: MovingError?,
)

/** Resultado do teste do olhar: só agregados, imutável. */
data class LookResult(
    /** Todos os [LookModel], inclusive os não medidos. */
    val models: Map<LookModel, ModelScore>,
    val head: HeadEffectReport,
    /** Parado, recentrando mesmo sem mudança percebida (informação): o que custa uma fixação torta. */
    val alwaysRecenterStill: StageScore,
    /** Íris por cm da tela nos 9 pontos, com sinal (y para baixo); `NaN` sem calibração. */
    val irisPerCmHorizontal: Float,
    val irisPerCmVertical: Float,
    /** Tremor de um quadro (1 desvio), em cm: mediana sobre os pontos da calibração e parados. */
    val tremorHorizontalCm: Float,
    val tremorVerticalCm: Float,
    /** Diferença entre o maior e o menor valor nos alvos parados, sem mexer de propósito; `null` sem pose. */
    val headRangeStill: HeadChange?,
    val stillToMoved: HeadChange?,
    /** Da calibração a cada etapa: é por estas que a mudança 3 decide recentrar. */
    val calibrationToStill: HeadChange?,
    val calibrationToMoved: HeadChange?,
) {
    val verdicts: Map<LookChange, Verdict> get() = LookCriteria.judge(this)
}

/**
 * A conta do teste do olhar (TK-227), feita uma vez no fim sobre medianas por alvo em RAM. Simulação só mostra que a conta fecha;
 * quem decide é o aparelho.
 */
object LookTrial {
    const val STILL_TARGETS: Int = 24
    const val MOVED_TARGETS: Int = 12
    const val AREA_TARGETS: Int = 12

    /** Áreas grandes: os alvos parados que são centros delas ([GridCells.target]) contam para [AreaScore]. */
    val AREAS: GridCells = GridCells(columns = 2, rows = 3)

    /**
     * @param calibration os 9 pontos ([GridLayouts.ninePoints]).
     * @param still alvos medidos com o celular parado: 12 células da 3×4 + 6 centros de [AREAS] duas vezes.
     * @param moved alvos medidos depois de mexer.
     * @param motion quadros do celular andando, olhando [fixedPoint]; `null` = etapa não feita.
     */
    fun evaluate(
        screen: ScreenGeometry,
        calibration: List<GridPointSample>,
        still: List<GridPointSample>,
        moved: List<GridPointSample>,
        motion: HeadMotion?,
        fixedPoint: GridTarget = GridTarget(0.5f, 0.5f),
    ): LookResult = Evaluation(screen, calibration, still, moved, motion, fixedPoint).result()

    private class Miss(val x: Double, val y: Double)

    private class Evaluation(
        private val screen: ScreenGeometry,
        private val calibration: List<GridPointSample>,
        private val still: List<GridPointSample>,
        private val moved: List<GridPointSample>,
        private val motion: HeadMotion?,
        private val fixedPoint: GridTarget,
    ) {
        private val neutral = HeadAngles.medianOf(calibration)

        /** `null` também se algum dos 9 pontos não puder ser corrigido: sem eles não há modelo com a mudança 1. */
        private val effect = motion?.effect()?.takeIf { neutral != null && corrected(calibration, it) != null }
        private val toStill = change(calibration, still)
        private val toMoved = change(calibration, moved)

        /** Leitor de medianas já corrigidas por [e] (ou não, se `null`). `null` se algum dos 9 pontos não puder ser corrigido. */
        private fun regression(e: HeadEffect?): ((GridPointSample) -> ScreenPoint?)? =
            corrected(calibration, e)?.let { GridRegression.fit(it, screen, SignalVariant.IRIS_ONLY) }?.let { m -> { s -> m.predict(s) } }

        private fun homography(e: HeadEffect?): ((GridPointSample) -> ScreenPoint?)? =
            corrected(calibration, e)?.let { Homography.fit(it, screen) }
                ?.let { m -> { s -> m.predict(s.median(GridSignals.H_IRIS), s.median(GridSignals.V_IRIS)) } }

        private fun corrected(samples: List<GridPointSample>, e: HeadEffect?): List<GridPointSample>? =
            if (e == null) samples else samples.map { e.correct(it, neutral!!) ?: return null }

        /** Previsto − alvo por amostra; `null` = não medido. */
        private fun misses(samples: List<GridPointSample>, e: HeadEffect?, read: ((GridPointSample) -> ScreenPoint?)?): List<Miss?> =
            samples.map { s ->
                val p = read?.invoke((if (e == null) s else e.correct(s, neutral!!)) ?: return@map null)
                p?.let { Miss(it.xCm.toDouble() - screen.xCm(s.target.xFrac), it.yCm.toDouble() - screen.yCm(s.target.yFrac)) }
            }

        /** Cada alvo recentrado por cada um dos outros; o erro dele é a média. */
        private fun recentered(all: List<Miss?>): DoubleArray = DoubleArray(all.size) { i ->
            val others = all.filterIndexed { j, m -> j != i && m != null }
            val own = all[i]
            if (own == null || others.isEmpty()) Double.NaN else others.sumOf { hypot(own.x - it!!.x, own.y - it.y) } / others.size
        }

        private fun plain(all: List<Miss?>) = DoubleArray(all.size) { i -> all[i]?.let { hypot(it.x, it.y) } ?: Double.NaN }

        private fun whenPerceived(all: List<Miss?>, change: HeadChange?): DoubleArray = when (change?.isPerceived) {
            null -> DoubleArray(all.size) { Double.NaN } // sem pose não há como perceber nem negar
            true -> recentered(all)
            false -> plain(all)
        }

        fun result(): LookResult {
            val readers = mapOf(
                LookModel.TODAY to (null to regression(null)),
                LookModel.HOMOGRAPHY to (null to homography(null)),
                LookModel.HEAD to (effect to effect?.let { regression(it) }),
                LookModel.HOMOGRAPHY_HEAD to (effect to effect?.let { homography(it) }),
            )
            val stillMisses = readers.mapValues { (_, r) -> misses(still, r.first, r.second) }
            val movedMisses = readers.mapValues { (_, r) -> misses(moved, r.first, r.second) }
            fun errors(misses: Map<LookModel, List<Miss?>>, change: HeadChange?) = LookModel.entries.associateWith { m ->
                when (m) {
                    LookModel.RECENTER, LookModel.HEAD_RECENTER -> whenPerceived(misses.getValue(m.reference!!), change)
                    else -> plain(misses.getValue(m))
                }
            }
            val stillErrors = errors(stillMisses, toStill)
            val movedErrors = errors(movedMisses, toMoved)
            val models = LookModel.entries.associateWith { m ->
                val axes = m == LookModel.TODAY || m == LookModel.HEAD
                ModelScore(
                    still = score(stillErrors.getValue(m), m.reference?.let(stillErrors::getValue), STILL_TARGETS),
                    moved = score(movedErrors.getValue(m), m.reference?.let(movedErrors::getValue), MOVED_TARGETS),
                    stillReading = if (axes) reading(still, stillMisses.getValue(m)) else null,
                    movedReading = if (axes) reading(moved, movedMisses.getValue(m)) else null,
                    areas = stillMisses[m]?.let(::areas),
                )
            }
            val perCmH = irisPerCm(GridSignals.H_IRIS) { screen.xCm(it.xFrac) }
            val perCmV = irisPerCm(GridSignals.V_IRIS) { screen.yCm(it.yFrac) }
            return LookResult(
                models = models,
                head = headReport(perCmH, -perCmV), // y da tela é para baixo; o da íris e o da cabeça, para cima
                alwaysRecenterStill = score(recentered(stillMisses.getValue(LookModel.TODAY)), stillErrors[LookModel.TODAY], STILL_TARGETS),
                irisPerCmHorizontal = perCmH,
                irisPerCmVertical = perCmV,
                tremorHorizontalCm = tremor(perCmH) { it.irisMadH },
                tremorVerticalCm = tremor(perCmV) { it.irisMadV },
                headRangeStill = range(still),
                stillToMoved = change(still, moved),
                calibrationToStill = toStill,
                calibrationToMoved = toMoved,
            )
        }

        private fun score(errors: DoubleArray, reference: DoubleArray?, planned: Int): StageScore {
            val own = errors.filter { !it.isNaN() }
            val both = if (reference == null) emptyList() else errors.indices.filter { !(errors[it] + reference[it]).isNaN() }
            val versus = if (reference == null || both.isEmpty()) null else {
                val d = both.map { errors[it] - reference[it] }
                val mean = d.average()
                PairedDifference(
                    targets = both.size,
                    meanErrorCm = both.map { errors[it] }.average().toFloat(),
                    referenceErrorCm = both.map { reference[it] }.average().toFloat(),
                    differenceCm = mean.toFloat(),
                    standardErrorCm = if (d.size < 2) Float.NaN else sqrt(d.sumOf { (it - mean) * (it - mean) } / (d.size - 1) / d.size).toFloat(),
                )
            }
            return StageScore(maxOf(planned, errors.size), own.size, if (own.isEmpty()) Float.NaN else own.average().toFloat(), versus)
        }

        private fun areas(misses: List<Miss?>): AreaScore {
            val centers = (0 until AREAS.count).map(AREAS::target)
            var planned = 0
            var measured = 0
            var hits = 0
            still.forEachIndexed { i, s ->
                val area = centers.indexOf(s.target)
                if (area < 0) return@forEachIndexed
                planned++
                val m = misses[i] ?: return@forEachIndexed
                measured++
                val x = s.target.xFrac + (m.x / screen.widthCm).toFloat()
                val y = s.target.yFrac + (m.y / screen.heightCm).toFloat()
                if (AREAS.cellAt(x, y, edgeTolerance = Float.POSITIVE_INFINITY) == area) hits++
            }
            return AreaScore(maxOf(planned, AREA_TARGETS), measured, hits)
        }

        private fun reading(samples: List<GridPointSample>, misses: List<Miss?>): ScreenReading? {
            val at = samples.indices.filter { misses[it] != null }
            fun axis(target: (GridTarget) -> Float, miss: (Miss) -> Double): AxisReading? {
                val line = LineFit.of(at.size, { target(samples[at[it]].target).toDouble() }, { target(samples[at[it]].target) + miss(misses[at[it]]!!) })
                return line?.let { AxisReading(at.map { i -> miss(misses[i]!!) }.average().toFloat(), it.slope.toFloat(), it.spread.toFloat()) }
            }
            val h = axis({ screen.xCm(it.xFrac) }, { it.x }) ?: return null
            val v = axis({ screen.yCm(it.yFrac) }, { it.y }) ?: return null
            return ScreenReading(h, v)
        }

        private fun irisPerCm(signal: Int, cm: (GridTarget) -> Float): Float {
            val points = calibration.filter { !it.median(signal).isNaN() }
            return LineFit.of(points.size, { cm(points[it].target).toDouble() }, { points[it].median(signal).toDouble() })?.slope?.toFloat() ?: Float.NaN
        }

        private fun tremor(perCm: Float, mad: (GridPointSample) -> Float): Float {
            val all = (calibration + still).map(mad).filter { it.isFinite() }
            return if (all.isEmpty() || perCm == 0f) Float.NaN else medianOf(all.toFloatArray()) * SIGMA_PER_MAD / abs(perCm)
        }

        private fun headReport(perCmRight: Float, perCmUp: Float): HeadEffectReport {
            val distance = distance(calibration)
            return HeadEffectReport(
                measured = effect != null,
                frames = motion?.accepted ?: 0,
                acceptedMillis = motion?.acceptedMillis ?: 0L,
                requiredMillis = motion?.minMillis ?: 0L,
                horizontalSpanDegrees = motion?.horizontalSpanDegrees ?: 0f,
                verticalSpanDegrees = motion?.verticalSpanDegrees ?: 0f,
                // Perto do centro, 1 rad de olhar anda ~distância cm na tela.
                horizontalRatio = if (effect == null) Float.NaN else effect.horizontalPerRadian / (perCmRight * distance),
                verticalRatio = if (effect == null) Float.NaN else effect.verticalPerRadian / (perCmUp * distance),
                whileMoving = if (effect == null) null else motion?.errorWhileMoving(fixedPoint, screen, neutral!!, ::regression),
            )
        }

        private fun distance(samples: List<GridPointSample>): Float =
            samples.mapNotNull { it.pose?.headZ }.let { if (it.isEmpty()) Float.NaN else medianOf(it.toFloatArray()) }

        private fun change(from: List<GridPointSample>, to: List<GridPointSample>): HeadChange? {
            val a = HeadAngles.medianOf(from) ?: return null
            val b = HeadAngles.medianOf(to) ?: return null
            return HeadChange((b.horizontal - a.horizontal) * DEGREES, (b.vertical - a.vertical) * DEGREES, distance(to) - distance(from))
        }

        private fun range(samples: List<GridPointSample>): HeadChange? {
            val poses = samples.mapNotNull { it.pose }
            val angles = poses.mapNotNull { HeadAngles.of(it) }
            if (angles.isEmpty()) return null
            fun wide(v: List<Float>) = v.max() - v.min()
            return HeadChange(wide(angles.map { it.horizontal }) * DEGREES, wide(angles.map { it.vertical }) * DEGREES, wide(poses.map { it.headZ }))
        }
    }

    private const val SIGMA_PER_MAD = 1.4826f
    private const val DEGREES = (180.0 / PI).toFloat()
}
