package io.github.takeshinishikawa.comunicador.safety

import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.port.BellSessionStore
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.testing.FakeBellSessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val T0 = 1_766_689_000_000L

@OptIn(ExperimentalCoroutinesApi::class)
class BellControllerTest {
    private class RecordingSound(private val now: () -> Long) : BellSound {
        val calls = mutableListOf<Pair<Long, String>>()
        var fail = false
        val playing: Boolean get() = calls.isNotEmpty() && calls.last().second != "stop"

        override fun ring() = record("ring")
        override fun test() = record("test")
        override fun quiet() = record("quiet")
        override fun stop() = record("stop")

        fun times(name: String) = calls.filter { it.second == name }.map { it.first }

        private fun record(name: String) {
            calls += now() to name
            if (fail) error("som quebrado")
        }
    }

    private inner class Setup(
        private val test: TestScope,
        val store: BellSessionStore = FakeBellSessionStore(),
        var wall: Long = T0,
        var cap: Int = 10,
        scope: CoroutineScope = test.backgroundScope,
    ) {
        val sound = RecordingSound { test.testScheduler.currentTime }
        val saved get() = (store as FakeBellSessionStore).startedAtEpochMillis
        private val wallAtStart = test.testScheduler.currentTime
        val bell = BellController(
            sound, store, Clock { test.testScheduler.currentTime * 1_000_000L },
            { wall + test.testScheduler.currentTime - wallAtStart }, scope, { cap },
        )
        val phase get() = bell.state.value.phase
    }

