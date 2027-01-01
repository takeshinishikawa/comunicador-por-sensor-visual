package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs

/**
 * Movimentos pedidos no teste de movimento (TK-221), na ordem. Cada um parte da posição da calibração: a fala do seguinte
 * desfaz o anterior.
 */
enum class TestMovement { CHIN_DOWN, PHONE_ASIDE, PHONE_FARTHER }

/**
 * Liga o **teste de movimento** no [GuidedOrientationProtocol]: uma orientação só (a do aparelho em
 * [GuidedOrientationProtocol.start]), uma calibração, a medida parada e uma medida depois de cada um dos [moves], sem
 * recalibrar. Um [OrientationResult] por etapa, com [OrientationResult.movement].
 */
data class MovementPlan(
    /** Lado maior da tela em cm (posição do centro em relação à câmera); `NaN` = desconhecido. */
    val screenLongSideCm: Float = Float.NaN,
    val moves: List<TestMovement> = TestMovement.entries,
    /**
     * 12 alvos por etapa. Descanso maior que o do teste guiado porque o início do alvo não confere se o olhar voltou ao
     * neutro (só se parou); alvo de 2,5 s para as 48 medidas caberem em ~4 min.
     */
    val trial: DirectionAccuracyTrial.Config = DirectionAccuracyTrial.Config(
        perDirection = 3,
        firstRestMillis = 1_000L,
        restMillis = 1_000L,
        timeoutMillis = 2_500L,
        maxCenterWaitMillis = 2_500L,
        pauseForCenterPrompt = true,
        pauseBeforeTarget = true,
        checkBeforeTarget = true,
    ),
    /** Pose parada por este tempo, já com o movimento pedido visível, antes de medir. */
    val settleMillis: Long = 1_000L,
    /** Limite da espera pelo movimento, contado do fim da fala; nele, mede como está (sem rosto, avisa e espera só mais uma vez). */
    val maxWaitMillis: Long = 10_000L,
) {
    init {
        require(moves.isNotEmpty()) { "sem movimentos" }
        require(trial.pauseForCenterPrompt && trial.pauseBeforeTarget) { "o roteiro fala o centro e cada alvo" }
        require(settleMillis in 1..maxWaitMillis) { "espera inválida" }
    }
}

/**
 * Deslocamento do centro numa etapa, na escala do sinal normalizado (1 = um extremo calibrado; > 0 = direita/cima), com a
 * pessoa olhando o centro: mediana **medida** (sem compensação) × **prevista** pela compensação de pose, sem a zona morta e
 * sem o limite dela. Só os quadros de centro estável que antecederam um alvo; `NaN` sem nenhum.
 */
data class CenterShift(
    val measuredHorizontal: Float,
    val predictedHorizontal: Float,
    val measuredVertical: Float,
    val predictedVertical: Float,
)

/** O que o teste de movimento acrescenta a uma etapa. */
data class MovementStage(
    /** `null` = a medida parada, antes de mover. */
    val movement: TestMovement?,
    /** Mediana da pose na etapa menos a do neutro da calibração; `null` sem uma das duas. */
    val poseChange: NeutralPose?,
    val centerShift: Map<SignalVariant, CenterShift>,
    /** `false` = a espera chegou ao limite sem ver o movimento pedido parar (medido como estava). */
    val settled: Boolean,
)

/**
 * "Olhar parado" para o início dos alvos do teste de movimento: em cada sinal bruto das variantes calibradas, a média da 1ª
 * metade da janela e a da 2ª diferem menos que uma fração da amplitude calibrada (ou que o ruído do neutro). **Nunca compara
 * com o neutro**: depois de mover, a leitura sem compensação fica fora dele, e a regra precisa ser a mesma em todas as etapas
 * e leituras. Olho fechado ou sinal ausente recomeça a janela.
 */
internal class StillGaze(private val sources: List<CalibratedDirectionEstimator>, calibration: DirectionCalibration) {
    private val limits = FloatArray(sources.size * 2)
    private val times = LongArray(CAPACITY)
    private val values = Array(sources.size * 2) { FloatArray(CAPACITY) }
    private var count = 0

