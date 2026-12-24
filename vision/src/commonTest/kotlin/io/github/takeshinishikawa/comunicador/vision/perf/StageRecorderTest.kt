package io.github.takeshinishikawa.comunicador.vision.perf

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StageRecorderTest {
    private val ms = 1_000_000L

    @Test
    fun windowCountsStagesFpsAndFaces() {
        val r = StageRecorder()
        r.reset(0L)
        for (i in 0 until 30) {
            r.onResult(
                cameraNanos = 20 * ms,
                conversionNanos = 2 * ms,
                inferenceNanos = (10 + i) * ms,
                extractionNanos = 1 * ms,
                facePresent = i % 3 != 0,
                sensorTimeBase = SensorTimeBase.REALTIME,
            )
        }
        val w = r.snapshot(nowNanos = 1_000 * ms, reset = false)
        assertEquals(30, w.results)
        assertEquals(20, w.faceResults)
        assertTrue(abs(w.fps - 30f) < 1e-3f)
        assertTrue(abs(w.faceFraction - 2f / 3f) < 1e-3f)
        assertEquals(20f, w.camera.p50Millis)
        assertEquals(2f, w.conversion.p95Millis)
        assertTrue(abs(w.inference.p95Millis - 38f) <= 0.25f, "p95=${w.inference.p95Millis}")
        assertEquals(SensorTimeBase.REALTIME, w.sensorTimeBase)
    }

    @Test
    fun resetStartsNewWindowAndCameraWithoutBaseHasNoSamples() {
        val r = StageRecorder()
        r.reset(0L)
        r.onResult(5 * ms, ms, ms, ms, true, SensorTimeBase.REALTIME)
        r.snapshot(500 * ms, reset = true)
        r.onResult(-1L, ms, ms, ms, false, SensorTimeBase.UNKNOWN)
        val w = r.snapshot(1_500 * ms, reset = false)
        assertEquals(1, w.results)
        assertEquals(1_000 * ms, w.windowNanos)
        assertEquals(0, w.camera.count)
        assertEquals(1, w.inference.count)
    }

    @Test
    fun sensorTimeBaseChoosesPlausibleBase() {
        val realtime = 10_000 * ms
        val uptime = 4_000 * ms
        assertEquals(SensorTimeBase.REALTIME, sensorTimeBaseOf(realtime - 30 * ms, realtime, uptime))
        assertEquals(SensorTimeBase.UPTIME, sensorTimeBaseOf(uptime - 30 * ms, realtime, uptime))
        assertEquals(SensorTimeBase.UNKNOWN, sensorTimeBaseOf(123L, realtime, uptime))
        // Câmera que declara elapsedRealtime: um carimbo que só faria sentido em uptime é inválido, não outra base.
        assertEquals(SensorTimeBase.REALTIME, sensorTimeBaseOf(realtime - 30 * ms, realtime, uptime, declaredRealtime = true))
        assertEquals(SensorTimeBase.UNKNOWN, sensorTimeBaseOf(uptime - 30 * ms, realtime, uptime, declaredRealtime = true))
        assertEquals(30 * ms, sensorLagNanos(uptime - 30 * ms, realtime, uptime, SensorTimeBase.UPTIME))
        assertEquals(-1L, sensorLagNanos(0L, realtime, uptime, SensorTimeBase.UNKNOWN))
    }
}
