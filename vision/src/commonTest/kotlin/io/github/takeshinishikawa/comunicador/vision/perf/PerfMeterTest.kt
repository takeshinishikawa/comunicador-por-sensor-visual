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
        assertEquals(0f, m.fps())
        assertTrue(m.latencyPercentile(0.5f).isNaN())
    }

    @Test
    fun fpsFromResultSpacing() {
        val m = PerfMeter(capacity = 10)
        for (i in 0 until 25) m.onResult(i * 40_000_000L, 10_000_000L) // 25 fps
        assertTrue(abs(m.fps() - 25f) < 0.01f)
    }

    @Test
    fun percentilesOverWindowOnly() {
        val m = PerfMeter(capacity = 100)
        // Janela velha com latências enormes, depois 100 amostras 1..100 ms.
        repeat(50) { m.onResult(it.toLong(), 999_000_000L) }
        for (i in 1..100) m.onResult(1_000L + i, i * 1_000_000L)
        val s = m.snapshot(config)
        assertEquals(50f, s.inferenceP50Millis)
        assertEquals(95f, s.inferenceP95Millis)
        assertEquals(config, s.config)
    }
}
