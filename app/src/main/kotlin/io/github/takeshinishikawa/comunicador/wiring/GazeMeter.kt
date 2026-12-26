package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import kotlin.math.abs

/** Totais desde o último "Zerar". Medianas, parte no centro e fps são `null` sem quadros para medir. */
data class GazeMeasurement(
    val gazeMillis: Long = 0,
    val selections: Int = 0,
    val spoken: Int = 0,
    val bells: Int = 0,
    val medianVertical: Float? = null,
    val medianHorizontal: Float? = null,
    /** Parte dos quadros com |v| < [GazeMeter.CENTER_LIMIT], 0..1. */
    val centerShare: Float? = null,
    val fps: Float? = null,
    /** A mesma mediana e a mesma parte no centro depois de o app descontar o descanso torto: é o que decide as escolhas. */
    val medianVerticalUsed: Float? = null,
    val centerShareUsed: Float? = null,
    val openness: LidLevels? = null,
    val eyeBlink: LidLevels? = null,
    /** Parte do tempo em que o app leu o olho como fechado, 0..1. */
    val closedShare: Float? = null,
)

/**
 * Um sinal da pálpebra (média dos dois olhos): no centro e em BAIXO, da calibração, e o mais fechado que se viu, em média de
 * [GazeMeter.LID_WINDOW_NANOS] seguidos. `null` = desconhecido.
 */
data class LidLevels(val center: Float?, val down: Float?, val mostClosed: Float?)

/**
 * Medição de teste do repouso: quanto o olhar aciona sozinho no aparelho, e até onde a pálpebra desce. Só contadores, somas e
 * histogramas de tamanho fixo em RAM; nenhum quadro é guardado, e nada daqui é gravado, exportado ou registrado.
 */
class GazeMeter {
    private val vertical = IntArray(BINS)
    private val verticalUsed = IntArray(BINS)
    private val horizontal = IntArray(BINS)
    private var frames = 0
    private var measured = 0
    private var centered = 0
    private var centeredUsed = 0
    private var nanos = 0L
    private var lastNanos: Long? = null
    private var selections = 0
    private var spoken = 0
    private var bells = 0

    private var calibration: DirectionCalibration? = null
    private var closedNanos = 0L

    // A janela em curso (somas) e a pior já vista; a janela que se interrompe é descartada.
    private var windowNanos = 0L
    private var windowFrames = 0
    private var opennessSum = 0f
    private var blinkSum = 0f
    private var leastOpen = Float.NaN
    private var mostBlink = Float.NaN

    /** A calibração em uso, só para mostrar a pálpebra dela ao lado da medida. Outra pálpebra recomeça o "mais fechado". */
    fun onCalibration(new: DirectionCalibration?) {
        if (new?.neutralOpenness != calibration?.neutralOpenness || new?.downOpenness != calibration?.downOpenness) {
            leastOpen = Float.NaN
            mostBlink = Float.NaN
            clearWindow()
        }
        calibration = new
    }

    /** A pálpebra do quadro que [onFrame] acabou de contar; [closed] = o app o leu como olho fechado. */
    fun onLid(f: FaceFeatures, gapNanos: Long, closed: Boolean) {
        if (closed) closedNanos += gapNanos
        val open = mean(f.openLeft, f.openRight)
        val blink = if (f.hasBlendshapes) mean(f.eyeBlinkLeft, f.eyeBlinkRight) else Float.NaN
        if (!f.facePresent || gapNanos == 0L || (open.isNaN() && blink.isNaN())) return clearWindow()
        windowNanos += gapNanos
        windowFrames++
        opennessSum += open
        blinkSum += blink
        if (windowNanos < LID_WINDOW_NANOS) return
        val meanOpen = opennessSum / windowFrames
        val meanBlink = blinkSum / windowFrames
        if (leastOpen.isNaN() || meanOpen < leastOpen) leastOpen = meanOpen
        if (mostBlink.isNaN() || meanBlink > mostBlink) mostBlink = meanBlink
        clearWindow()
    }

    private fun clearWindow() {
        windowNanos = 0L
        windowFrames = 0
        opennessSum = 0f
        blinkSum = 0f
    }

