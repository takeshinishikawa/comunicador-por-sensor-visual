package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs
import kotlin.math.hypot

/**
 * A mesma calibração com o centro da íris em ([horizontal], [vertical]), sinal bruto, medido em [pose]: neutro e extremos andam
 * juntos. A pálpebra fica a da calibração. Os blendshapes saem, porque não foram medidos ali: serve para ler com
 * [SignalVariant.IRIS_ONLY]. **Só em RAM:** no disco fica a calibração inteira.
 */
internal fun DirectionCalibration.recentered(horizontal: Float, vertical: Float, pose: NeutralPose): DirectionCalibration = copy(
    blendshapes = null,
    irisOnly = VariantCalibration(irisOnly.horizontal.movedTo(horizontal), irisOnly.vertical.movedTo(vertical)),
    horizontalBlendshapes = null,
    neutralPose = pose,
)

private fun AxisCalibration.movedTo(center: Float): AxisCalibration {
    if (isOff) return AxisCalibration.off(center) // somar o deslocamento arredonda, e o eixo deixaria de estar desligado
    val shift = center - neutral
    return copy(neutral = center, positive = positive + shift, negative = negative + shift)
}

/**
 * Colhe o olhar no ponto do meio: [millis] seguidos de olho aberto ([ClosedEyes], na dúvida fechado em qualquer direção) e olhar
 * parado. Piscada, salto do olhar ou lacuna recomeça. Não sabe se a pessoa olhava o meio: quem confere é o passo seguinte de
 * [PositionGuard]. Amostras só em RAM.
 */
internal class CenterReading(private val calibration: DirectionCalibration, private val millis: Long, private val maxSides: Float) {
    private val reading = AppDirectionReading.estimator(calibration)
    private val still = StillGaze(listOf(reading), calibration)
    private val closed = ClosedEyes(calibration, checkNotNull(AppDirectionReading.config().closedEyes), EyeClosure())
    private val values = Array(7) { FloatArray(CAPACITY) } // íris h e v; yaw, pitch, z, faceX, faceY
    private var count = 0
    private var since = 0L
    private var last = 0L

    /** Um quadro; `true` = já dá para ler [result]. */
    fun update(f: FaceFeatures): Boolean {
        reading.update(f)
        val steady = still.update(f.tsNanos)
        val v = reading.lastNormalizedVertical
        val open = f.facePresent && !closed.update(f, looksDown = !(v > LOOKS_DOWN), mayBeDown = true)
        if (!steady || !open || !PhonePose.hasPose(f)) {
            count = 0
            return false
        }
        if (count > 0 && f.tsNanos - last > MAX_GAP_NANOS) count = 0
        if (count == 0) since = f.tsNanos
        last = f.tsNanos
        if (count < CAPACITY) {
            values[0][count] = reading.lastRawHorizontal
            values[1][count] = reading.lastRawVertical
            values[2][count] = f.headYaw
            values[3][count] = f.headPitch
            values[4][count] = f.headZ
            values[5][count] = f.faceX
            values[6][count] = f.faceY
            count++
        }
        if (f.tsNanos - since < millis * 1_000_000L || count < MIN_SAMPLES) return false
        if (!drifted()) return true
        count = 0
        return false
    }

    /** O centro refeito; `null` se ficou a mais de [maxSides] lados do calibrado. */
    fun result(): DirectionCalibration? {
        val h = median(0, 0, count)
        val v = median(1, 0, count)
        val iris = calibration.irisOnly
        if (hypot(sides(iris.horizontal, h), sides(iris.vertical, v)) > maxSides) return null
        val pose = NeutralPose(median(2, 0, count), median(3, 0, count), median(4, 0, count), median(5, 0, count), median(6, 0, count))
        return calibration.recentered(h, v, pose)
    }

    /** A quantos lados o meio colhido está do centro de [known]. */
    fun sidesFrom(known: DirectionCalibration): Float =
        hypot(sides(known.irisOnly.horizontal, median(0, 0, count)), sides(known.irisOnly.vertical, median(1, 0, count)))

    /** O olhar andou devagar durante a coleta: a 1ª e a 2ª metade não são o mesmo ponto. */
    private fun drifted(): Boolean {
        val half = count / 2
        return (0..1).any { i ->
            val axis = if (i == 0) calibration.irisOnly.horizontal else calibration.irisOnly.vertical
            abs(sides(axis, median(i, half, count)) - sides(axis, median(i, 0, half))) > MAX_DRIFT
        }
    }

    /** Distância do centro calibrado, com sinal, em lados; o lado que não se lê empresta o tamanho do outro. Eixo desligado não conta. */
    private fun sides(axis: AxisCalibration, raw: Float): Float {
        if (axis.isOff) return 0f
        val min = axis.minSpanFor(AppDirectionReading.config().minSpanIris)
        val up = axis.positiveSpan.takeIf { axis.positiveUsable(min) }
        val down = axis.negativeSpan.takeIf { axis.negativeUsable(min) }
        val span = when {
            up == null && down == null -> return Float.POSITIVE_INFINITY
            up == null -> -checkNotNull(down)
            down == null -> up
            (raw - axis.neutral) * up >= 0f -> up
            else -> -down
        }
        return (raw - axis.neutral) / span
    }

    private fun median(series: Int, from: Int, to: Int): Float {
        val sorted = values[series].copyOfRange(from, to)
        sorted.sort()
        val n = sorted.size
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2f
    }

    private companion object {
        const val CAPACITY = 128
        const val MIN_SAMPLES = 8
        const val MAX_GAP_NANOS = 200_000_000L
        const val MAX_DRIFT = 0.35f
        const val LOOKS_DOWN = -0.5f
    }
}

/**
 * O centro conhecido ainda é o centro? Conta há quanto tempo o olhar é lido no meio por [reading], sem outra direção. Piscada e rosto que
 * some por um instante não contam nem apagam; lacuna ou mais de [BLIND_MILLIS] sem ver o olho recomeça. Tempo dos quadros.
 */
internal class CenterCheck(private val reading: CalibratedDirectionEstimator) {
    private var last = 0L
    private var seen = 0L
    private var blind = 0L

    /** O último quadro mostrou o olho aberto, para onde quer que olhasse. */
    var seesEye = false
        private set

    /** @param counts `false` = este olhar foi pedido para outro lugar: acompanha, mas não prova nada. @return milissegundos no meio até aqui. */
    fun update(f: FaceFeatures, counts: Boolean = true): Long {
        val direction = reading.update(f).direction
        val dt = f.tsNanos - last
        last = f.tsNanos
        seesEye = direction != Direction.UNKNOWN
        blind = if (direction == Direction.UNKNOWN) blind + dt else 0L
        when {
            !counts || blind > BLIND_MILLIS * 1_000_000L || dt !in 0..MAX_GAP_NANOS -> seen = 0L
            direction == Direction.CENTER -> seen += dt
            direction != Direction.UNKNOWN -> seen = 0L
        }
        return seen / 1_000_000L
    }

    private companion object {
        const val MAX_GAP_NANOS = 200_000_000L
        const val BLIND_MILLIS = 500L
    }
}
