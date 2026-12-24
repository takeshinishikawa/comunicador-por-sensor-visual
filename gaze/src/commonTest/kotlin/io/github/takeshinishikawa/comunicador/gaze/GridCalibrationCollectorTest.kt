package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GridCalibrationCollectorTest {
    /** Toca [millis] de quadros a 30 fps a partir de [startNanos]; devolve o carimbo seguinte. */
    private fun feed(c: GridCalibrationCollector, startNanos: Long, millis: Long, frame: (ts: Long, tMillis: Long) -> FaceFeatures): Long {
        var ts = startNanos
        val end = startNanos + millis * 1_000_000L
        while (ts < end) {
            c.onFrame(frame(ts, (ts - startNanos) / 1_000_000L))
            ts += FRAME_NANOS_30FPS
        }
        return ts
    }

    @Test
    fun layoutsStartAtCenterAndCoverTheScreen() {
        val five = GridLayouts.fivePoints()
        val nine = GridLayouts.ninePoints()
        assertEquals(5, five.size)
        assertEquals(9, nine.size)
        assertEquals(GridTarget(0.5f, 0.5f), five.first())
        assertEquals(GridTarget(0.5f, 0.5f), nine.first())
        assertEquals(9, nine.toSet().size)
        for (x in listOf(0.1f, 0.5f, 0.9f)) for (y in listOf(0.1f, 0.5f, 0.9f)) assertTrue(GridTarget(x, y) in nine)
        assertTrue(five.all { it in nine })
    }

    @Test
    fun discardsSettleTimeAndTakesMedianPerPoint() {
        val layout = GridLayouts.fivePoints()
        val c = GridCalibrationCollector(layout)
        var ts = 1_000_000_000L
        layout.forEachIndexed { i, _ ->
            ts = feed(c, ts, 1_540L) { t, ms ->
                // Primeiros 300 ms: olho ainda chegando (valor absurdo); depois, valor do ponto com ruído simétrico.
                if (ms < 300) face(t, irisX = 1f, irisY = 1f, hBlend = 1f) else {
                    val jitter = if ((t / FRAME_NANOS_30FPS) % 2L == 0L) 0.002f else -0.002f
                    face(t, irisX = 0.01f * i + jitter, irisY = -0.01f * i, up = 0.1f + 0.02f * i, hBlend = 0.05f * i)
                }
            }
        }
        assertEquals(GridCalibrationCollector.State.DONE, c.state)
        val r = assertNotNull(c.result)
        assertEquals(5, r.size)
        r.forEachIndexed { i, s ->
            assertEquals(layout[i], s.target)
            assertTrue(abs(s.median(GridSignals.H_IRIS) - 0.01f * i) <= 0.0021f, "ponto $i: ${s.median(GridSignals.H_IRIS)}")
            assertTrue(abs(s.median(GridSignals.V_IRIS) + 0.01f * i) < 1e-6f)
            assertTrue(abs(s.median(GridSignals.V_BLEND) - 0.02f * i) < 1e-6f)
            assertTrue(abs(s.median(GridSignals.H_BLEND) - 0.05f * i) < 1e-6f)
            assertTrue(s.samples in 34..37, "amostras ${s.samples}") // 1,2 s úteis a 30 fps
            assertTrue(s.hasVariant(SignalVariant.BLENDSHAPES))
        }
        assertTrue(abs(c.neutralOpenness - 0.3f) < 1e-6f)
    }

    @Test
    fun rejectsNoFaceClosedEyesAndLowConfidence() {
        val c = GridCalibrationCollector(listOf(GridTarget(0.5f, 0.5f), GridTarget(0.1f, 0.1f)))
        var ts = 1_000_000_000L
        repeat(2) { p ->
            ts = feed(c, ts, 1_540L) { t, ms ->
                val k = t / FRAME_NANOS_30FPS
                when {
                    ms >= 300 && k % 5L == 0L -> FaceFeatures.noFace(t)
                    ms >= 300 && k % 5L == 1L -> face(t, irisX = 0.9f, open = 0.02f, blink = 0.95f) // piscada
                    ms >= 300 && k % 5L == 2L -> face(t, irisX = -0.9f).copy(qualityFlags = QualityFlags.IRIS_UNRELIABLE)
                    else -> face(t, irisX = 0.02f * p)
                }
            }
        }
        val r = assertNotNull(c.result)
        assertEquals(0f, r[0].median(GridSignals.H_IRIS))
        assertTrue(abs(r[1].median(GridSignals.H_IRIS) - 0.02f) < 1e-6f)
        assertTrue(c.rejectedNoFace > 0 && c.rejectedEyesClosed > 0 && c.rejectedLowConfidence > 0)
        assertTrue(r.all { it.samples < 30 }) // 2 de cada 5 quadros úteis ficaram
    }

    @Test
    fun redoesPointWithoutSamplesThenFails() {
        val c = GridCalibrationCollector(listOf(GridTarget(0.5f, 0.5f), GridTarget(0.1f, 0.9f)))
        var ts = feed(c, 1_000_000_000L, 1_540L) { t, _ -> face(t) }
        assertEquals(1, c.pointIndex)
        ts = feed(c, ts, 1_540L) { t, _ -> FaceFeatures.noFace(t) }
        assertEquals(2, c.attempt)
        assertEquals(GridCalibrationCollector.State.RUNNING, c.state)
        feed(c, ts, 3 * 1_540L) { t, _ -> FaceFeatures.noFace(t) }
        assertEquals(GridCalibrationCollector.State.FAILED, c.state)
        assertNull(c.result)
    }

    @Test
    fun withoutBlendshapesOnlyIrisVariantIsAvailable() {
        val c = GridCalibrationCollector(listOf(GridTarget(0.5f, 0.5f)))
        feed(c, 1_000_000_000L, 1_540L) { t, _ -> face(t, irisX = 0.01f, blend = false) }
        val s = assertNotNull(c.result).single()
        assertTrue(s.hasVariant(SignalVariant.IRIS_ONLY))
        assertFalse(s.hasVariant(SignalVariant.BLENDSHAPES))
        assertTrue(s.median(GridSignals.V_BLEND).isNaN())
    }

    @Test
    fun usesGivenNeutralForSinglePointCollection() {
        // Deriva (1 ponto): neutro vem da calibração; olhar para baixo (pálpebra mais baixa) não vira olho fechado.
        val c = GridCalibrationCollector(listOf(GridTarget(0.5f, 0.9f)), neutralOpenness = 0.3f, neutralBlink = 0.05f)
        feed(c, 1_000_000_000L, 1_540L) { t, _ -> face(t, irisY = -0.05f, open = 0.16f, blink = 0.5f) }
        assertEquals(GridCalibrationCollector.State.DONE, c.state)
        assertEquals(0, c.rejectedEyesClosed)
        assertEquals(0.3f, c.neutralOpenness)
    }

    @Test
    fun learnsNeutralFromTheCenterWhereverItIsInTheList() {
        // Centro em 2º: o neutro não pode vir do 1º alvo (embaixo, pálpebra mais fechada).
        val c = GridCalibrationCollector(listOf(GridTarget(0.5f, 0.9f), GridTarget(0.5f, 0.5f)))
        val ts = feed(c, 1_000_000_000L, 1_540L) { t, _ -> face(t, irisY = -0.05f, open = 0.2f, blink = 0.3f) }
        assertTrue(c.neutralOpenness.isNaN())
        feed(c, ts, 1_540L) { t, _ -> face(t, open = 0.3f, blink = 0.05f) }
        assertEquals(GridCalibrationCollector.State.DONE, c.state)
        assertEquals(0.3f, c.neutralOpenness)
        assertEquals(0.05f, c.neutralBlink)
    }

    @Test
    fun skipsFailedPointsWhenAskedAndWaitsForFramesBetweenPoints() {
        val targets = listOf(GridTarget(0.1f, 0.1f), GridTarget(0.9f, 0.1f), GridTarget(0.1f, 0.9f))
        val c = GridCalibrationCollector(targets, GridCalibrationCollector.Config(maxAttemptsPerPoint = 2, skipFailedPoints = true))
        var ts = feed(c, 1_000_000_000L, 1_000L) { t, _ -> face(t, irisX = 0.1f) }
        assertTrue(c.lastFrameAccepted)
        ts = feed(c, ts, 540L) { t, _ -> face(t, irisX = 0.1f) }
        assertEquals(1, c.pointIndex)
        // 5 s sem entregar quadros (fala) entre um alvo e outro não gastam o tempo do alvo.
        ts = feed(c, ts + 5_000_000_000L, 2 * 1_570L) { t, _ -> FaceFeatures.noFace(t) }
        assertEquals(listOf(1), c.skipped)
        assertEquals(1, c.consecutiveSkips)
        assertFalse(c.lastFrameAccepted)
        feed(c, ts, 1_540L) { t, _ -> face(t, irisX = 0.2f) }
        assertEquals(GridCalibrationCollector.State.DONE, c.state)
        assertEquals(0, c.consecutiveSkips)
        val r = assertNotNull(c.result)
        assertEquals(listOf(targets[0], targets[2]), r.map { it.target })
        assertEquals(0.1f, r[0].median(GridSignals.H_IRIS))
    }
}
