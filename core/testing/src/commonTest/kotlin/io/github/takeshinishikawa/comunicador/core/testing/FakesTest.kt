package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.FeatureSource
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class FakesTest {
    private val frameNanos = 33_333_333L
    private fun series(n: Int) = List(n) { i -> FaceFeatures.noFace(tsNanos = 1_000_000_000L + i * frameNanos) }

    /** Consumidor de domínio de exemplo: depende só da porta, não sabe se há câmera. */
    private suspend fun countFrames(source: FeatureSource): Int = source.features.toList().size

    @Test
    fun consumerReceivesSeriesWithoutCamera() = runTest {
        val frames = series(10)
        val source = FakeFeatureSource(frames)
        assertEquals(frames, source.features.toList())
        assertEquals(10, countFrames(source))
        assertEquals(2, source.collections) // fluxo frio: cada coleta toca de novo
    }

    @Test
    fun pacedPlaybackFollowsTimestampsInVirtualTime() = runTest {
        val clock = FakeClock()
        val frames = series(31) // 30 intervalos de 33,33 ms = 1 s
        val received = FakeFeatureSource(frames, clock = clock, paced = true).features.toList()
        assertEquals(frames, received)
        assertEquals(999L, currentTime) // sem erro acumulado (30 × 33 = 990 seria o erro)
        assertEquals(frames.last().tsNanos, clock.nowNanos())
    }

    @Test
    fun secondCollectionWithClockContinuesFromCurrentTime() = runTest {
        val clock = FakeClock()
        val frames = series(5)
        val source = FakeFeatureSource(frames, clock = clock)
        assertEquals(frames, source.features.toList())
        val endFirst = clock.nowNanos()
        clock.advanceMillis(100)
        val second = source.features.toList() // antes lançava IllegalArgumentException (relógio não volta)
        val shift = endFirst + 100_000_000L - frames.first().tsNanos
        assertEquals(frames.map { it.copy(tsNanos = it.tsNanos + shift) }, second)
        assertEquals(second.last().tsNanos, clock.nowNanos())
        val third = source.features.toList() // sem avançar: começa no tempo atual, sem voltar
        assertEquals(second.last().tsNanos, third.first().tsNanos)
        assertEquals(3, source.collections)
    }

    @Test
    fun sourceFailureEndsFlowWithCode() = runTest {
        val e = assertFailsWith<FeatureSourceException> {
            FakeFeatureSource(series(2), failAtEnd = EventCode.CAMERA_ERROR).features.toList()
        }
        assertEquals(EventCode.CAMERA_ERROR, e.code)
    }

    @Test
    fun fakeClockIsMonotonic() {
        val clock = FakeClock(10)
        clock.advanceMillis(2)
        assertEquals(2_000_010L, clock.nowNanos())
        assertFailsWith<IllegalArgumentException> { clock.setNanos(0) }
        assertFailsWith<IllegalArgumentException> { clock.advanceNanos(-1) }
    }

    @Test
    fun speechLatencyIsProgrammable() = runTest {
        val engine = FakeSpeechEngine(firstAudioMillis = 120, totalMillis = 800)
        assertEquals(SpeechResult.Completed(120, 800), engine.speak("oi"))
        assertEquals(800L, currentTime)
        assertEquals(listOf("oi"), engine.spoken)
    }

    @Test
    fun speechFailureIsProgrammableAndDoesNotThrow() = runTest {
        val engine = FakeSpeechEngine()
        engine.failNext(EventCode.SPEECH_FAILED)
        assertEquals(SpeechResult.Failed(EventCode.SPEECH_FAILED), engine.speak("a"))
        assertIs<SpeechResult.Completed>(engine.speak("b"))
    }

    @Test
    fun stopAndNewSpeakInterruptCurrentUtterance() = runTest {
        val engine = FakeSpeechEngine(totalMillis = 1_000)
        val first = async { engine.speak("primeira") }
        runCurrent()
        val second = async { engine.speak("segunda") }
        runCurrent()
        assertEquals(SpeechResult.Stopped, first.await())
        launch { advanceTimeBy(100); engine.stop() }
        assertEquals(SpeechResult.Stopped, second.await())
    }
}
