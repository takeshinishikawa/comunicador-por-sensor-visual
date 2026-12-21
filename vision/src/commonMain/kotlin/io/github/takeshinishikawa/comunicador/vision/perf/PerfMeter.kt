package io.github.takeshinishikawa.comunicador.vision.perf

import io.github.takeshinishikawa.comunicador.core.model.PerfState
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig

/**
 * Medidor do pipeline ao vivo (TK-027): fps de resultados e p50/p95 da latência de inferência numa janela deslizante.
 * Anel de tamanho fixo, sem alocação por quadro. Uma thread por vez (a do pipeline).
 *
 * O fps é lido contra o relógio ([fps] recebe `agora`): sem resultado há mais de [staleNanos], o fps é 0 (o painel não
 * congela num fps antigo quando os resultados param).
 */
internal class PerfMeter(private val capacity: Int = 90, private val staleNanos: Long = 1_000_000_000L) {
    init {
        require(capacity >= 2) { "capacity deve ser >= 2" }
    }

    private val latencyMillis = FloatArray(capacity)
    private val resultNanos = LongArray(capacity)
    private val scratch = FloatArray(capacity)
    private var next = 0
    private var size = 0

    /** Registra um resultado entregue em [tsNanos] com [inferenceNanos] de inferência. */
    fun onResult(tsNanos: Long, inferenceNanos: Long) {
        latencyMillis[next] = inferenceNanos / 1_000_000f
        resultNanos[next] = tsNanos
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    /** Resultados por segundo na janela em [nowNanos]; 0 com menos de 2 amostras ou sem resultado há [staleNanos]. */
    fun fps(nowNanos: Long): Float {
        if (size < 2) return 0f
        val newest = resultNanos[(next - 1 + capacity) % capacity]
        if (nowNanos - newest > staleNanos) return 0f
        val oldest = resultNanos[(next - size + capacity) % capacity]
        val span = newest - oldest
        return if (span <= 0) 0f else (size - 1) * 1_000_000_000f / span
    }

    /** Percentil por posição mais próxima ([p] em 0..1) da latência em ms, ou `NaN` sem amostras. */
    fun latencyPercentile(p: Float): Float {
        if (size == 0) return Float.NaN
        latencyMillis.copyInto(scratch, 0, 0, size)
        scratch.sort(0, size)
        val rank = kotlin.math.ceil(p * size).toInt().coerceIn(1, size)
        return scratch[rank - 1]
    }

    fun snapshot(config: PipelineConfig, nowNanos: Long, ladderStep: Int = 0): PerfState = PerfState(
        config = config,
        ladderStep = ladderStep,
        measuredFps = fps(nowNanos),
        inferenceP50Millis = latencyPercentile(0.5f),
        inferenceP95Millis = latencyPercentile(0.95f),
    )
}