    init {
        sources.forEachIndexed { i, e ->
            val cal = checkNotNull(calibration.forVariant(e.variant))
            limits[2 * i] = limit(cal.horizontal)
            limits[2 * i + 1] = limit(cal.vertical)
        }
    }

    private fun limit(a: AxisCalibration): Float {
        if (a.isOff) return Float.POSITIVE_INFINITY // desligado: o olhar que anda nele continua parado
        val span = (abs(a.positiveSpan) + abs(a.negativeSpan)) / 2f
        return maxOf(SPAN_FRACTION * span, if (a.neutralMad.isFinite()) NOISE_MADS * a.neutralMad else 0f)
    }

    fun reset() {
        count = 0
    }

    /** Depois do `update` das fontes no quadro de [tsNanos]. */
    fun update(tsNanos: Long): Boolean {
        if (sources.any { it.lastEyesClosed || it.lastRawHorizontal.isNaN() || it.lastRawVertical.isNaN() }) {
            count = 0
            return false
        }
        var drop = if (count == CAPACITY) 1 else 0
        while (drop < count && tsNanos - times[drop] > WINDOW_NANOS) drop++
        if (drop > 0) {
            times.copyInto(times, 0, drop, count)
            for (v in values) v.copyInto(v, 0, drop, count)
            count -= drop
        }
        times[count] = tsNanos
        sources.forEachIndexed { i, e ->
            values[2 * i][count] = e.lastRawHorizontal
            values[2 * i + 1][count] = e.lastRawVertical
        }
        count++
        if (tsNanos - times[0] < WINDOW_NANOS * 3 / 4) return false
        val half = count / 2
        return values.indices.all { k -> abs(mean(values[k], half, count) - mean(values[k], 0, half)) < limits[k] }
    }

    private fun mean(v: FloatArray, from: Int, to: Int): Float {
        var sum = 0f
        for (i in from until to) sum += v[i]
        return sum / (to - from)
    }

    private companion object {
        const val CAPACITY = 64
        const val WINDOW_NANOS = 300_000_000L
        const val SPAN_FRACTION = 0.35f
        const val NOISE_MADS = 3f
    }
}

/**
 * Leituras com compensação e deslocamento do centro de uma etapa, sobre os mesmos quadros das leituras sem compensação
 * ([blend] e [iris], já atualizadas em cada quadro). Só RAM.
 */
internal class MovementReadings(
    calibration: DirectionCalibration,
    private val blend: CalibratedDirectionEstimator,
    private val iris: CalibratedDirectionEstimator,
    config: CalibratedDirectionEstimator.Config,
    params: PoseCompensationParams,
) {
    private val on = config.copy(poseCompensation = true, poseParams = params)
    private val blendOn = CalibratedDirectionEstimator(calibration, SignalVariant.BLENDSHAPES, on)
    private val irisOn = CalibratedDirectionEstimator(calibration, SignalVariant.IRIS_ONLY, on)

    /** Uma por variante calibrada: a leitura sem compensação e o previsto por inteiro. */
    private val shifts = listOf(blend, iris).filter { it.isCalibrated }.map { ShiftSeries(it, calibration) }
    private val stillGaze = StillGaze(shifts.map { it.off }, calibration)

    var blendDirection: Direction = Direction.UNKNOWN
        private set
    var irisDirection: Direction = Direction.UNKNOWN
        private set

    /** Um quadro; devolve se o olhar está parado. */
    fun update(f: FaceFeatures): Boolean {
        blendDirection = blendOn.update(f).direction
        irisDirection = irisOn.update(f).direction
        val still = stillGaze.update(f.tsNanos)
        for (s in shifts) s.add(f, still)
        return still
    }

    /** O centro estável valeu e um alvo vai aparecer: os quadros parados até aqui entram nas medianas. */
    fun centerAccepted() = shifts.forEach { it.accept() }

    fun reset() {
        blendOn.reset()
        irisOn.reset()
        stillGaze.reset()
        shifts.forEach { it.reset() }
    }

    fun centerShift(): Map<SignalVariant, CenterShift> = shifts.associate { it.off.variant to it.summary() }

    private inner class ShiftSeries(val off: CalibratedDirectionEstimator, calibration: DirectionCalibration) {
        // Sem zona morta nem limite: é o que a conta prevê, para comparar com o medido e ajustar o ganho.
        private val predictor = CalibratedDirectionEstimator(
            calibration, off.variant, on.copy(poseParams = on.poseParams.copy(deadZone = 0f, maxShift = UNLIMITED)),
        )
        private val run = Array(4) { FloatSeries() }
        private val all = Array(4) { FloatSeries() }

        fun add(f: FaceFeatures, still: Boolean) {
            predictor.update(f)
            if (!still) return run.forEach { it.clear() }
            run[0].add(off.lastNormalizedHorizontal)
            run[1].add(predictor.lastPoseShiftHorizontal)
            run[2].add(off.lastNormalizedVertical)
            run[3].add(predictor.lastPoseShiftVertical)
        }

        fun accept() {
            for (i in run.indices) {
                all[i].addAll(run[i])
                run[i].clear()
            }
        }

        fun reset() {
            predictor.reset()
            run.forEach { it.clear() }
        }

        fun summary() = CenterShift(all[0].median(), all[1].median(), all[2].median(), all[3].median())
    }

    private companion object {
        const val UNLIMITED = 100f
    }
}

