package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.safety.AlertKind.NO_VOICE
import io.github.takeshinishikawa.comunicador.safety.AlertKind.SILENT_BELL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Da voz que falta (de mentira) à faixa, ao som no canal de alarme e ao exemplo falado quando ela chega. */
class VoiceStateWiringTest {
    private val sample = "Esta é a voz do comunicador."
    private val AppRig.alert get() = app.alerts.shown.value

    @Test
    fun theMissingVoiceIsShownAndCallsOnceByAlarmAndTheVoiceThatArrivesIntroducesItself() = appTest {
        voice.state.value = VoiceState.CHECKING
        open()
        pass(5_000)
        assertNull(alert, "conferir não é faltar")
        voice.state.value = VoiceState.TO_DOWNLOAD
        pass(5_000)
        assertEquals(NO_VOICE.text, alert?.text)
        assertTrue(alert!!.onTop && !alert!!.canRaiseVolume)
        pass(10 * 60_000)
        assertEquals(1, voice.alarmCalls.size)
        assertTrue(voice.said.isEmpty())
        voice.state.value = VoiceState.READY
        pass(5_000)
        assertNull(alert)
        assertEquals(listOf(sample), voice.texts)
        pass(60_000)
        assertEquals(1, voice.said.size)
    }

    /** O download acaba com a tela dele ainda aberta: o exemplo espera a volta, e sai uma vez só. */
    @Test
    fun aVoiceThatArrivesInTheBackgroundIsHeardOnReturn() = appTest {
        voice.state.value = VoiceState.NOT_ANSWERING
        open()
        pass(3_000)
        assertEquals("A voz do celular não respondeu. Toque aqui para resolver.", alert?.text)
        app.onVisible(false)
        voice.state.value = VoiceState.READY
        pass(5_000)
        assertTrue(voice.said.isEmpty())
        repeat(2) {
            app.onVisible(true)
            pass(5_000)
            app.onVisible(false)
            pass(100)
        }
        assertEquals(listOf(sample), voice.texts)
    }

    @Test
    fun theArrivingVoiceTakesNobodysTurnAndDoesNotInsist() = appTest {
        voice.state.value = VoiceState.TO_INSTALL
        open()
        pass(3_000)
        app.act(UiAction.RingBell)
        pass(100)
        voice.state.value = VoiceState.READY
        pass(100)
        app.act(UiAction.SilenceBell)
        pass(60_000)
        assertTrue(voice.said.isEmpty(), "${voice.texts}")
    }

    @Test
    fun aVoiceThatWasThereFromTheStartSaysNothing() = appTest {
        voice.state.value = VoiceState.CHECKING
        open()
        voice.state.value = VoiceState.READY
        pass(10_000)
        assertTrue(voice.said.isEmpty())
    }

    /** O som do aviso não sai por cima do alvo que a pessoa olha: espera a calibração acabar. */
    @Test
    fun theCallWaitsForTheCalibration() = appTest {
        open()
        camera.look = { state.calibration?.step ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        pass(1_000)
        voice.state.value = VoiceState.TO_DOWNLOAD
        pass(5_000)
        assertEquals(AppScreen.CALIBRATION, state.screen)
        assertEquals(NO_VOICE, alert?.kind)
        assertTrue(voice.alarmCalls.isEmpty())
        passUntil(60_000) { state.calibration == null }
        pass(10_000)
        assertEquals(1, voice.alarmCalls.size)
    }

    @Test
    fun theStripLeadsToPaceOnlyWhereATouchThrowsNothingAway() = appTest {
        voice.state.value = VoiceState.TO_INSTALL
        open()
        pass(3_000)
        for (screen in AppScreen.entries) {
            val stays = screen == AppScreen.CALIBRATION || screen == AppScreen.PHRASE_EDITOR
            assertEquals(!stays, alert!!.leadsToPace(screen), "$screen")
            assertEquals(if (stays) "Celular sem voz em português. O botão está nos Ajustes." else NO_VOICE.text, alert!!.textOn(screen))
        }
        device.reading = device.reading.copy(alarmMuted = true)
        pass(3_000)
        assertEquals(SILENT_BELL, alert?.kind)
        assertFalse(alert!!.leadsToPace(AppScreen.PHRASES))
    }
}
