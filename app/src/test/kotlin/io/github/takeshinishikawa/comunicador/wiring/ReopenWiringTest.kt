package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.port.DraftRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeDraftRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.KeyValueStore
import io.github.takeshinishikawa.comunicador.data.StoredDraftRepository
import io.github.takeshinishikawa.comunicador.safety.FailureHistory
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** O app que morre e abre de novo: dois [AppController] de verdade, um depois do outro, sobre o mesmo disco. */
class ReopenWiringTest {
    /** O disco que fica de um processo para o outro. */
    private class Disk : KeyValueStore {
        val texts = mutableMapOf<String, String>()
        var writes = 0
        override suspend fun read(key: String): String? = texts[key]
        override suspend fun write(key: String, value: String?) {
            writes++
            if (value == null) texts.remove(key) else texts[key] = value
        }
        override suspend fun removeByPrefix(prefix: String) = Unit
    }

    private val kept = Disk()
    private val failures = FakeFailureFile()

    /** Um processo; o fim do bloco é a queda: nada é avisado. */
    private fun process(body: suspend AppRig.() -> Unit) = appTest(drafts = StoredDraftRepository(kept) { failures.now }, failures = failures, body = body)

    private fun AppRig.type(word: String) = word.forEach { app.act(UiAction.SelectItem("tecla:$it")) }

    private fun AppRig.draft(): String {
        app.act(UiAction.OpenKeyboard)
        return state.draft?.text.orEmpty()
    }

    @Test
    fun theTextComesBackWithTheHalfWrittenWordAndGoesOn() {
        process {
            open()
            app.act(UiAction.OpenKeyboard)
            type("agua")
            app.act(UiAction.SelectItem("@palavra:água"))
            type("fri")
            pass(20)
        }
        process {
            open()
            assertEquals(AppScreen.PHRASES, state.screen)
            assertEquals("Água fri", draft())
            type("a")
            pass(20)
        }
        failures.now += StoredDraftRepository.MAX_AGE_MILLIS - 1
        process {
            open()
            assertEquals("Água fria", draft())
        }
        failures.now += 1
        process {
            open()
            assertEquals("", draft())
            assertTrue(kept.texts.isEmpty())
        }
    }

    @Test
    fun whatWasSpokenLeavesTheDiskAndASpeechInterruptedByTheFailureDoesNot() {
        process {
            open()
            app.act(UiAction.OpenKeyboard)
            type("dor")
            app.act(UiAction.SelectItem("@falar"))
            pass(20)
            assertEquals("Dor", state.speaking)
        }
        process {
            open()
            assertEquals("Dor", draft())
            app.act(UiAction.SelectItem("@falar"))
            pass(4_000)
            assertTrue(kept.texts.isEmpty(), "falado não fica gravado")
        }
        process {
            open()
            assertEquals("", draft())
        }
    }

    private fun AppRig.warnings() = voice.texts.count { it == RestartNotice.REOPENED }

    private fun AppRig.assertNoTwoVoices() = voice.said.zipWithNext { a, b ->
        assertTrue((a.toMillis ?: Long.MAX_VALUE) <= b.fromMillis, "\"${a.text}\" por cima de \"${b.text}\"")
    }

    /** À vista, a queda é dita uma vez, com som; fora da tela, o Android encerrar o app não é falha. */
    @Test
    fun onlyAFailureInFrontIsAnnouncedWhenTheAppComesBack() {
        process {
            open()
            pass(60_000)
            assertEquals(0, warnings(), "primeira abertura")
        }
        process {
            open()
            pass(3_000)
            assertEquals(1, warnings())
            assertEquals(1, voice.attentions)
            pass(60_000)
            assertEquals(1, warnings())
            app.onVisible(false)
            pass(5_000)
        }
        process {
            open()
            pass(60_000)
            assertEquals(0, warnings())
            app.onVisible(false)
            app.onVisible(true) // de volta à frente, a marca também volta
        }
        process {
            open()
            pass(3_000)
            assertEquals(1, warnings())
        }
    }