/** Há quanto tempo a pose está dentro de uma faixa estreita: rosto e celular parados um em relação ao outro. */
internal class StillPose {
    private var anchor: FaceFeatures? = null
    private var sinceNanos = 0L

    /** Rosto com pose medida no último quadro. */
    val seesFace: Boolean get() = anchor != null

    /** Tempo parado até [now]; 0 sem pose. */
    fun millis(now: Long): Long = if (anchor == null) 0L else (now - sinceNanos) / 1_000_000L

    fun reset() {
        anchor = null
    }

    /** `true` = mexeu: saiu da faixa em que estava. Voltar a ver o rosto não é mexer. */
    fun update(f: FaceFeatures, now: Long): Boolean {
        if (!PhonePose.hasPose(f)) {
            reset()
            return false
        }
        val a = anchor
        if (a != null && !moved(a, f)) return false
        anchor = f
        sinceNanos = now
        return a != null
    }

    private fun moved(a: FaceFeatures, f: FaceFeatures): Boolean =
        abs(f.headYaw - a.headYaw) > STILL_DEGREES || abs(f.headPitch - a.headPitch) > STILL_DEGREES ||
            abs(f.headZ - a.headZ) > STILL_CM || abs(f.faceX - a.faceX) > STILL_FACE || abs(f.faceY - a.faceY) > STILL_FACE

    private companion object {
        const val STILL_DEGREES = 2f
        const val STILL_CM = 1.5f
        const val STILL_FACE = 0.02f
    }
}

/**
 * Espera a pessoa fazer o movimento e parar: rosto à vista, pose dentro de uma faixa estreita por
 * [MovementPlan.settleMillis] e diferente da calibração no que o movimento muda (senão "parado" valeria antes de começar).
 */
internal class MovementWatcher(private val movement: TestMovement, private val neutral: NeutralPose?, private val settleMillis: Long) {
    private val still = StillPose()

    /** Rosto com pose medida no último quadro. */
    val seesFace: Boolean get() = still.seesFace

    /** Um quadro em [now] (relógio do roteiro); `true` = movimento feito e parado. */
    fun update(f: FaceFeatures, now: Long): Boolean {
        still.update(f, now)
        return still.seesFace && still.millis(now) >= settleMillis && reached(f)
    }

    /** Movimento claramente maior que o tremor da pose; sem a pose do neutro não há como saber, e a espera vai ao limite. */
    private fun reached(f: FaceFeatures): Boolean {
        val n = neutral?.takeIf { it.isUsable } ?: return false
        return when (movement) {
            TestMovement.CHIN_DOWN -> abs(f.headPitch - n.headPitch) >= 3f
            TestMovement.PHONE_ASIDE -> abs(f.faceX - n.faceX) >= 0.05f // ~3 cm a 45 cm
            TestMovement.PHONE_FARTHER -> f.headZ - n.headZ >= 4f
        }
    }
}
