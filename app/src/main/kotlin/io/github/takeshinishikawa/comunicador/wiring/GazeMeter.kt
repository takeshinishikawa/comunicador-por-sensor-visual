package io.github.takeshinishikawa.comunicador.wiring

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
)

/**
 * Medição de teste do repouso: quanto o olhar aciona sozinho no aparelho. Só contadores e um histograma de tamanho fixo em
 * RAM; nenhum quadro é guardado, e nada daqui é gravado, exportado ou registrado.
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

    /**
     * Um quadro com o olhar valendo; mais de [MAX_GAP_NANOS] sem chamar não conta como tempo. [horizontal] e [vertical] são
     * frações do extremo calibrado, a partir do centro **calibrado** (a medida do A56 em 25/12); [verticalUsed], com o
     * descanso torto descontado (igual a [vertical] com a correção desligada). `NaN` = olho fechado ou sem sinal: conta no
     * tempo, não na posição.
     */
    fun onFrame(tsNanos: Long, horizontal: Float, vertical: Float, verticalUsed: Float) {
        val gap = lastNanos?.let { tsNanos - it } ?: 0L
        lastNanos = tsNanos
        if (gap in 1..MAX_GAP_NANOS) {
            nanos += gap
            frames++
        }
        if (horizontal.isNaN() || vertical.isNaN() || verticalUsed.isNaN()) return
        measured++
        if (abs(vertical) < CENTER_LIMIT) centered++
        if (abs(verticalUsed) < CENTER_LIMIT) centeredUsed++
        this.vertical[bin(vertical)]++
        this.verticalUsed[bin(verticalUsed)]++
        this.horizontal[bin(horizontal)]++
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
    )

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
        private const val MAX_GAP_NANOS = 500_000_000L
    }
}