    private fun TestScope.advance(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun startsIdleAndSilent() = runTest {
        with(Setup(this)) {
            advance(MINUTE)
            assertEquals(BellState(), bell.state.value)
            assertTrue(sound.calls.isEmpty())
        }
    }

    @Test
    fun repeatsEvery30SecondsUntilTheDefaultCap() = runTest {
        with(Setup(this)) {
            bell.ring()
            runCurrent()
            assertEquals(BellState(BellPhase.RINGING, T0), bell.state.value)
            assertEquals(T0, saved)
            advance(BellController.SOUND_MILLIS)
            assertEquals(BellState(BellPhase.SILENT_WAIT, T0), bell.state.value)
            advance(10 * MINUTE - BellController.SOUND_MILLIS - 1)
            assertTrue(bell.state.value.isActive)
            advance(1)
            assertEquals(BellState(), bell.state.value)
            assertNull(saved)
            assertEquals(List(20) { it * 30_000L }, sound.times("ring"))
            assertEquals(List(20) { it * 30_000L + 10_000L }, sound.times("quiet"))
            advance(60 * MINUTE)
            assertEquals(listOf(10 * MINUTE), sound.times("stop"))
            assertFalse(sound.playing)
        }
    }

    @Test
    fun capFollowsTheSettingWithinItsRange() = runTest {
        mapOf(1 to 1, 30 to 30, 0 to 1, 1_000 to 30).forEach { (setting, minutes) ->
            with(Setup(this, cap = setting)) {
                bell.ring()
                advance(minutes * MINUTE - 1)
                assertTrue(bell.state.value.isActive, "$setting")
                advance(1)
                assertEquals(BellPhase.IDLE, phase, "$setting")
            }
        }
    }

    @Test
    fun silencingStopsAtOnceWhileRingingAndWhileWaiting() = runTest {
        listOf(3_000L, 15_000L).forEach { after ->
            with(Setup(this)) {
                bell.ring()
                advance(after)
                bell.silence()
                runCurrent()
                assertEquals(BellState(BellPhase.SILENCED, T0), bell.state.value)
                assertFalse(sound.playing)
                assertNull(saved)
                val calls = sound.calls.size
                advance(20 * MINUTE)
                assertEquals(calls, sound.calls.size)
            }
        }
    }

    @Test
    fun ringingAgainBetweenRepetitionsSoundsAtOnceWithTheSameStartAndCap() = runTest {
        with(Setup(this, cap = 1)) {
            bell.ring()
            advance(12_000)
            assertEquals(BellPhase.SILENT_WAIT, phase)
            bell.ring()
            runCurrent()
            assertEquals(BellState(BellPhase.RINGING, T0), bell.state.value)
            advance(BellController.SOUND_MILLIS)
            assertEquals(BellPhase.SILENT_WAIT, phase)
            advance(33_000) // 55 s
            bell.ring()
            runCurrent()
            assertEquals(BellState(BellPhase.RINGING, T0), bell.state.value)
            assertEquals(listOf(0L, 12_000L, 42_000L, 55_000L), sound.times("ring"), "a repetição conta do último toque")
            advance(5_000)
            assertEquals(BellPhase.IDLE, phase, "o teto é o da chamada, não o do último toque")
            assertNull(saved)
        }
    }

    @Test
    fun ringingAgainWhileItSoundsChangesNothing() = runTest {
        with(Setup(this)) {
            bell.ring()
            advance(5_000)
            repeat(3) { bell.ring() }
            advance(BellController.SOUND_MILLIS - 5_000)
            assertEquals(BellState(BellPhase.SILENT_WAIT, T0), bell.state.value)
            advance(BellController.REPEAT_MILLIS - BellController.SOUND_MILLIS)
            assertEquals(listOf(0L, 30_000L), sound.times("ring"))
        }
    }

    @Test
    fun aNewCallAfterSilencingHasItsOwnStartAndFullCap() = runTest {
        with(Setup(this, cap = 1)) {
            bell.ring()
            advance(20_000)
            bell.silence()
            advance(20_000)
            bell.ring()
            advance(MINUTE - 1)
            assertEquals(T0 + 40_000, bell.state.value.startedAtEpochMillis)
            assertTrue(bell.state.value.isActive)
            advance(1)
            assertEquals(BellPhase.IDLE, phase)
        }
    }

    @Test
    fun ringThenSilenceInTheSameInstantEndsSilentAndNothingStaysSaved() = runTest {
        with(Setup(this)) {
            bell.ring()
            bell.silence()
            runCurrent()
            assertEquals(BellPhase.SILENCED, phase)
            assertFalse(sound.playing)
            assertNull(saved)
        }
    }

    @Test
    fun silencingWithoutACallDoesNotSwallowTheNextOne() = runTest {
        with(Setup(this)) {
            bell.silence()
            runCurrent()
            assertEquals(BellPhase.IDLE, phase)
            bell.ring()
            runCurrent()
            assertEquals(BellPhase.RINGING, phase)
        }
    }

    @Test
    fun resumesForTheTimeThatIsLeft() = runTest {
        with(Setup(this, FakeBellSessionStore(T0 - 4 * MINUTE))) {
            bell.resume()
            runCurrent()
            assertEquals(BellState(BellPhase.RINGING, T0 - 4 * MINUTE), bell.state.value)
            assertEquals(T0 - 4 * MINUTE, saved)
            advance(6 * MINUTE - 1)
            assertTrue(bell.state.value.isActive)
            advance(1)
            assertEquals(BellPhase.IDLE, phase)
            assertNull(saved)
        }
    }

    @Test
    fun aCallOlderThanTheCapIsForgottenInSilence() = runTest {
        listOf(10 * MINUTE, 11 * MINUTE, 400 * 24 * 60 * MINUTE).forEach { age ->
            with(Setup(this, FakeBellSessionStore(T0 - age))) {
                bell.resume()
                runCurrent()
                assertEquals(BellState(), bell.state.value)
                assertTrue(sound.times("ring").isEmpty())
                assertNull(saved)
            }
        }
    }

    @Test
    fun startInTheFutureRingsButOnlyForOneCapEvenAcrossCrashes() = runTest {
        val store = FakeBellSessionStore(T0 + 365L * 24 * 60 * MINUTE)
        val process = CoroutineScope(backgroundScope.coroutineContext + Job())
        with(Setup(this, store, scope = process)) {
            bell.resume()
            advance(4 * MINUTE)
            assertEquals(BellState(BellPhase.RINGING, T0), bell.state.value)
            process.cancel() // cai de novo
            runCurrent()
        }
        with(Setup(this, store, wall = T0 + 4 * MINUTE)) {
            bell.resume()
            advance(6 * MINUTE - 1)
            assertTrue(bell.state.value.isActive)
            advance(1)
            assertEquals(BellPhase.IDLE, phase)
        }
    }

    @Test
    fun wallClockJumpsDuringACallDoNotChangeItsLength() = runTest {
        listOf(-1L, 1L).forEach { direction ->
            with(Setup(this)) {
                bell.ring()
                advance(MINUTE)
                wall += direction * 24 * 60 * MINUTE
                advance(9 * MINUTE - 1)
                assertTrue(bell.state.value.isActive)
                advance(1)
                assertEquals(BellPhase.IDLE, phase)
            }
        }
    }

    @Test
    fun resumingWithNothingSavedOrTwiceDoesNothing() = runTest {
        with(Setup(this)) {
            bell.resume()
            runCurrent()
            assertEquals(BellState(), bell.state.value)
        }
        with(Setup(this, FakeBellSessionStore(T0 - MINUTE))) {
            bell.resume()
            bell.resume()
            advance(1_000)
            bell.silence()
            advance(1_000)
            bell.resume() // a tela foi recriada
            advance(MINUTE)
            assertEquals(BellPhase.SILENCED, phase)
            assertEquals(1, sound.times("ring").size)
        }
    }

    @Test
    fun aCallMadeBeforeResumeWins() = runTest {
        with(Setup(this, FakeBellSessionStore(T0 - 9 * MINUTE))) {
            bell.ring()
            bell.resume()
            advance(5 * MINUTE)
            assertTrue(bell.state.value.isActive)
            assertEquals(T0, bell.state.value.startedAtEpochMillis)
        }
    }

    @Test
    fun aSlowReadDoesNotBringBackACallThatWasAlreadySilenced() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = object : BellSessionStore {
            override suspend fun load(): Long = (T0 - MINUTE).also { gate.await() }
            override suspend fun save(startedAtEpochMillis: Long?) = Unit
        }
        with(Setup(this, slow)) {
            bell.resume()
            bell.ring()
            bell.silence()
            runCurrent()
            gate.complete(Unit)
            advance(MINUTE)
            assertEquals(BellPhase.SILENCED, phase)
            assertFalse(sound.playing)
        }
    }

