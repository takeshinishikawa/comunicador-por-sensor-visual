package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.voice.EngineKind
import io.github.takeshinishikawa.comunicador.voice.SpeechEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A voz do sistema que morre, trava e volta, com a cadeia "nunca mudo" de verdade. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceChainTest {
    /** O serviço de voz do aparelho: cada motor criado fica preso ao [generation] em que nasceu. */
    private inner class Rig(private val test: TestScope) {
        var installed = true

        /** Serviço atualizado ou parado: os motores de antes nunca mais falam. */
        var generation = 0
        var silent = false
        val engines = mutableListOf<Engine>()
        val createdAt = mutableListOf<Long>()
        var beeps = 0
        private val events = mutableListOf<EventCode>()
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val workers = mutableListOf<Worker>()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)

        /** Chamadas ao motor fora da thread dele: qualquer uma prenderia quem chamou. */
        val outside = mutableListOf<String>()
        private var onWorker = false
        private fun called(what: String) { if (!onWorker) outside += what }

        /** Uma thread que pode ficar presa numa chamada. */
        inner class Worker : CoroutineDispatcher() {
            var stuck = false
            private val held = ArrayDeque<Pair<CoroutineContext, Runnable>>()
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val marked = Runnable {
                    onWorker = true
                    try { block.run() } finally { onWorker = false }
                }
                if (stuck) held += context to marked else dispatcher.dispatch(context, marked)
            }

            fun release() {
                stuck = false
                while (held.isNotEmpty()) held.removeFirst().let { (context, block) -> dispatcher.dispatch(context, block) }
            }
        }

        inner class Engine : SystemVoice {
            private val born = generation
            private val ready = installed
            init { called("criar") }
            override val kind = EngineKind.SYSTEM_TTS
            override var speechRate = 1f
            override var speechPitch = 1f
            val said = mutableListOf<String>()
            var stops = 0
            var closed = false
            private var end: (() -> Unit)? = null

            override suspend fun awaitReady(): Boolean {
                called("pronto")
                return ready
            }

            override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
                called("falar")
                if (!ready || closed || born != generation) return SpeechResult.Failed(EventCode.SPEECH_FAILED)
                if (silent) awaitCancellation()
                onFirstAudio()
                val timer = scope.launch { delay(1_000); end?.invoke() }
                suspendCancellableCoroutine { cont ->
                    end = { if (cont.isActive) cont.resume(Unit) }
                    cont.invokeOnCancellation { stop() }
                }
                timer.cancel()
                if (closed) return SpeechResult.Stopped
                said += text
                return SpeechResult.Completed(0, 0)
            }

            override fun stop() { called("parar"); stops++ }
            override fun close() { called("fechar"); closed = true; end?.invoke() }
        }

        private val lastResort = object : SpeechEngine {
            override val kind = EngineKind.TEXT_AND_BEEP
            override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
                beeps++
                onFirstAudio()
                return SpeechResult.Completed(0, 0)
            }

            override fun stop() = Unit
        }

        val chain = VoiceChain(
            create = { Engine().also { engines += it; createdAt += test.currentTime } },
            lastResort = lastResort,
            clock = Clock { test.currentTime * 1_000_000L },
            log = object : SafeLog {
                override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) { events += code }
            },
            scope = scope,
            lane = dispatcher,
            newWorker = { Worker().also { workers += it } },
        )

        fun pass(millis: Long) {
            test.advanceTimeBy(millis)
            test.runCurrent()
        }

        fun say(text: String): Deferred<Boolean> = scope.async { chain.say(text, 1.2f, 0.8f) }

        /** Fala até o fim e diz se a voz do sistema falou, e em quanto tempo. */
        suspend fun spoken(text: String): Pair<Boolean, Long> {
            val from = test.currentTime
            return chain.say(text, 1.2f, 0.8f) to test.currentTime - from
        }
    }

    private fun voiceTest(body: suspend Rig.() -> Unit) = runTest {
        val rig = Rig(this)
        try {
            rig.body()
            assertEquals(emptyList(), rig.outside)
        } finally {
            rig.scope.cancel()
        }
    }

    @Test
    fun aVoiceThatDiesIsReplacedAndSpeaksTheNextPhrase() = voiceTest {
        chain.refresh()
        assertEquals(true to 1_000L, spoken("a"))
        assertEquals(1.2f to 0.8f, engines.single().run { speechRate to speechPitch })
        generation++
        assertEquals(false to 0L, spoken("b")) // cai no texto e bipe sem esperar o motor novo
        assertEquals(1, beeps)
        pass(100)
        assertEquals(true to 1_000L, spoken("c"))
        pass(100)
        assertEquals(listOf(true, false), engines.map { it.closed })
        assertEquals(listOf("c"), engines.last().said)
        pass(300_000)
        assertEquals(2, engines.size) // com voz, ninguém refaz nada
    }

    @Test
    fun aServiceThatIsAwayIsTriedAgainMoreAndMoreRarelyAndUsedWhenItReturns() = voiceTest {
        chain.refresh()
        spoken("a")
        installed = false // sendo atualizado
        generation++
        val from = createdAt.size
        spoken("b")
        pass(5_000)
        assertFalse(spoken("c").first) // outra falha não apressa as tentativas
        pass(30_000)
        val start = createdAt[from]
        assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L, 30_000L), createdAt.drop(from).map { it - start })
        installed = true
        pass(32_000)
        assertTrue(spoken("d").first)
        assertEquals(1, engines.count { !it.closed })
    }

    @Test
    fun withoutAnyVoiceTheAttemptsEndAndANewFailureOrOpeningStartsThemAgain() = voiceTest {
        installed = false
        chain.refresh()
        spoken("a")
        pass(3_600_000)
        assertEquals(1 + VoiceChain.ATTEMPTS, engines.size)
        spoken("b")
        pass(1_000)
        assertEquals(2 + VoiceChain.ATTEMPTS, engines.size)
        installed = true // instalou uma e voltou ao app
        chain.refresh()
        pass(100)
        assertTrue(spoken("c").first)
    }

    @Test
    fun aMuteVoiceGivesWayToTheBeepInTimeAndIsReplaced() = voiceTest {
        chain.refresh()
        silent = true
        assertEquals(false to 1_500L, spoken("a"))
        silent = false
        pass(100)
        assertTrue(spoken("b").first)
        assertTrue(engines.first().closed)
    }

    @Test
    fun aStuckServiceHoldsNeitherThePhraseNorTheStopNorTheNextVoice() = voiceTest {
        chain.refresh()
        spoken("a")
        workers.single().stuck = true
        assertEquals(false to 1_500L, spoken("b"))
        val cut = say("c")
        pass(100)
        cut.cancel()
        pass(100)
        assertTrue(cut.isCompleted)
        assertTrue(spoken("d").first)
        workers.first().release() // o que ficou na fila do motor antigo não fala mais
        pass(5_000)
        assertEquals(listOf(listOf("a"), listOf("d")), engines.map { it.said })
        assertTrue(engines.first().closed)
    }

    @Test
    fun stoppingNeverRunsTheEngineInTheThreadOfWhoAsked() = voiceTest {
        chain.refresh()
        val phrase = say("a")
        pass(500)
        val before = engines.single().stops
        phrase.cancel()
        assertEquals(before, engines.single().stops) // ainda dentro da chamada de quem parou
        pass(1)
        assertTrue(engines.single().stops > before)
        pass(5_000)
        assertTrue(engines.single().said.isEmpty())
        assertTrue(spoken("b").first)
    }

    @Test
    fun aNewVoiceReadyInTheMiddleOfAPhraseDoesNotCutIt() = voiceTest {
        chain.refresh()
        silent = true
        installed = false
        spoken("a") // a primeira tentativa, na hora, não acha voz; a segunda vem em 2 s
        pass(100)
        silent = false
        installed = true
        pass(1_400)
        val phrase = say("b") // o motor antigo se recuperou
        pass(900)
        assertEquals(3, engines.size)
        assertFalse(phrase.isCompleted)
        assertTrue(phrase.await())
        assertEquals(listOf("b"), engines.first().said)
        assertEquals(1, beeps)
        assertTrue(spoken("c").first)
        assertEquals(1, engines.count { !it.closed })
    }

    @Test
    fun openingAgainAfterAFailureDoesNotWaitForTheSpacing() = voiceTest {
        chain.refresh()
        installed = false
        generation++
        spoken("a")
        pass(20_000)
        installed = true
        chain.refresh()
        pass(10)
        assertTrue(spoken("b").first)
    }
}