    /**
     * Um quadro com o olhar valendo; mais de [MAX_GAP_NANOS] sem chamar não conta como tempo. [horizontal] e [vertical] são
     * frações do extremo calibrado, a partir do centro **calibrado** (a medida do A56 em 25/12); [verticalUsed], com o
     * descanso torto descontado (igual a [vertical] com a correção desligada). `NaN` = olho fechado ou sem sinal: conta no
     * tempo, não na posição.
     * @return o tempo contado por este quadro, para [onLid]; 0 = nenhum.
     */
    fun onFrame(tsNanos: Long, horizontal: Float, vertical: Float, verticalUsed: Float): Long {
        val gap = lastNanos?.let { tsNanos - it }?.takeIf { it in 1..MAX_GAP_NANOS } ?: 0L
        lastNanos = tsNanos
        if (gap > 0L) {
            nanos += gap
            frames++
        }
        if (horizontal.isNaN() || vertical.isNaN() || verticalUsed.isNaN()) return gap
        measured++
        if (abs(vertical) < CENTER_LIMIT) centered++
        if (abs(verticalUsed) < CENTER_LIMIT) centeredUsed++
        this.vertical[bin(vertical)]++
        this.verticalUsed[bin(verticalUsed)]++
        this.horizontal[bin(horizontal)]++
        return gap
    }

    fun onGazeCommand(selected: Boolean, spoke: Boolean, rang: Boolean) {
        if (selected) selections++
        if (spoke) spoken++
        if (rang) bells++
    }

    fun reset() {
        vertical.fill(0)
        verticalUsed.fill(0)
        horizontal.fill(0)
        frames = 0
        measured = 0
        centered = 0
        centeredUsed = 0
        nanos = 0
        lastNanos = null
        selections = 0
        spoken = 0
        bells = 0
        closedNanos = 0L
        leastOpen = Float.NaN
        mostBlink = Float.NaN
        clearWindow()
    }

    fun summary(): GazeMeasurement = GazeMeasurement(
        gazeMillis = nanos / 1_000_000L,
        selections = selections,
        spoken = spoken,
        bells = bells,
        medianVertical = median(vertical),
        medianHorizontal = median(horizontal),
        centerShare = if (measured == 0) null else centered.toFloat() / measured,
        fps = if (nanos == 0L) null else frames * 1e9f / nanos,
        medianVerticalUsed = median(verticalUsed),
        centerShareUsed = if (measured == 0) null else centeredUsed.toFloat() / measured,
        openness = lid(calibration?.neutralOpenness, calibration?.downOpenness, leastOpen),
        eyeBlink = lid(calibration?.neutralBlink, calibration?.downBlink, mostBlink),
        closedShare = if (nanos == 0L) null else closedNanos.toFloat() / nanos,
    )

    /** `null` sem nada medido: depois de zerar não sobra número nenhum na tela. */
    private fun lid(center: Float?, down: Float?, mostClosed: Float): LidLevels? =
        if (nanos == 0L) null else LidLevels(center?.takeIf(Float::isFinite), down?.takeIf(Float::isFinite), mostClosed.takeIf(Float::isFinite))

    /** Como na calibração: um olho só, vale ele. */
    private fun mean(left: Float, right: Float): Float = if (left.isNaN()) right else if (right.isNaN()) left else (left + right) / 2f

    private fun bin(value: Float) = (abs(value) / BIN).toInt().coerceAtMost(BINS - 1)

    /** Meio da caixa onde está a mediana (erro de até [BIN] / 2). */
    private fun median(bins: IntArray): Float? {
        if (measured == 0) return null
        var seen = 0
        val index = bins.indices.first { seen += bins[it]; seen * 2 >= measured }
        return (index + 0.5f) * BIN
    }

    companion object {
        /** O mesmo limite da medida do A56 em 25/12. */
        const val CENTER_LIMIT: Float = 0.35f
        private const val BIN = 0.02f
        private const val BINS = 101 // até 2,0; o resto cai na última

        /** Mais que uma piscada, para o "mais fechado" ser fechamento sustentado: 2 s de olhos fechados sempre enchem uma. */
        const val LID_WINDOW_NANOS: Long = 1_000_000_000L
        private const val MAX_GAP_NANOS = 500_000_000L
    }
}
