package io.github.takeshinishikawa.comunicador.vision.perf

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LatencyHistogramTest {
    @Test
    fun emptyIsNaN() {
        val h = LatencyHistogram()
        assertTrue(h.percentile(0.5f).isNaN())
        assertTrue(h.meanMillis.isNaN())
        assertEquals(0, h.stats().count)
    }

    @Test
    fun percentilesWithinOneBin() {
        val h = LatencyHistogram(binMillis = 0.25f)
        for (ms in 1..100) h.add(ms.toFloat())
        assertTrue(abs(h.percentile(0.5f) - 50f) <= 0.25f, "p50=${h.percentile(0.5f)}")
        assertTrue(abs(h.percentile(0.95f) - 95f) <= 0.25f, "p95=${h.percentile(0.95f)}")
        assertEquals(100f, h.percentile(1f))
        assertTrue(abs(h.meanMillis - 50.5f) < 1e-3f)
        assertEquals(100f, h.maxMillisSeen)
    }

    @Test
    fun neverAboveMaxSeen() {
        val h = LatencyHistogram(binMillis = 1f)
        h.add(10.2f)
        assertEquals(10.2f, h.percentile(0.95f))
    }

    @Test
    fun overflowReturnsMaxSeen() {
        val h = LatencyHistogram(binMillis = 1f, maxMillis = 100f)
        repeat(9) { h.add(5f) }
        h.add(5_000f)
        assertEquals(5_000f, h.percentile(1f))
        assertEquals(6f, h.percentile(0.5f)) // borda superior da caixa de 1 ms
    }

    @Test
    fun invalidIgnoredAndReset() {
        val h = LatencyHistogram()
        h.add(Float.NaN)
        h.add(-1f)
        h.addNanos(-5)
        h.addNanos(2_000_000)
        assertEquals(1, h.count)
        assertEquals(3, h.invalid)
        assertEquals(2f, h.percentile(0.5f))
        h.reset()
        assertEquals(0, h.count)
        assertEquals(0, h.invalid)
        assertTrue(h.percentile(0.5f).isNaN())
    }
}
