package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.safety.AlertKind
import io.github.takeshinishikawa.comunicador.safety.BellTestStep
import io.github.takeshinishikawa.comunicador.safety.BellTestStep.AT_MAXIMUM
import io.github.takeshinishikawa.comunicador.safety.BellTestStep.MUTED
import io.github.takeshinishikawa.comunicador.safety.BellTestStep.OFFERED
import io.github.takeshinishikawa.comunicador.safety.BellTestStep.SOUNDING
import io.github.takeshinishikawa.comunicador.safety.BellTestStep.TOO_LOW
import io.github.takeshinishikawa.comunicador.safety.BellTestStep.TOTAL_SILENCE
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Da abertura ao convite, do toque ao som e do som à resposta, com a regra, os avisos e a sessão de verdade. A campainha de verdade: `MainActivityTest`. */
class BellCheckWiringTest {
    private val touchOnly = FakeSettingsRepository(AppSettings(accessMode = AccessMode.TOUCH_ONLY))
    private val AppRig.step get() = app.bellCheck.shown.value?.step

    /** O que a tela mostra na faixa: os avisos do aparelho vêm antes. */
    private val AppRig.strip get() = step.takeIf { app.alerts.shown.value == null && state.hasRoomForBellCheck() }

    private fun AppRig.start() {
        app.onReopened()
        open()
    }

    private fun AppRig.finishSound() {
        pass(3_000)
        bell.testing.value = false
        pass(20)
    }

    @Test
    fun aTouchOnTheStripSoundsAndEachOtherTouchIsLouderUntilTheMaximum() = appTest(settings = touchOnly) {
        start()
        assertEquals(OFFERED, strip)
        app.bellCheck.press()
        repeat(3) { app.bellCheck.press() }
        pass(20)
        assertEquals(1 to SOUNDING, bell.tests to strip)
        assertFalse(state.bell.isActive)
        finishSound()
        assertEquals(TOO_LOW to 0, strip to device.bellRaises)
        app.bellCheck.press()
        finishSound()
        assertEquals(listOf<Any?>(TOO_LOW, 7, 2), listOf(strip, device.bellVolume, bell.tests))
        app.bellCheck.press()
        finishSound()
        assertEquals(listOf<Any?>(AT_MAXIMUM, 10, 3), listOf(strip, device.bellVolume, bell.tests))
        pass(21_000)
        assertNull(strip)
        assertEquals(0, bell.rings)
    }

    @Test
    fun aVolumeThatDoesNotMoveNeverClaimsTheMaximum() = appTest(settings = touchOnly) {
        device.obeys = false
        start()
        repeat(3) {
            app.bellCheck.press()
            finishSound()
            assertEquals(TOO_LOW, strip)
        }
    }

    /** Voltar à frente, girar e renascer de uma queda não convidam; o que já estava à vista segue de onde parou. */
    @Test
    fun onlyARealOpeningOffersIt() {
        appTest(settings = touchOnly) {
            open()
            app.onVisible(false)
            app.onVisible(true)
            app.onRotation(90)
            pass(5_000)
            assertNull(step)
            app.onReopened()
            pass(60_000)
            app.onVisible(false)
            pass(3_600_000)
            app.onVisible(true)
            pass(55_000)
            assertEquals(OFFERED, strip)
            pass(10_000)
            assertNull(step)
        }
        val died = FakeFailureFile()
        appTest(failures = died) { open() } // acaba à vista
        appTest(settings = touchOnly, failures = died) {
            start()
            assertNull(step)
        }
    }

    /** Na 1ª abertura o olhar ainda não funciona, e a faixa é dele. O convite espera, e o prazo com ele. */
    @Test
    fun itWaitsForTheGazeAndForEveryOtherNotice() = appTest {
        start()
        pass(300_000)
        assertEquals(OFFERED to null, step to strip)
        calibrate()
        passUntil(20_000) { state.gaze == GazeAvailability.Available }
        pass(1_000)
        assertEquals(OFFERED, strip)
        device.reading = device.reading.copy(batteryPercent = 15, plugged = false)
        pass(3_000)
        assertEquals(AlertKind.BATTERY_LOW, app.alerts.shown.value?.kind)
        pass(300_000)
        assertNull(strip)
        AlertKind.entries.forEach(app.alerts::dismiss)
        pass(400)
        assertEquals("Fora da tomada. Toque aqui para testar a campainha.", app.bellCheck.shown.value?.text)
        assertEquals(OFFERED, strip)
    }