    @Test
    fun theWarningNeverTalksOverAPhraseNorTheBell() {
        process { open() }
        process {
            app.act(UiAction.SelectItem("agua"))
            open()
            pass(6_000)
            assertEquals(listOf("Quero água", RestartNotice.REOPENED), voice.texts)
            assertNoTwoVoices()
        }
        failures.now += FailureHistory.WINDOW_MILLIS // falhas espaçadas: fora do modo seguro
        process {
            bell.ring() // retomada
            open()
            pass(60_000)
            assertEquals(0, warnings())
            bell.silence()
            pass(4_000)
            assertEquals(1, warnings())
            assertNoTwoVoices()
        }
        failures.now += FailureHistory.WINDOW_MILLIS
        process {
            open(permission = false)
            pass(100)
            assertTrue(voice.attentions == 1 || warnings() == 1)
            bell.ring() // tocou no meio do aviso: ele se cala e sai inteiro depois
            pass(20_000)
            assertTrue(voice.said.all { it.toMillis != null })
            val cut = warnings()
            bell.silence()
            pass(10_000)
            assertEquals(cut + 1, warnings())
        }
    }

    @Test
    fun aWarningAlwaysCutGivesUpAfterThreeTriesAndAVoiceThatNeverEndsIsReleased() {
        process { open() }
        process {
            open(permission = false)
            repeat(12) {
                passUntil(8_000) { voice.attentions > it }
                app.act(UiAction.SelectItem("agua")) // corta
                pass(20)
            }
            pass(10_000)
            // Cada frase também é uma fala, mas sem som de atenção: os sons são só os do aviso.
            assertEquals(3, voice.attentions)
        }
        process {
            voice.hangs = true
            open(permission = false)
            pass(90_000)
            assertEquals(3, warnings())
            voice.hangs = false
            app.act(UiAction.SelectItem("agua"))
            pass(4_000)
            assertEquals(null, state.speaking)
        }
    }

    private val off = GazeAvailability.Unavailable(GazeUnavailableReason.SAFE_MODE)
    private fun AppRig.calls() = voice.said.filter { it.text == RestartNotice.SAFE_MODE }

    /** Três quedas à vista em seguida: a próxima abertura é em modo seguro. */
    private fun fallThreeTimes() = repeat(3) { process { open() } }

    @Test
    fun afterThreeFailuresTheCameraStaysOffUntilTheStripIsTouched() {
        process { open(); calibrate() }
        repeat(2) { process { open(); assertTrue(camera.opened > 0) } }
        process {
            open()
            assertEquals(off, state.gaze)
            app.onVisible(false)
            app.onVisible(true)
            app.onCameraPermission(true) // o pedido de permissão, respondido agora
            app.onRotation(90)
            pass(10 * 60_000)
            assertEquals(0, camera.opened)
            assertEquals(off, state.gaze)
            app.act(UiAction.SelectItem("agua"))
            app.act(UiAction.RingBell)
            pass(4_000)
            assertEquals("Quero água", voice.texts.last())
            assertEquals(1, bell.rings)
            app.act(UiAction.StartCalibration)
            pass(100)
            assertTrue("faixa" in state.calibration?.message.orEmpty(), "${state.calibration}")
            app.act(UiAction.CancelCalibration)
            assertEquals(0, camera.opened)

            app.act(UiAction.LeaveSafeMode)
            pass(1_500)
            assertEquals(1, camera.opened)
            assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
            assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")
        }
        process {
            open()
            assertEquals(1, camera.opened, "o toque zerou a conta")
        }
    }

    @Test
    fun theSafeModeCallIsHeardEvenWithTheVoiceMutedUntilSomeoneTouches() {
        fallThreeTimes()
        process {
            device.reading = device.reading.copy(voiceMuted = true)
            open()
            pass(10 * 60_000)
            assertTrue(calls().size >= 7, "${calls().size}")
            assertEquals(calls().size + 1, voice.alarmCalls.size, "cada chamado e o aviso da voz sem som")
            assertEquals(0, voice.attentions)
            app.onTouched()
            val before = voice.alarmCalls.size
            pass(10 * 60_000)
            assertEquals(before, voice.alarmCalls.size)
        }
    }

    private fun off(reason: GazeUnavailableReason) = GazeAvailability.Unavailable(reason)

    @Test
    fun withoutPermissionLeavingSafeModeAsksForIt() {
        fallThreeTimes()
        process {
            open(permission = false)
            assertEquals(off, state.gaze)
            app.act(UiAction.LeaveSafeMode)
            assertEquals(off(GazeUnavailableReason.NO_PERMISSION), state.gaze)
        }
    }

    /** Em só toque a faixa também precisa dizer: a campainha pelo olhar parou. */
    @Test
    fun safeModeIsShownOverEveryOtherReason() {
        fallThreeTimes()
        appTest(failures = failures, settings = FakeSettingsRepository(AppSettings(accessMode = AccessMode.TOUCH_ONLY))) {
            open()
            assertEquals(off, state.gaze)
            app.act(UiAction.LeaveSafeMode)
            assertEquals(off(GazeUnavailableReason.TOUCH_ONLY), state.gaze)
        }
    }

