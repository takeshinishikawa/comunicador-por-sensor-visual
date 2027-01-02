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

        /** Os outros motores do celular, depois do padrão, e o que cada um responde; `null` = não diz. */
        val others = linkedMapOf<String, Boolean?>()

        /** O padrão não inicia: responde, mas sem dizer se tem a voz. */
        var fails = false

        /** Estes nunca respondem. */
        val hung = mutableSetOf<String?>()

        /** Estes dizem que têm a voz e nunca falam. */
        val liars = mutableSetOf<String?>()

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

        inner class Engine(val name: String?) : SystemVoice {
            private val born = generation
            private val ready = if (name == null) installed else others[name] == true
            init { called("criar") }
            override val kind = EngineKind.SYSTEM_TTS
            override var speechRate = 1f
            override var speechPitch = 1f
            val said = mutableListOf<String>()
            var stops = 0
            var closed = false
            private var end: (() -> Unit)? = null

            override suspend fun check(): VoiceAnswer? {
                called("pronto")
                if (name in hung) awaitCancellation()
                val serves = when {
                    closed || born != generation -> null
                    name == null -> ready.takeUnless { fails }
                    else -> others[name]
                }
                return VoiceAnswer(serves, "padrao", listOf("padrao") + others.keys)
            }

            override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
                called("falar")
                if (!ready || closed || born != generation) return SpeechResult.Failed(EventCode.SPEECH_FAILED)
                if (name in liars) return SpeechResult.Failed(EventCode.SPEECH_FAILED)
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
            create = { name -> Engine(name).also { engines += it; createdAt += test.currentTime } },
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

    private val Rig.state get() = chain.state.value
    private val Rig.names get() = engines.map { it.name }

    @Test
    fun whoeverHasAVoiceInTheDefaultEngineNeverMeetsAnother() = voiceTest {
        others[GOOGLE_VOICE] = true
        chain.refresh()
        assertEquals(VoiceState.CHECKING, state)
        pass(1)
        assertEquals(VoiceState.READY, state)
        assertTrue(spoken("a").first)
        chain.refresh() // voltou à frente
        pass(300_000)
        assertEquals(listOf<String?>(null), names)
    }

    /** O padrão (Samsung) sem português e o do Google com: a frase sai, sem ninguém mexer em ajuste. */
    @Test
    fun anotherInstalledEngineSpeaksWhenTheDefaultHasNoPortuguese() = voiceTest {
        installed = false
        others += mapOf("a.sem" to false, GOOGLE_VOICE to true, "z.com" to true)
        chain.refresh()
        pass(1)
        assertEquals(VoiceState.READY, state)
        assertEquals(listOf(null, null, GOOGLE_VOICE), names) // o do Google antes, e nenhum depois do que serve
        assertEquals(true to 1_000L, spoken("a"))
        pass(1)
        assertEquals(listOf("a"), engines.single { !it.closed }.said)
        others[GOOGLE_VOICE] = false // tiraram a voz dele; o terceiro ainda a tem
        generation++
        assertFalse(spoken("b").first)
        pass(1)
        assertTrue(spoken("c").first)
        assertEquals("z.com", engines.single { !it.closed }.name)
    }

    @Test
    fun whatIsMissingDependsOnWhoAnswered() {
        fun after(vararg engines: Pair<String, Boolean?>, state: VoiceState) = voiceTest {
            installed = false
            others += engines
            chain.refresh()
            pass(1)
            assertEquals(state, this.state)
            assertEquals(1, this.engines.count { !it.closed })
        }
        after(state = VoiceState.TO_INSTALL)
        after("b" to null, state = VoiceState.TO_INSTALL)
        after(GOOGLE_VOICE to false, "b" to null, state = VoiceState.TO_DOWNLOAD)
        after(GOOGLE_VOICE to null, "b" to false, state = VoiceState.CHECKING) // calado: a voz pode estar lá
        assertEquals(VoiceState.TO_INSTALL, missingVoice(emptyList(), emptySet()), "celular sem motor nenhum")
        assertEquals(null, missingVoice(listOf("a"), emptySet()))
    }

    /** O padrão sendo atualizado não inicia por um instante: quem tem voz nele não pode acordar com outra. */
    @Test
    fun aDefaultEngineThatFailsIsTriedAgainBeforeTheOthers() = voiceTest {
        others[GOOGLE_VOICE] = true
        chain.refresh()
        spoken("a")
        fails = true
        generation++
        spoken("b")
        pass(1_000)
        assertEquals(listOf<String?>(null, null), names)
        assertEquals(VoiceState.READY, state, "uma fala que falhou não é voz que falta")
        pass(1_100)
        assertEquals(listOf(null, null, null, GOOGLE_VOICE), names)
        assertTrue(spoken("c").first)
    }

    @Test
    fun aSlowEngineIsNotAMissingOneAndIsUsedWhenItAnswers() = voiceTest {
        hung += null
        chain.refresh()
        pass(VoiceChain.READY_LIMIT_MILLIS + 100)
        assertEquals(VoiceState.CHECKING, state)
        pass(VoiceChain.READY_LIMIT_MILLIS)
        assertEquals(VoiceState.NOT_ANSWERING, state)
        hung.clear()
        pass(VoiceChain.READY_LIMIT_MILLIS) // o que esperava o motor antigo ainda vence
        assertEquals(VoiceState.READY, state)
        assertTrue(spoken("a").first)
        pass(1)
        assertEquals(1, engines.count { !it.closed })
    }

    @Test
    fun anEngineThatNeverAnswersHoldsNeitherTheOthersNorTheStateForever() = voiceTest {
        installed = false
        others += mapOf("a" to false, GOOGLE_VOICE to false)
        hung += GOOGLE_VOICE
        chain.refresh()
        pass(12_000)
        assertEquals(VoiceState.NOT_ANSWERING, state)
        others["a"] = true
        pass(20_000)
        assertEquals(VoiceState.READY, state)
        pass(600_000)
        assertTrue(spoken("a").first)
        pass(1)
        assertEquals(1, engines.count { !it.closed })
    }

    /** Baixou a voz e voltou, ou o download só acabou depois de voltar: fica pronta sem reabrir o app nem falar antes. */
    @Test
    fun aVoiceInstalledMeanwhileIsFoundOnReturnOrSoonAfter() = voiceTest {
        installed = false
        others[GOOGLE_VOICE] = false
        chain.refresh()
        pass(3_600_000)
        assertEquals(VoiceState.TO_DOWNLOAD, state)
        chain.refresh()
        pass(5_000)
        assertEquals(VoiceState.TO_DOWNLOAD, state, "procurar de novo não faz o aviso piscar")
        others[GOOGLE_VOICE] = true
        pass(5_000)
        assertEquals(VoiceState.READY, state)
        assertTrue(spoken("a").first)

        others[GOOGLE_VOICE] = false // e quem a tira é visto na volta, antes de a pessoa falar
        generation++
        chain.refresh()
        pass(1)
        assertEquals(VoiceState.TO_DOWNLOAD, state)
    }

    @Test
    fun aSearchCutInTheMiddleLeavesNoEngineOpen() = voiceTest {
        installed = false
        others += mapOf(GOOGLE_VOICE to false)
        hung += GOOGLE_VOICE
        chain.refresh()
        pass(1_000)
        repeat(3) { chain.refresh(); pass(100) }
        assertEquals(2, engines.count { !it.closed }, "o de agora e o que está sendo procurado")
        hung.clear()
        others[GOOGLE_VOICE] = true
        chain.refresh()
        pass(1)
        assertTrue(spoken("a").first)
        pass(1)
        assertEquals(1, engines.count { !it.closed })
    }

    /** Lista a voz, diz-se pronto e nunca fala: "pronta" seria falso, e só uma fala que sai desmente o aviso. */
    @Test
    fun anEngineThatSaysItIsReadyButNeverSpeaksIsNotReadyForever() = voiceTest {
        liars += null
        chain.refresh()
        assertFalse(spoken("a").first)
        pass(5_000)
        assertEquals(VoiceState.READY, state, "uma falha só pode ser um tropeço")
        assertFalse(spoken("b").first)
        pass(5_000)
        assertEquals(VoiceState.NOT_ANSWERING, state)
        val tries = engines.size
        pass(3_600_000)
        assertEquals(tries, engines.size, "há um motor à espera da próxima fala: nada a procurar")
        assertFalse(spoken("c").first)
        pass(60_000)
        assertEquals(VoiceState.NOT_ANSWERING, state)
        liars.clear()
        assertTrue(spoken("d").first)
        assertEquals(VoiceState.READY, state)
        pass(1)
        assertEquals(1, engines.count { !it.closed })
    }

    /** O 1º som tarde demais conta igual; e quem voltou de consertar ganha outra chance, que uma fala confirma ou desmente. */
    @Test
    fun comingBackGivesTheSilentEngineOneMoreChance() = voiceTest {
        silent = true
        chain.refresh()
        repeat(2) { spoken("a"); pass(5_000) }
        assertEquals(VoiceState.NOT_ANSWERING, state)
        chain.refresh()
        pass(5_000)
        assertEquals(VoiceState.READY, state)
        spoken("b")
        pass(5_000)
        assertEquals(VoiceState.NOT_ANSWERING, state)
    }

    @Test
    fun anotherEngineTakesOverFromTheOneThatNeverSpeaks() = voiceTest {
        others += mapOf("a.sem" to false, GOOGLE_VOICE to true)
        liars += null
        chain.refresh()
        repeat(2) { assertFalse(spoken("a").first); pass(5_000) }
        assertEquals(VoiceState.READY, state)
        assertTrue(spoken("b").first)
        pass(1)
        assertEquals(GOOGLE_VOICE, engines.single { !it.closed }.name)
    }

    /** A orientação cortada pela frase, ou a frase parada por quem toca: o motor não tem culpa. */
    @Test
    fun aPhraseThatWasCutIsNotAFailureOfTheEngine() = voiceTest {
        chain.refresh()
        pass(1)
        repeat(3) {
            val cut = say("a")
            pass(500)
            if (it == 1) chain.say("b", 1f, 1f) else cut.cancel()
            pass(5_000)
        }
        assertEquals(VoiceState.READY, state)
        val end = say("c")
        pass(500)
        val after = say("d") // troca a anterior, sem cancelar quem a pediu
        pass(5_000)
        assertEquals(false to true, end.await() to after.await())
        assertEquals(0, beeps)
        assertEquals(1, engines.size, "nenhum motor novo por causa disso")
    }

    /** Duas consultas no mesmo instante são uma falha só: na volta, como na fala, o outro motor espera o intervalo. */
    @Test
    fun comingBackWhileTheDefaultEngineRestartsDoesNotChangeTheVoice() = voiceTest {
        others[GOOGLE_VOICE] = true
        chain.refresh()
        spoken("a")
        fails = true
        generation++
        chain.refresh()
        pass(1_000)
        assertEquals(listOf<String?>(null, null), names)
        assertEquals(VoiceState.READY, state)
        fails = false
        pass(1_100)
        assertTrue(spoken("b").first)
        assertEquals(setOf<String?>(null), names.toSet())
    }

    /** O motor achado ainda não falou, e o serviço dele morreu em segundo plano. */
    @Test
    fun theEngineThatWasFoundIsCheckedOnReturnBeforeItsFirstPhrase() = voiceTest {
        installed = false
        others[GOOGLE_VOICE] = true
        chain.refresh()
        pass(1)
        assertEquals(VoiceState.READY, state)
        val found = engines.single { it.name == GOOGLE_VOICE }
        chain.refresh()
        pass(1)
        assertEquals(listOf(found), engines.filter { it.name == GOOGLE_VOICE }, "o que serve fica")
        generation++
        others[GOOGLE_VOICE] = false // e tiraram a voz dele
        chain.refresh()
        pass(1)
        assertEquals(VoiceState.TO_DOWNLOAD, state)
        assertTrue(found.closed)
    }

    /** A frase pega o motor achado enquanto a volta ainda o confere, e falha: alguém tem de procurar outro. */
    @Test
    fun aPhraseThatFailsWhileTheFoundEngineIsCheckedStillGetsAnother() = voiceTest {
        installed = false
        others[GOOGLE_VOICE] = true
        chain.refresh()
        pass(1)
        generation++
        hung += GOOGLE_VOICE
        chain.refresh()
        pass(10)
        assertFalse(spoken("a").first)
        hung.clear()
        pass(VoiceChain.READY_LIMIT_MILLIS)
        assertTrue(spoken("b").first)
    }
}