    @Test
    fun brokenSoundAndDiskDoNotStopTheCall() = runTest {
        val broken = object : BellSessionStore {
            override suspend fun load(): Long? = error("disco")
            override suspend fun save(startedAtEpochMillis: Long?): Unit = error("disco")
        }
        with(Setup(this, broken)) {
            sound.fail = true
            bell.resume()
            runCurrent()
            bell.ring()
            advance(MINUTE)
            assertEquals(BellPhase.RINGING, phase)
            assertEquals(3, sound.times("ring").size) // tenta de novo a cada repetição
            bell.silence()
            runCurrent()
            assertEquals(BellPhase.SILENCED, phase)
            bell.ring()
            runCurrent()
            assertEquals(BellPhase.RINGING, phase)
        }
    }

    @Test
    fun aHungDiskDoesNotDelayTheBell() = runTest {
        val hung = object : BellSessionStore {
            override suspend fun load(): Long? = awaitCancellation()
            override suspend fun save(startedAtEpochMillis: Long?): Unit = awaitCancellation()
        }
        with(Setup(this, hung)) {
            bell.resume()
            bell.ring()
            runCurrent()
            assertTrue(sound.playing)
            bell.silence()
            runCurrent()
            assertEquals(BellPhase.SILENCED, phase)
        }
    }

