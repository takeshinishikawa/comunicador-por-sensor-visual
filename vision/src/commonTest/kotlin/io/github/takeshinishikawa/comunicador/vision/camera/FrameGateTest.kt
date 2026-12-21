package io.github.takeshinishikawa.comunicador.vision.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameGateTest {
    @Test
    fun neverAdmitsSecondFrameWhileOneIsInFlight() {
        val gate = FrameGate(targetFps = 30)
        val first = gate.tryAcquire(1_000)
        assertTrue(first != FrameGate.NONE)
        assertEquals(1, gate.inFlight)
        // Câmera muito mais rápida que o Landmarker: tudo descartado até o resultado voltar.
        for (t in 1_001L..1_500L) assertEquals(FrameGate.NONE, gate.tryAcquire(t))
        assertEquals(1, gate.inFlight)
        assertEquals(500, gate.droppedBusy)
        gate.release(first)
        assertEquals(0, gate.inFlight)
        assertTrue(gate.tryAcquire(1_501) != FrameGate.NONE)
        assertEquals(2, gate.admitted)
    }

    @Test
    fun stressNeverExceedsOneInFlight() {
        val gate = FrameGate(targetFps = 60)
        var token = FrameGate.NONE
        var maxInFlight = 0
        for (t in 0L until 10_000L) {
            val got = gate.tryAcquire(t)
            if (got != FrameGate.NONE) token = got
            maxInFlight = maxOf(maxInFlight, gate.inFlight)
            if (t % 7 == 0L && token != FrameGate.NONE) gate.release(token)
        }
        assertEquals(1, maxInFlight)
        assertEquals(0, gate.staleReleases)
    }

    @Test
    fun rateLimiterDropsFramesFasterThanTarget() {
        val gate = FrameGate(targetFps = 10) // intervalo mínimo 75 ms
        val a = gate.tryAcquire(0)
        gate.release(a)
        assertEquals(FrameGate.NONE, gate.tryAcquire(50))
        assertEquals(1, gate.droppedRate)
        val b = gate.tryAcquire(80)
        assertEquals(80, b)
    }

    @Test
    fun cameraAtExactlyTargetFpsWithJitterIsNotHalved() {
        val gate = FrameGate(targetFps = 30)
        var admitted = 0
        var t = 0L
        repeat(300) { i ->
            t += if (i % 2 == 0) 30 else 36 // ~30 fps com jitter
            val tok = gate.tryAcquire(t)
            if (tok != FrameGate.NONE) {
                admitted++
                gate.release(tok)
            }
        }
        assertEquals(300, admitted)
    }

    @Test
    fun tokensAreStrictlyIncreasing() {
        val gate = FrameGate(targetFps = 60)
        var last = FrameGate.NONE
        for (t in 0L until 2_000L step 5L) {
            val tok = gate.tryAcquire(t)
            if (tok != FrameGate.NONE) {
                assertTrue(tok > last)
                last = tok
                gate.release(tok)
            }
        }
    }

    @Test
    fun staleFrameIsReleasedAfterTimeoutAndLateReleaseDoesNotFreeNewFrame() {
        val gate = FrameGate(targetFps = 30, staleAfterMillis = 500)
        val stuck = gate.tryAcquire(0)
        assertEquals(FrameGate.NONE, gate.tryAcquire(499))
        val next = gate.tryAcquire(500)
        assertTrue(next != FrameGate.NONE)
        assertEquals(1, gate.staleReleases)
        gate.release(stuck) // resultado atrasado do quadro velho
        assertEquals(1, gate.inFlight)
        gate.release(next)
        assertEquals(0, gate.inFlight)
    }

    @Test
    fun outOfOrderResultsAreDiscarded() {
        val gate = FrameGate(targetFps = 30)
        assertTrue(gate.acceptResult(10))
        assertTrue(gate.acceptResult(20))
        assertTrue(!gate.acceptResult(15))
        assertTrue(!gate.acceptResult(20))
        assertTrue(gate.acceptResult(21))
        assertEquals(2, gate.outOfOrder)
    }

    /** Câmera a [cameraFps] por 10 s, Landmarker instantâneo; devolve quantos quadros o porteiro admitiu. */
    private fun admittedIn10s(targetFps: Int, cameraFps: Int): Int {
        val gate = FrameGate(targetFps)
        var admitted = 0
        for (i in 0 until cameraFps * 10) {
            val t = i * 1000L / cameraFps
            val tok = gate.tryAcquire(t)
            if (tok != FrameGate.NONE) {
                admitted++
                gate.release(tok)
            }
        }
        return admitted
    }

    @Test
    fun fpsCeilingDropsFramesAboveTargetWhateverTheCameraRate() {
        // Modo leve: teto 15 fps (intervalo 66 ms → no máximo ~15,15 quadros/s).
        for (cameraFps in listOf(20, 24, 30, 60, 120)) {
            val admitted = admittedIn10s(targetFps = 15, cameraFps = cameraFps)
            assertTrue(admitted <= 152, "câmera $cameraFps fps: $admitted admitidos em 10 s passa do teto")
            assertTrue(admitted >= 120, "câmera $cameraFps fps: só $admitted admitidos em 10 s (cortou demais)")
        }
    }

    @Test
    fun fpsCeilingKeepsEveryFrameWhenCameraIsBelowTarget() {
        assertEquals(100, admittedIn10s(targetFps = 15, cameraFps = 10))
        assertEquals(150, admittedIn10s(targetFps = 15, cameraFps = 15))
    }

    @Test
    fun fpsCeilingAt20FpsCameraKeepsThreeOfFour() {
        // O limitador antigo (só intervalo mínimo de 3/4) deixava passar os 20 fps; o teto corta 1 de cada 4.
        val gate = FrameGate(targetFps = 15)
        val admitted = (0 until 8).count { i ->
            val tok = gate.tryAcquire(i * 50L)
            if (tok != FrameGate.NONE) gate.release(tok)
            tok != FrameGate.NONE
        }
        assertEquals(6, admitted)
        assertEquals(2, gate.droppedRate)
    }
}