    @Test
    fun theVoiceCallsSomeoneUntilTheScreenIsTouched() {
        fallThreeTimes()
        process {
            open()
            pass(8 * 60_000)
            val starts = calls().map { it.fromMillis }
            assertEquals(listOf(30L, 30L, 30L, 120L, 120L), starts.zipWithNext { a, b -> (b - a + 500) / 1_000 }.take(5))
            assertEquals(0, warnings(), "uma mensagem só")
            val before = calls().size
            app.onTouched() // em qualquer lugar da tela
            pass(10 * 60_000)
            assertEquals(before, calls().size)
            assertEquals(off, state.gaze, "calar não é sair")
        }
    }

    @Test
    fun theCallWaitsForTheBellAndATouchCutsIt() {
        fallThreeTimes()
        process {
            bell.ring()
            open()
            pass(60_000)
            assertEquals(0, calls().size)
            bell.silence()
            pass(1_500)
            assertEquals(1, calls().size)
            app.onTouched()
            pass(20)
            assertNotNull(calls().single().toMillis)
            assertFalse(voice.said.any { it.toMillis == null })
            assertNoTwoVoices()
        }
    }

    /** Não sai sozinho; fechar e abrir depois de 5 minutos, sim, mesmo com o processo ainda vivo. */
    @Test
    fun openingAgainLaterLeavesSafeMode() {
        fallThreeTimes()
        process {
            app.onReopened()
            open()
            app.onVisible(false)
            app.onReopened()
            open()
            assertEquals(off, state.gaze)
            failures.now += FailureHistory.WINDOW_MILLIS
            app.onVisible(false)
            open()
            assertEquals(off, state.gaze)
            app.onVisible(false)
            app.onReopened()
            open()
            assertEquals(1, camera.opened)
        }
    }

    /** Uma gravação por mudança do texto, e não por quadro, toque ou troca de tela. */
    @Test
    fun onlyAChangeOfTheTextIsWritten() = process {
        open()
        calibrate()
        app.act(UiAction.OpenKeyboard)
        pass(3_000)
        assertEquals(0, kept.writes)
        "dor".forEach {
            type("$it")
            pass(1_000)
        }
        app.act(UiAction.OpenPace)
        pass(3_000)
        assertEquals(3, kept.writes)
    }

    /** O que um disco lento traz não passa por cima do que a pessoa já escreveu, nem mesmo se ela apagou. */
    @Test
    fun whatIsWrittenBeforeTheDiskAnswersWins() {
        for (erased in listOf(false, true)) {
            val old = FakeDraftRepository("frio")
            val slow = object : DraftRepository by old {
                override suspend fun load(): String = old.load().also { delay(5_000) }
            }
            appTest(drafts = slow) {
                open()
                app.act(UiAction.OpenKeyboard)
                type("dor")
                if (erased) repeat(3) { app.act(UiAction.SelectItem("@apagar")) }
                pass(10_000)
                assertEquals(if (erased) "" else "Dor", state.draft?.text)
                assertEquals(if (erased) "" else "dor", old.stored)
            }
        }
    }

    @Test
    fun aBrokenOrStuckDiskTakesNothingAway() {
        val broken = object : DraftRepository {
            override suspend fun load(): String = throw IllegalStateException()
            override suspend fun save(draft: String) = throw IllegalStateException()
        }
        val stuck = object : DraftRepository {
            override suspend fun load(): String = awaitCancellation()
            override suspend fun save(draft: String): Unit = awaitCancellation()
        }
        for (drafts in listOf(broken, stuck)) appTest(drafts = drafts) {
            open()
            app.act(UiAction.OpenKeyboard)
            type("dor")
            app.act(UiAction.SelectItem("@falar"))
            pass(4_000)
            assertEquals(listOf("Dor"), voice.texts)
            assertEquals(true, state.draft?.spoken)
            assertTrue(uncaught.isEmpty(), "$uncaught")
        }
    }

    @Test
    fun aTextTheKeyboardDoesNotKnowIsErased() {
        val drafts = FakeDraftRepository("Outra Versão  do teclado")
        appTest(drafts = drafts) {
            open()
            assertEquals("", draft())
            assertEquals("", drafts.stored)
        }
    }
}