    @Test
    fun soundStopsIfTheAppScopeEnds() = runTest {
        val process = CoroutineScope(backgroundScope.coroutineContext + Job())
        with(Setup(this, scope = process)) {
            bell.ring()
            advance(1_000)
            process.cancel()
            runCurrent()
            assertFalse(sound.playing)
        }
    }

    @Test
    fun aTestSoundsOnceEndsByItselfAndIsNotACall() = runTest {
        with(Setup(this, FakeBellSessionStore(T0 - 400 * MINUTE))) {
            bell.test()
            runCurrent()
            assertTrue(bell.testing.value && sound.playing)
            advance(1_000)
            repeat(5) { bell.test() } // impaciente: não empilha
            advance(BellController.TEST_MILLIS - 1_001)
            assertTrue(sound.playing)
            advance(1)
            assertFalse(bell.testing.value)
            assertFalse(sound.playing)
            advance(10 * MINUTE)
            assertEquals(listOf(0L to "test", BellController.TEST_MILLIS to "stop"), sound.calls)
            assertEquals(BellState(), bell.state.value)
            assertEquals(T0 - 400 * MINUTE, saved, "o teste não grava nem apaga chamada")
        }
    }

    @Test
    fun aRealCallInTheMiddleOfATestSoundsAtOnceAndIsAFullCall() = runTest {
        with(Setup(this, cap = 1)) {
            bell.test()
            advance(1_000)
            bell.ring()
            runCurrent()
            assertFalse(bell.testing.value)
            assertEquals(BellState(BellPhase.RINGING, T0 + 1_000), bell.state.value)
            assertEquals(listOf(0L to "test", 1_000L to "stop", 1_000L to "ring"), sound.calls)
            assertEquals(T0 + 1_000, saved)
            advance(BellController.SOUND_MILLIS)
            assertEquals(BellPhase.SILENT_WAIT, phase)
            advance(MINUTE)
            assertEquals(BellPhase.IDLE, phase)
            assertFalse(sound.playing)
        }
    }

    @Test
    fun aTestAskedDuringACallChangesNothing() = runTest {
        with(Setup(this)) {
            bell.ring()
            bell.test() // na fila, antes de a chamada começar
            advance(15_000)
            bell.test() // e entre repetições
            advance(1_000)
            assertEquals(BellState(BellPhase.SILENT_WAIT, T0), bell.state.value)
            bell.silence()
            advance(MINUTE)
            assertEquals(listOf("ring", "quiet", "stop"), sound.calls.map { it.second })
            assertFalse(bell.testing.value)
        }
    }

    @Test
    fun silencingEndsTheTestAndTheNextOneWorks() = runTest {
        with(Setup(this)) {
            bell.test()
            advance(500)
            bell.silence()
            runCurrent()
            assertFalse(sound.playing || bell.testing.value)
            assertEquals(BellState(), bell.state.value)
            bell.test()
            runCurrent()
            assertTrue(sound.playing)
        }
    }

    /** A chamada que uma queda interrompeu é lida do disco com o teste já no ar. */
    @Test
    fun aCallToResumeArrivingDuringATestIsNotLost() = runTest {
        with(Setup(this, FakeBellSessionStore(T0 - 4 * MINUTE))) {
            bell.test()
            advance(1_000)
            bell.resume()
            runCurrent()
            assertEquals(BellState(BellPhase.RINGING, T0 - 4 * MINUTE), bell.state.value)
        }
        with(Setup(this)) { // nada a retomar: o teste vai até o fim
            bell.test()
            advance(1_000)
            bell.resume()
            advance(1_000)
            assertTrue(bell.testing.value)
        }
    }

    @Test
    fun aBrokenSoundDoesNotHoldTheQueueInTheTest() = runTest {
        with(Setup(this)) {
            sound.fail = true
            bell.test()
            advance(BellController.TEST_MILLIS)
            assertFalse(bell.testing.value)
            bell.test()
            runCurrent()
            bell.ring()
            runCurrent()
            assertEquals(BellPhase.RINGING, phase)
        }
    }
}