    @Test
    fun itShowsOnlyWhereThePersonUsesTheApp() = appTest(settings = touchOnly) {
        start()
        val seen = mapOf(
            UiAction.OpenQuickPanel to true, UiAction.Pause to false, UiAction.Resume to true, UiAction.Back to true,
            UiAction.OpenPace to false, UiAction.OpenPhraseEditor to false,
        ).mapValues { (action, _) ->
            app.act(action)
            strip != null
        }
        assertEquals(AppScreen.PHRASE_EDITOR, state.screen)
        assertEquals(listOf(true, false, true, true, false, false), seen.values.toList(), "$seen")
    }

    @Test
    fun closingOrARealCallEndsIt() = appTest(settings = touchOnly) {
        start()
        app.bellCheck.close()
        pass(5_000)
        assertNull(step)
        app.onReopened()
        app.act(UiAction.RingBell)
        pass(20)
        assertNull(step)
        app.bellCheck.press() // com a campainha no ar, no botão dos Ajustes
        pass(20)
        assertEquals(null to 0, step to bell.tests)
        app.act(UiAction.SilenceBell)
        pass(20)
        app.bellCheck.press()
        pass(500)
        app.act(UiAction.RingBell)
        pass(20)
        assertEquals(null to 2, step to bell.rings)
        pass(60_000)
        assertNull(step)
    }

    /** Sem som, o botão dos Ajustes sobe o volume antes; se não adianta, diz isso em vez de tocar para ninguém. */
    @Test
    fun aSilentBellIsNeverPretended() {
        fun press(answer: BellTestStep, tests: Int, set: FakeDevice.() -> Unit) = appTest {
            device.set()
            open()
            app.bellCheck.press()
            pass(20)
            assertEquals(tests, bell.tests)
            bell.testing.value = false
            pass(20)
            assertEquals(answer, step)
        }
        press(TOO_LOW, tests = 1) { reading = reading.copy(alarmMuted = true) }
        press(MUTED, tests = 0) { reading = reading.copy(alarmMuted = true); obeys = false }
        press(TOTAL_SILENCE, tests = 0) { reading = reading.copy(totalSilence = true) }
        press(TOO_LOW, tests = 1) { failure = { SecurityException() } }
    }

    /** O que o app diz espera o teste acabar; a frase da pessoa não. */
    @Test
    fun noticesAndSamplesWaitForTheSoundButThePhraseDoesNot() = appTest(settings = touchOnly) {
        open()
        app.bellCheck.press()
        pass(20)
        app.act(UiAction.UpdateSettings(state.settings.copy(speechRate = 1.1f)))
        device.reading = device.reading.copy(overheated = true)
        pass(2_500)
        assertTrue(voice.said.isEmpty(), "${voice.texts}")
        app.act(UiAction.SelectItem("agua"))
        pass(100)
        assertEquals(listOf("Quero água"), voice.texts)
        app.act(UiAction.StopSpeech)
        bell.testing.value = false
        pass(5_000)
        assertEquals(AlertKind.OVERHEATED.text, voice.texts.last())
        app.bellCheck.press() // e o que já estava falando se cala
        pass(20)
        assertFalse(app.alerts.isSpeaking)
    }

    /** O serviço de áudio preso só tira a resposta sobre o volume. */
    @Test
    fun aDeviceThatHangsDoesNotHoldTheSound() {
        val stuck = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
        }
        appTest(settings = touchOnly, background = stuck) {
            start()
            app.bellCheck.press()
            pass(1_100)
            assertEquals(1, bell.tests)
            finishSound()
            assertEquals(TOO_LOW, strip)
        }
    }
}
