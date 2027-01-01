package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.safety.AlertKind
import io.github.takeshinishikawa.comunicador.safety.AlertKind.BATTERY_CRITICAL
import io.github.takeshinishikawa.comunicador.safety.AlertKind.BATTERY_LOW
import io.github.takeshinishikawa.comunicador.safety.AlertKind.OVERHEATED
import io.github.takeshinishikawa.comunicador.safety.AlertKind.SILENT_BELL
import io.github.takeshinishikawa.comunicador.safety.AlertKind.SILENT_VOICE
import io.github.takeshinishikawa.comunicador.safety.AlertKind.UNPLUGGED
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Do aparelho (de mentira) à faixa e à voz, com a regra, o [VoiceDesk], a sessão, a calibração e a trava de verdade. */
class DeviceAlertsWiringTest {
    private val OUT_OF_PLACE = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)
    private val AppRig.alert get() = app.alerts.shown.value

    private fun AppRig.said(kind: AlertKind) = voice.said.filter { it.text == kind.text }

    private fun AppRig.lowBattery(percent: Int = 20) { device.reading = device.reading.copy(batteryPercent = percent, plugged = false) }

    private fun AppRig.assertNoTwoVoices() = voice.said.zipWithNext { a, b ->
        assertTrue((a.toMillis ?: Long.MAX_VALUE) <= b.fromMillis, "\"${a.text}\" por cima de \"${b.text}\"")
    }

    @Test
    fun eachReasonIsShownAndSpokenWithinFiveSeconds() {
        val causes = mapOf<AlertKind, AppRig.() -> Unit>(
            BATTERY_LOW to { lowBattery(20) },
            BATTERY_CRITICAL to { lowBattery(10) },
            UNPLUGGED to { device.reading = device.reading.copy(plugged = false) },
            OVERHEATED to { device.reading = device.reading.copy(overheated = true) },
        )
        for ((kind, cause) in causes) appTest {
            open()
            assertNull(alert)
            cause()
            pass(5_000)
            // Sair da tomada com bateria baixa são dois avisos do mesmo instante: a faixa mostra o mais urgente.
            assertEquals(kind, alert?.kind)
            assertTrue(alert!!.onTop)
            assertEquals(1, said(kind).size, "$kind: ${voice.texts}")
            pass(120_000)
            assertEquals(1, said(kind).size)
            assertEquals(1, voice.attentions - (voice.said.size - 1))
            assertNoTwoVoices()
            assertTrue(events.isEmpty() && uncaught.isEmpty(), "$events $uncaught")
        }
    }

    @Test
    fun theSilentBellIsOnlyVisualAndATouchFixesIt() = appTest {
        device.reading = device.reading.copy(alarmMuted = true)
        open()
        assertEquals(SILENT_BELL, alert?.kind)
        pass(60_000)
        assertTrue(alert!!.onTop)
        assertTrue(voice.said.isEmpty() && voice.attentions == 0)
        app.alerts.raiseVolume()
        pass(20)
        assertNull(alert)
    }

    /** A frase sai muda: a faixa fica, um som no canal de alarme chama uma vez, e o toque conserta. */
    @Test
    fun theSilentVoiceIsShownCallsOnceOnTheAlarmChannelAndATouchFixesIt() = appTest {
        open()
        device.reading = device.reading.copy(voiceMuted = true)
        pass(5_000)
        assertEquals(SILENT_VOICE.text, alert?.text)
        assertEquals(1, voice.alarmCalls.size)
        pass(20 * 60_000)
        assertTrue(alert!!.onTop)
        assertEquals(1, voice.alarmCalls.size)
        assertTrue(voice.said.isEmpty() && voice.attentions == 0)
        app.alerts.raiseVolume()
        pass(20)
        assertNull(alert)
    }

    @Test
    fun theVoiceMutedAgainSoonIsShownAtOnceButCallsOnlyAfterFiveMinutes() = appTest {
        open()
        for (round in 0 until 400) { // muda e volta a cada 2 s, por uns 13 min
            device.reading = device.reading.copy(voiceMuted = round % 2 == 0)
            pass(2_000)
            assertEquals(SILENT_VOICE.takeIf { round % 2 == 0 }, alert?.kind)
        }
        assertEquals(3, voice.alarmCalls.size)
        voice.alarmCalls.zipWithNext { a, b -> assertTrue(b - a >= 5 * 60_000, "$a e $b") }
    }

    @Test
    fun closingTheDoNotDisturbStripDoesNotCloseTheSilentVoiceNobodySaw() = appTest {
        device.reading = device.reading.copy(alarmMuted = true, voiceMuted = true, totalSilence = true)
        open()
        pass(5_000)
        assertEquals(SILENT_BELL, alert?.kind)
        app.alerts.dismiss(SILENT_BELL)
        pass(60_000)
        assertNull(alert)
        device.reading = device.reading.copy(alarmMuted = false, totalSilence = false)
        pass(5_000)
        assertEquals(SILENT_VOICE.text, alert?.text)
        assertEquals(1, voice.alarmCalls.size)
    }

    @Test
    fun closingAStripThatOnlyNamedTheBellDoesNotCloseTheSilentVoice() = appTest {
        open()
        device.obeys = false
        device.reading = device.reading.copy(alarmMuted = true)
        pass(5_000)
        app.alerts.raiseVolume()
        pass(20)
        device.reading = device.reading.copy(voiceMuted = true)
        pass(5_000)
        assertTrue(alert!!.text.contains("aumente o alarme"), alert?.text)
        app.alerts.dismiss(SILENT_BELL)
        pass(5_000)
        assertEquals(SILENT_VOICE, alert?.kind)
        device.reading = device.reading.copy(alarmMuted = false)
        pass(5_000)
        assertEquals(SILENT_VOICE, alert?.kind)
        assertEquals(1, voice.alarmCalls.size)
    }

    @Test
    fun withBothSilentThereIsOneStripNoCallAndClosingClosesBoth() = appTest {
        device.reading = device.reading.copy(alarmMuted = true, voiceMuted = true)
        open()
        pass(60_000)
        assertEquals(SILENT_BELL, alert?.kind)
        assertEquals("Campainha e voz sem som. Toque aqui para aumentar o volume.", alert?.text)
        app.alerts.dismiss(alert!!.kind)
        pass(60_000)
        assertNull(alert)
        assertTrue(voice.alarmCalls.isEmpty())
        app.onReopened()
        app.alerts.raiseVolume()
        pass(5_000)
        assertNull(alert)
    }

    /** O som espera a campainha e a frase; cortado pela campainha, não se repete. */
    @Test
    fun theCallNeverSoundsOverTheBellNorThePhrase() {
        appTest {
            open()
            app.act(UiAction.RingBell)
            pass(100)
            device.reading = device.reading.copy(voiceMuted = true)
            pass(10_000)
            assertEquals(SILENT_VOICE, alert?.kind)
            assertTrue(voice.alarmCalls.isEmpty())
            app.act(UiAction.SilenceBell)
            pass(5_000)
            assertEquals(1, voice.alarmCalls.size)
        }
        appTest {
            open()
            voice.hangs = true
            app.act(UiAction.SelectItem("agua"))
            device.reading = device.reading.copy(voiceMuted = true)
            pass(10_000)
            assertTrue(voice.alarmCalls.isEmpty())
            app.act(UiAction.StopSpeech)
            passUntil(5_000) { voice.alarmCalls.isNotEmpty() }
            assertTrue(app.alerts.isSpeaking)
            app.act(UiAction.RingBell)
            pass(60)
            assertFalse(app.alerts.isSpeaking)
            app.act(UiAction.SilenceBell)
            pass(60_000)
            assertEquals(1, voice.alarmCalls.size)
        }
    }

    @Test
    fun aVolumeThatDoesNotMoveSaysWhatToDo() = appTest {
        device.reading = device.reading.copy(alarmMuted = true)
        device.obeys = false
        open()
        app.alerts.raiseVolume()
        pass(20)
        assertTrue("Não Perturbe" in assertNotNull(alert).text)
        app.alerts.dismiss(SILENT_BELL)
        pass(10_000)
        assertNull(alert)
        app.onReopened()
        assertEquals(SILENT_BELL.text, alert?.text)
    }

    @Test
    fun waitsForThePersonAndNeverCutsThePhrase() = appTest {
        open()
        voice.hangs = true
        app.act(UiAction.SelectItem("agua"))
        pass(100)
        assertEquals("Quero água", state.speaking)
        lowBattery()
        pass(10_000)
        assertEquals(BATTERY_LOW, alert?.kind)
        assertEquals(1, voice.said.size)
        voice.hangs = false
        app.act(UiAction.StopSpeech)
        pass(5_000)
        assertEquals(1, said(BATTERY_LOW).size)
        assertNoTwoVoices()
    }

    @Test
    fun cutByThePersonItIsSaidWholeLater() = appTest {
        open()
        lowBattery()
        passUntil(5_000) { said(BATTERY_LOW).isNotEmpty() }
        app.act(UiAction.SelectItem("agua"))
        pass(300)
        assertEquals("Quero água", voice.texts.last())
        assertEquals(1, said(BATTERY_LOW).size)
        pass(25_000)
        val last = said(BATTERY_LOW).last()
        assertEquals(2, said(BATTERY_LOW).size)
        assertTrue(last.toMillis!! - last.fromMillis > 1_000)
        pass(400_000)
        assertEquals(2, said(BATTERY_LOW).size)
        assertNoTwoVoices()
    }

    @Test
    fun silentWhileTheBellRingsAndCutByIt() = appTest {
        open()
        lowBattery()
        passUntil(5_000) { said(BATTERY_LOW).isNotEmpty() }
        app.act(UiAction.RingBell)
        pass(40)
        assertNotNull(said(BATTERY_LOW).single().toMillis)
        pass(10_000)
        bell.state.value = bell.state.value.copy(phase = BellPhase.SILENT_WAIT)
        pass(10_000)
        assertEquals(1, said(BATTERY_LOW).size)
        app.act(UiAction.SilenceBell)
        pass(5_000)
        assertEquals(2, said(BATTERY_LOW).size)
    }

    @Test
    fun aReasonThatEndsWhileWaitingIsNotSpoken() = appTest {
        open()
        app.act(UiAction.RingBell)
        lowBattery()
        device.reading = device.reading.copy(overheated = true)
        pass(5_000)
        device.reading = device.reading.copy(plugged = true, overheated = false)
        pass(5_000)
        app.act(UiAction.SilenceBell)
        pass(10_000)
        assertTrue(voice.said.isEmpty(), "${voice.texts}")
        assertNull(alert)

        voice.hangs = true
        app.act(UiAction.SelectItem("agua"))
        device.reading = device.reading.copy(overheated = true)
        pass(5_000)
        device.reading = device.reading.copy(overheated = false)
        pass(5_000)
        voice.hangs = false
        app.act(UiAction.StopSpeech)
        pass(10_000)
        assertEquals(listOf("Quero água"), voice.texts)
    }

    /** A calibração espera o fim da própria fala: o aviso não a corta nem atrasa. */
    @Test
    fun theCalibrationRunsAsIfThereWereNoAlert() {
        var alone = 0L
        appTest { open(); alone = calibrate() }
        appTest {
            open()
            lowBattery()
            passUntil(5_000) { said(BATTERY_LOW).isNotEmpty() }
            assertEquals(alone, calibrate())
            pass(300)
            assertEquals(GazeAvailability.Available, state.gaze)
            assertEquals(BATTERY_LOW, alert?.kind)
            assertEquals(1, said(BATTERY_LOW).size)
            pass(8_000)
            assertEquals(2, said(BATTERY_LOW).size)
            assertNoTwoVoices()
        }
    }

    /** Travado pela posição, o aviso surgindo em qualquer hora: a trava diz o mesmo, inteiro, e o olhar volta no mesmo tempo. */
    @Test
    fun thePositionLockSpeaksFirstAndTheGazeComesBack() {
        fun run(warnAt: Long?): Pair<List<String>, Long> {
            var result = emptyList<String>() to 0L
            appTest {
                open()
                calibrate()
                pass(5_000)
                follow()
                val before = voice.said.size
                camera.place = Place(side = 6f)
                var spent = 0L
                var warning = false
                val back = passUntil(60_000) {
                    if (spent == warnAt) device.reading = device.reading.copy(overheated = true)
                    spent += 20
                    val starts = app.alerts.isSpeaking && !warning
                    warning = app.alerts.isSpeaking
                    val asked = app.position.value?.look
                    assertFalse(starts && asked != null && state.gaze == OUT_OF_PLACE, "começou com a pessoa olhando para $asked")
                    spent > 1_500 && state.gaze == GazeAvailability.Available
                }
                pass(25_000)
                if (warnAt != null) assertEquals(1, said(OVERHEATED).count { it.toMillis!! - it.fromMillis > 1_500 }, "${voice.texts}")
                assertNoTwoVoices()
                val guard = voice.said.drop(before).filter { it.text != OVERHEATED.text }
                assertTrue(guard.isNotEmpty() && guard.all { it.toMillis!! - it.fromMillis >= (250 + 65 * it.text.length / it.rate).toLong() }, "trava cortada")
                result = guard.map { it.text } to back
            }
            return result
        }
        val alone = run(null)
        for (warnAt in 0L..alone.second step 400) assertEquals(alone, run(warnAt), "aviso em $warnAt ms")
    }

    @Test
    fun theCallToPutThePhoneBackIsNotCut() = appTest {
        open()
        calibrate()
        pass(5_000)
        val before = voice.said.size
        camera.place = Place(side = 25f)
        passUntil(20_000) { voice.said.size > before }
        device.reading = device.reading.copy(overheated = true)
        pass(8_000)
        val call = voice.said[before]
        assertTrue(call.toMillis!! - call.fromMillis >= (250 + 65 * call.text.length / call.rate).toLong(), "cortou \"${call.text}\"")
        passUntil(30_000) { said(OVERHEATED).isNotEmpty() }
        assertEquals(1, said(OVERHEATED).size, "${voice.texts}")
        assertNoTwoVoices()
    }

    /** Quem não volta ao meio ouve o pedido na mesma hora, com ou sem aviso: ele corta o aviso, que sai inteiro depois. */
    @Test
    fun theRequestToLookAtTheMiddleDoesNotWaitForTheAlert() {
        var cuts = 0
        fun askedAt(warnAt: Long): Long {
            var at = 0L
            appTest {
                open()
                calibrate()
                look(Direction.CENTER, 3_000)
                look(Direction.LEFT, 1_600) // fala, e o olhar fica do lado
                val asks = voice.said.count { "Olhe para o meio" in it.text }
                pass(warnAt)
                lowBattery()
                at = warnAt + passUntil(20_000) { voice.said.count { "Olhe para o meio" in it.text } > asks }
                cuts += said(BATTERY_LOW).count { it.toMillis!! - it.fromMillis < 1_000 }
                look(Direction.CENTER, 25_000)
                assertEquals(1, said(BATTERY_LOW).count { it.toMillis!! - it.fromMillis > 1_000 })
                assertNoTwoVoices()
            }
            return at
        }
        val times = (0L..4_000L step 400).map(::askedAt)
        assertEquals(1, times.toSet().size, "$times")
        assertTrue(cuts > 0, "nunca estava falando na hora")
    }

    @Test
    fun aVoiceThatFailsOrNeverEndsDoesNotInsist() {
        for (hangs in listOf(false, true)) appTest {
            open()
            voice.heard = false
            voice.hangs = hangs
            device.reading = device.reading.copy(overheated = true)
            pass(120_000)
            assertEquals(1, said(OVERHEATED).size)
            assertNotNull(said(OVERHEATED).single().toMillis, "ficou preso")
            assertEquals(OVERHEATED, alert?.kind)
        }
    }

    /** O ajuste mais lento do cuidador cabe no limite da fala. */
    @Test
    fun theSlowestVoiceIsHeardToTheEnd() = appTest(settings = FakeSettingsRepository(AppSettings(speechRate = AppSettings.SPEECH_RATE.start))) {
        open()
        device.reading = device.reading.copy(overheated = true)
        pass(60_000)
        val only = said(OVERHEATED).single()
        assertTrue(only.toMillis!! - only.fromMillis >= 65 * OVERHEATED.text.length / only.rate)
    }

    @Test
    fun aBrokenDeviceTakesNothingDown() = appTest {
        device.failure = { IllegalStateException() }
        open()
        app.alerts.raiseVolume()
        app.act(UiAction.SelectItem("agua"))
        pass(5_000)
        assertNull(alert)
        assertEquals("Quero água", voice.texts.last())
        assertEquals(setOf(EventCode.APP_ERROR), events.toSet())
        device.failure = null
        lowBattery()
        pass(5_000)
        assertEquals(BATTERY_LOW, alert?.kind)
        assertTrue(uncaught.isEmpty())
    }

    @Test
    fun aReadingThatHangsStopsOnlyTheAlerts() {
        val stuck = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
        }
        appTest(background = stuck) {
            open()
            lowBattery()
            app.act(UiAction.SelectItem("agua"))
            pass(5_000)
            assertEquals("Quero água", voice.texts.last())
            app.act(UiAction.RingBell)
            pass(100)
            assertEquals(1, bell.rings)
        }
    }

    @Test
    fun readsOnlyInFrontAndCatchesUpOnReturning() = appTest {
        open()
        app.onVisible(false)
        pass(3_000)
        val reads = device.reads
        lowBattery()
        pass(60_000)
        assertEquals(reads, device.reads)
        app.alerts.raiseVolume() // um toque do último instante
        pass(5_000)
        assertTrue(voice.said.isEmpty())
        app.onVisible(true)
        pass(5_000)
        assertEquals(1, said(BATTERY_LOW).size)
    }

    /** Carregando à noite com a tela apagada, tiram o cabo e abrem de manhã: ninguém precisa conferir a tomada. */
    @Test
    fun aCableTakenOutInTheBackgroundIsNotAWarningButTheBatteryIs() {
        for (away in listOf(500L, 60_000L)) for (battery in listOf(100, 20, 10)) appTest {
            open()
            app.onVisible(false)
            pass(away)
            device.reading = device.reading.copy(batteryPercent = battery, plugged = false)
            pass(away)
            app.onVisible(true)
            pass(6_000)
            val expected = when (battery) { 100 -> null; 20 -> BATTERY_LOW; else -> BATTERY_CRITICAL }
            assertEquals(expected, alert?.kind)
            assertEquals(listOfNotNull(expected?.text), voice.texts)
            device.reading = device.reading.copy(batteryPercent = 100, plugged = true)
            pass(5_000)
            device.reading = device.reading.copy(plugged = false)
            pass(5_000)
            assertEquals(1, said(UNPLUGGED).size, "tirar o cabo à frente segue avisando")
        }
    }

    @Test
    fun whoTalksWithoutStoppingHearsAtMostThreeSpacedAttempts() = appTest(settings = FakeSettingsRepository(AppSettings(speechRate = AppSettings.SPEECH_RATE.start))) {
        open()
        lowBattery()
        repeat(60) {
            pass(4_000)
            app.act(UiAction.SelectItem("agua"))
        }
        val tries = voice.said.filter { it.text != "Quero água" }
        assertEquals(List(3) { BATTERY_LOW.text } + List(3) { UNPLUGGED.text }, tries.map { it.text }) // dois avisos, um de cada vez
        assertEquals(6, voice.attentions)
        tries.zipWithNext { a, b -> assertTrue(b.fromMillis - a.toMillis!! >= 20_000) }
        assertEquals(BATTERY_LOW, alert?.kind, "fica o visual")
        lowBattery(10)
        pass(10_000)
        assertEquals(1, said(BATTERY_CRITICAL).size)
    }

    @Test
    fun aLooseCableNeitherCoversTheGazeAgainNorUndoesTheDismissal() = appTest {
        open()
        var onTop = 0
        for (second in 0 until 300) {
            if (second % 5 == 0) device.reading = device.reading.copy(plugged = second % 10 != 0)
            pass(1_000)
            if (alert?.onTop == true) onTop++
        }
        assertTrue(onTop in 1..20, "$onTop s por cima do olhar")
        device.reading = device.reading.copy(plugged = false)
        pass(3_000)
        app.alerts.dismiss(UNPLUGGED)
        repeat(30) {
            device.reading = device.reading.copy(plugged = it % 2 == 0)
            pass(5_000)
            assertNull(alert)
        }
    }

    /** Fecharam os avisos, ligaram o cabo e ele caiu de novo: a 10%, ninguém pode ficar sem saber até o celular apagar. */
    @Test
    fun aDismissedAlertWhoseReasonCameBackIsShownAndSpokenAgain() = appTest {
        open()
        lowBattery(10)
        pass(15_000)
        app.alerts.dismiss(BATTERY_CRITICAL)
        app.alerts.dismiss(UNPLUGGED)
        for (plugged in listOf(true, false, true, false)) { // e as oscilações não empurram o prazo
            device.reading = device.reading.copy(plugged = plugged)
            pass(60_000)
        }
        assertNull(alert)
        pass(60_000)
        assertEquals(BATTERY_CRITICAL, alert?.kind)
        assertEquals(listOf(2, 2), listOf(said(BATTERY_CRITICAL).size, said(UNPLUGGED).size), "${voice.texts}")
        pass(60 * 60_000)
        assertEquals(BATTERY_CRITICAL, alert?.kind)
        assertEquals(4, voice.said.size)
        assertNoTwoVoices()
    }

    @Test
    fun dismissingSilencesItAndItStaysAway() = appTest {
        open()
        device.reading = device.reading.copy(overheated = true)
        passUntil(5_000) { said(OVERHEATED).isNotEmpty() }
        app.alerts.dismiss(OVERHEATED)
        pass(60_000)
        assertNull(alert)
        assertEquals(1, said(OVERHEATED).size)
        assertTrue(said(OVERHEATED).single().let { it.toMillis!! - it.fromMillis } < 200)
    }

    @Test
    fun alsoWarnsInPauseAndWithTouchOnly() {
        appTest {
            open()
            app.act(UiAction.Pause)
            lowBattery()
            pass(5_000)
            assertEquals(AppScreen.PAUSE, state.screen)
            assertEquals(1, said(BATTERY_LOW).size)
        }
        appTest(settings = FakeSettingsRepository(AppSettings(accessMode = AccessMode.TOUCH_ONLY))) {
            open()
            lowBattery()
            pass(5_000)
            assertEquals(BATTERY_LOW, alert?.kind)
            assertEquals(1, said(BATTERY_LOW).size)
            assertFalse(state.bell.isActive)
        }
    }
}
