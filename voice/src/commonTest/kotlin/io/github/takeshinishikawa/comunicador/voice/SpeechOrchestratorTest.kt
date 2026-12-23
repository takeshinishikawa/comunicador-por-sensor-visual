package io.github.takeshinishikawa.comunicador.voice

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.core.testing.FakeSpeechEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SpeechOrchestratorTest {

    /**
     * Motor roteirizado (tempo virtual): fica audível em [firstAudioMillis] (null = nunca), termina em [totalMillis]
     * com [result]. Embrulha o `FakeSpeechEngine` de `:core:testing` para a duração/parada e acrescenta o aviso de
     * 1ª amostra, que a porta `SpeechSynthesizer` não tem.
     */
    private class ScriptedEngine(
        override val kind: EngineKind,
        val firstAudioMillis: Long? = 50L,
        totalMillis: Long = 500L,
        val failWith: EventCode? = null,
    ) : SpeechEngine {
        val fake = FakeSpeechEngine(firstAudioMillis = firstAudioMillis ?: totalMillis, totalMillis = totalMillis)
        var stopCalls = 0
        var calls = 0

        override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
            calls++
            if (failWith != null) return SpeechResult.Failed(failWith)
            return kotlinx.coroutines.coroutineScope {
                val signal = async {
                    if (firstAudioMillis != null) {
                        delay(firstAudioMillis)
                        onFirstAudio()
                    }
                }
                val r = fake.speak(text)
                signal.cancel()
                r
            }
        }

        override fun stop() {
            stopCalls++
            fake.stop()
        }
    }

    private class RecordingLog : SafeLog {
        val events = mutableListOf<List<Long>>()
        val codes get() = events.map { EventCode.fromCode(it[0].toInt()) }
        override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) {
            events += listOf(code.code.toLong(), v1, v2, v3)
        }
    }

    private fun TestScope.clock() = Clock { testScheduler.currentTime * 1_000_000L }

    @Test
    fun embeddedEngineSpeaksFirst() = runTest {
        val embedded = ScriptedEngine(EngineKind.EMBEDDED, firstAudioMillis = 120, totalMillis = 800)
        val system = ScriptedEngine(EngineKind.SYSTEM_TTS)
        val log = RecordingLog()
        val chain = SpeechOrchestrator(listOf(embedded, system), clock(), log)

        val out = chain.speakDetailed("quero água")

        assertEquals(SpeechResult.Completed(firstAudioMillis = 120, totalMillis = 800), out.result)
        assertEquals(EngineKind.EMBEDDED, out.spokenBy)
        assertEquals(0, system.calls)
        assertEquals(listOf(EventCode.SPEECH_STARTED, EventCode.SPEECH_COMPLETED), log.codes)
        assertEquals(listOf(51L, 120L, 800L, EngineKind.EMBEDDED.code.toLong()), log.events.last())
    }

    @Test
    fun failedEngineFallsBackToNext() = runTest {
        val embedded = ScriptedEngine(EngineKind.EMBEDDED, failWith = EventCode.SPEECH_FAILED)
        val system = ScriptedEngine(EngineKind.SYSTEM_TTS, firstAudioMillis = 200, totalMillis = 900)
        val log = RecordingLog()
        val out = SpeechOrchestrator(listOf(embedded, system), clock(), log).speakDetailed("sim")

        assertEquals(EngineKind.SYSTEM_TTS, out.spokenBy)
        assertEquals(listOf(Attempt(EngineKind.EMBEDDED, AttemptOutcome.FAILED), Attempt(EngineKind.SYSTEM_TTS, AttemptOutcome.COMPLETED)), out.attempts)
        assertTrue(EventCode.SPEECH_ENGINE_FALLBACK in log.codes)
        assertEquals(SpeechOrchestrator.REASON_FAILED, log.events.first { it[0] == 53L }[2])
    }

    @Test
    fun watchdogStopsSilentEngineAfterDeadline() = runTest {
        // Nunca fica audível: o watchdog (1,5 s) para o motor e passa ao próximo; o tempo perdido entra na medida.
        val embedded = ScriptedEngine(EngineKind.EMBEDDED, firstAudioMillis = null, totalMillis = 10_000)
        val system = ScriptedEngine(EngineKind.SYSTEM_TTS, firstAudioMillis = 100, totalMillis = 600)
        val log = RecordingLog()
        val out = SpeechOrchestrator(listOf(embedded, system), clock(), log).speakDetailed("não")

        assertEquals(EngineKind.SYSTEM_TTS, out.spokenBy)
        assertEquals(AttemptOutcome.WATCHDOG, out.attempts.first().outcome)
        assertEquals(1, embedded.stopCalls)
        assertEquals(SpeechResult.Completed(firstAudioMillis = 1_600, totalMillis = 2_100), out.result)
        assertEquals(SpeechOrchestrator.REASON_WATCHDOG, log.events.first { it[0] == 53L }[2])
    }

    @Test
    fun slowButAudibleBeforeDeadlineIsKept() = runTest {
        val embedded = ScriptedEngine(EngineKind.EMBEDDED, firstAudioMillis = 1_499, totalMillis = 5_000)
        val out = SpeechOrchestrator(listOf(embedded, ScriptedEngine(EngineKind.SYSTEM_TTS)), clock()).speakDetailed("x")
        assertEquals(EngineKind.EMBEDDED, out.spokenBy)
        assertEquals(SpeechResult.Completed(1_499, 5_000), out.result)
    }

    @Test
    fun lastEngineHasNoWatchdog() = runTest {
        val beep = ScriptedEngine(EngineKind.TEXT_AND_BEEP, firstAudioMillis = 3_000, totalMillis = 3_500)
        val out = SpeechOrchestrator(listOf(beep), clock()).speakDetailed("x")
        assertEquals(EngineKind.TEXT_AND_BEEP, out.spokenBy)
    }

    @Test
    fun fullChainReachesTextAndBeep() = runTest {
        val chain = SpeechOrchestrator(
            listOf(
                ScriptedEngine(EngineKind.EMBEDDED, failWith = EventCode.SPEECH_FAILED),
                ScriptedEngine(EngineKind.SYSTEM_TTS, firstAudioMillis = null, totalMillis = 9_000),
                ScriptedEngine(EngineKind.TEXT_AND_BEEP, firstAudioMillis = 0, totalMillis = 400),
            ),
            clock(),
        )
        val out = chain.speakDetailed("chame alguém")
        assertEquals(EngineKind.TEXT_AND_BEEP, out.spokenBy)
        assertEquals(listOf(AttemptOutcome.FAILED, AttemptOutcome.WATCHDOG, AttemptOutcome.COMPLETED), out.attempts.map { it.outcome })
        assertEquals(SpeechResult.Completed(firstAudioMillis = 1_500, totalMillis = 1_900), out.result)
    }

    @Test
    fun allEnginesFailingReturnsFailed() = runTest {
        val log = RecordingLog()
        val out = SpeechOrchestrator(
            listOf(ScriptedEngine(EngineKind.EMBEDDED, failWith = EventCode.SPEECH_FAILED), ScriptedEngine(EngineKind.TEXT_AND_BEEP, failWith = EventCode.SPEECH_FAILED)),
            clock(),
            log,
        ).speakDetailed("x")
        assertEquals(SpeechResult.Failed(EventCode.SPEECH_FAILED), out.result)
        assertEquals(EventCode.SPEECH_FAILED, log.codes.last())
    }

    @Test
    fun stopReturnsStoppedWithoutFallback() = runTest {
        val embedded = ScriptedEngine(EngineKind.EMBEDDED, firstAudioMillis = 100, totalMillis = 5_000)
        val system = ScriptedEngine(EngineKind.SYSTEM_TTS)
        val chain = SpeechOrchestrator(listOf(embedded, system), clock())
        val pending = async { chain.speakDetailed("x") }
        advanceTimeBy(300)
        runCurrent()
        chain.stop()
        val out = pending.await()
        assertEquals(SpeechResult.Stopped, out.result)
        assertEquals(0, system.calls)
    }

    @Test
    fun newSpeakInterruptsCurrent() = runTest {
        val embedded = ScriptedEngine(EngineKind.EMBEDDED, firstAudioMillis = 100, totalMillis = 5_000)
        val chain = SpeechOrchestrator(listOf(embedded, ScriptedEngine(EngineKind.SYSTEM_TTS)), clock())
        val first = async { chain.speakDetailed("primeira") }
        advanceTimeBy(300)
        runCurrent()
        val second = async { chain.speakDetailed("segunda") }
        assertEquals(SpeechResult.Stopped, first.await().result)
        assertEquals(EngineKind.EMBEDDED, second.await().spokenBy)
        assertEquals(listOf("primeira", "segunda"), embedded.fake.spoken)
    }

    @Test
    fun speakPortReturnsOnlyResult() = runTest {
        val r = SpeechOrchestrator(listOf(ScriptedEngine(EngineKind.EMBEDDED, 10, 20)), clock()).speak("x")
        assertEquals(SpeechResult.Completed(10, 20), r)
    }

    /** Motor que viola o contrato e lança (ex.: sessão ONNX fechada, AudioTrack inválido). */
    private class ThrowingEngine(
        override val kind: EngineKind,
        val error: () -> Throwable = { IllegalStateException("sessão fechada") },
        val throwOnStop: Boolean = false,
    ) : SpeechEngine {
        var calls = 0
        override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
            calls++
            throw error()
        }

        override fun stop() {
            if (throwOnStop) throw IllegalStateException("stop quebrado")
        }
    }

    @Test
    fun throwingEngineCountsAsFailedAndFallsBack() = runTest {
        val log = RecordingLog()
        val system = ScriptedEngine(EngineKind.SYSTEM_TTS, firstAudioMillis = 100, totalMillis = 400)
        val out = SpeechOrchestrator(listOf(ThrowingEngine(EngineKind.EMBEDDED), system), clock(), log).speakDetailed("sim")

        assertEquals(EngineKind.SYSTEM_TTS, out.spokenBy)
        assertEquals(listOf(Attempt(EngineKind.EMBEDDED, AttemptOutcome.FAILED), Attempt(EngineKind.SYSTEM_TTS, AttemptOutcome.COMPLETED)), out.attempts)
        assertEquals(SpeechOrchestrator.REASON_FAILED, log.events.first { it[0] == 53L }[2])
    }

    @Test
    fun engineInternalCancellationIsAFailureNotACrash() = runTest {
        val inner = ThrowingEngine(EngineKind.EMBEDDED, error = { kotlinx.coroutines.CancellationException("tempo-limite interno") })
        val out = SpeechOrchestrator(listOf(inner, ScriptedEngine(EngineKind.TEXT_AND_BEEP)), clock()).speakDetailed("x")
        assertEquals(EngineKind.TEXT_AND_BEEP, out.spokenBy)
        assertEquals(AttemptOutcome.FAILED, out.attempts.first().outcome)
    }

    @Test
    fun throwingLastEngineReturnsFailedInsteadOfThrowing() = runTest {
        val out = SpeechOrchestrator(listOf(ThrowingEngine(EngineKind.TEXT_AND_BEEP)), clock()).speakDetailed("x")
        assertEquals(SpeechResult.Failed(EventCode.SPEECH_FAILED), out.result)
    }

    @Test
    fun stopThatThrowsDoesNotBreakTheChain() = runTest {
        val silent = object : SpeechEngine {
            override val kind = EngineKind.EMBEDDED
            override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
                delay(10_000)
                return SpeechResult.Completed(0, 0)
            }
            override fun stop() = throw IllegalStateException("stop quebrado")
        }
        val out = SpeechOrchestrator(listOf(silent, ScriptedEngine(EngineKind.SYSTEM_TTS)), clock()).speakDetailed("x")
        assertEquals(EngineKind.SYSTEM_TTS, out.spokenBy)
        assertEquals(AttemptOutcome.WATCHDOG, out.attempts.first().outcome)
    }

    @Test
    fun engineStuckAfterBecomingAudibleTimesOut() = runTest {
        // Audível em 50 ms e depois trava (ex.: AudioTrack parou de consumir): o tempo-limite pós-início o para.
        val stuck = ScriptedEngine(EngineKind.EMBEDDED, firstAudioMillis = 50, totalMillis = 600_000)
        val system = ScriptedEngine(EngineKind.SYSTEM_TTS, firstAudioMillis = 100, totalMillis = 400)
        val chain = SpeechOrchestrator(listOf(stuck, system), clock(), speechTimeoutMillis = { 2_000 })
        val out = chain.speakDetailed("x")
        assertEquals(EngineKind.SYSTEM_TTS, out.spokenBy)
        assertEquals(AttemptOutcome.FAILED, out.attempts.first().outcome)
        assertEquals(1, stuck.stopCalls)
        assertEquals(SpeechResult.Completed(firstAudioMillis = 2_150, totalMillis = 2_450), out.result)
    }

    @Test
    fun defaultSpeechTimeoutGrowsWithText() {
        assertEquals(10_000L + 200L * 5, SpeechOrchestrator.defaultSpeechTimeoutMillis("12345"))
    }
}
