package io.github.takeshinishikawa.comunicador.vision.perf

import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PerfMeterTest {
    private val config = PipelineConfig(640, 480, 30, InferenceDelegate.CPU, 2, true)

    @Test
    fun emptyMeterReportsZeroFpsAndNaNLatency() {
        val m = PerfMeter()
        assertEquals(0f, m.fps(0L))
        assertTrue(m.latencyPercentile(0.5f).isNaN())
    }

    @Test
    fun fpsFromResultSpacing() {
        val m = PerfMeter(capacity = 10)
        for (i in 0 until 25) m.onResult(i * 40_000_000L, 10_000_000L) // 25 fps
        assertTrue(abs(m.fps(24 * 40_000_000L) - 25f) < 0.01f)
    }

    @Test
    fun percentilesOverWindowOnly() {
        val m = PerfMeter(capacity = 100)
        // Janela velha com latências enormes, depois 100 amostras 1..100 ms.
        repeat(50) { m.onResult(it.toLong(), 999_000_000L) }
        for (i in 1..100) m.onResult(1_000L + i, i * 1_000_000L)
        val s = m.snapshot(config, nowNanos = 1_100L)
        assertEquals(50f, s.inferenceP50Millis)
        assertEquals(95f, s.inferenceP95Millis)
        assertEquals(config, s.config)
    }

    @Test
    fun fpsDropsToZeroWhenResultsStop() {
        val m = PerfMeter(capacity = 10, staleNanos = 1_000_000_000L)
        for (i in 0 until 10) m.onResult(i * 40_000_000L, 10_000_000L) // 25 fps até 360 ms
        val last = 9 * 40_000_000L
        assertTrue(abs(m.fps(last + 500_000_000L) - 25f) < 0.01f) // ainda dentro do prazo
        assertEquals(0f, m.fps(last + 1_500_000_000L)) // resultados pararam: não mostra fps antigo
        val s = m.snapshot(config, nowNanos = last + 1_500_000_000L)
        assertEquals(0f, s.measuredFps)
        assertEquals(10f, s.inferenceP50Millis) // latência da janela continua visível
    }
}
