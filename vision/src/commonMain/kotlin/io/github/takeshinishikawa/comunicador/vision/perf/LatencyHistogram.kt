package io.github.takeshinishikawa.comunicador.vision.perf

import kotlin.math.ceil

/**
 * Histograma de latências em ms com caixas fixas (TK-039/041/045): p50/p95 de janelas longas (benchmark de N s,
 * minuto da sessão longa, tela de latência) sem guardar as amostras e sem alocar por amostra.
 *
 * Caixas de [binMillis] ms até [maxMillis]; acima disso, uma caixa de estouro (o percentil que cai nela devolve o maior
 * valor visto). Percentil por posição mais próxima, devolvendo a **borda superior** da caixa (nunca acima do maior
 * valor visto): erro máximo de [binMillis] para cima. Valores negativos ou `NaN` são ignorados e contados em
 * [invalid]. Uma thread por vez.
 */
class LatencyHistogram(val binMillis: Float = 0.25f, val maxMillis: Float = 1_000f) {
    init {
        require(binMillis > 0f && maxMillis > binMillis) { "caixas inválidas" }
    }

    private val bins = IntArray(ceil(maxMillis / binMillis).toInt() + 1) // última = estouro

    /** Amostras válidas desde o último [reset]. */
    var count: Int = 0
        private set

    /** Amostras ignoradas (negativas ou `NaN`) desde o último [reset]. */
    var invalid: Int = 0
        private set

    private var sum = 0.0
    private var maxSeen = Float.NaN

    fun add(millis: Float) {
        if (millis.isNaN() || millis < 0f) {
            invalid++
            return
        }
        val i = (millis / binMillis).toInt().coerceAtMost(bins.size - 1)
        bins[i]++
        count++
        sum += millis
        if (maxSeen.isNaN() || millis > maxSeen) maxSeen = millis
    }

    fun addNanos(nanos: Long) {
        if (nanos < 0) invalid++ else add(nanos / 1_000_000f)
    }

    /** Percentil [p] (0..1) em ms, ou `NaN` sem amostras. */
    fun percentile(p: Float): Float {
        if (count == 0) return Float.NaN
        val rank = ceil(p.coerceIn(0f, 1f) * count).toInt().coerceIn(1, count)
        var seen = 0
        for (i in bins.indices) {
            seen += bins[i]
            if (seen >= rank) {
                if (i == bins.size - 1) return maxSeen
                return minOf((i + 1) * binMillis, maxSeen)
            }
        }
        return maxSeen
    }

    val meanMillis: Float get() = if (count == 0) Float.NaN else (sum / count).toFloat()
    val maxMillisSeen: Float get() = maxSeen

    /** Resumo atual (contagem, p50, p95, média, máximo). */
    fun stats(): StageStats = StageStats(count, percentile(0.5f), percentile(0.95f), meanMillis, maxSeen)

    fun reset() {
        bins.fill(0)
        count = 0
        invalid = 0
        sum = 0.0
        maxSeen = Float.NaN
    }
}

/** Resumo de uma etapa numa janela: amostras, p50/p95, média e máximo em ms (`NaN` sem amostras). */
data class StageStats(
    val count: Int,
    val p50Millis: Float,
    val p95Millis: Float,
    val meanMillis: Float,
    val maxMillis: Float,
) {
    companion object {
        val EMPTY: StageStats = StageStats(0, Float.NaN, Float.NaN, Float.NaN, Float.NaN)
    }
}
