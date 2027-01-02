package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.KeyValueStore
import io.github.takeshinishikawa.comunicador.data.StoredSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A voz que quem cuida muda nos Ajustes, do toque ao que se ouve e ao disco, com sessão, trava e roteiro de verdade. */
class VoiceSettingsWiringTest {
    private val sample = "Esta é a voz do comunicador."

    private fun AppRig.change(block: AppSettings.() -> AppSettings) = app.act(UiAction.UpdateSettings(state.settings.block()))
    private fun AppRig.samples() = voice.said.filter { it.text == sample }

    @Test
    fun eachChangeOfVoiceIsHeardWithItAndOnlyTheLastTapGoesToTheEnd() = appTest {
        open(permission = false)
        app.act(UiAction.OpenPace)
        listOf(1.1f, 1.2f, 1.3f, 1.4f, 1.5f).forEach {
            change { copy(speechRate = it) }
            pass(300)
        }
        pass(5_000)
        assertEquals(listOf(1.1f, 1.2f, 1.3f, 1.4f, 1.5f), samples().map { it.rate })
        assertEquals(listOf(false, false, false, false, true), samples().map { it.toMillis!! - it.fromMillis > 1_000 })
        samples().zipWithNext { a, b -> assertTrue(a.toMillis!! <= b.fromMillis, "duas ao mesmo tempo") }

        change { copy(speechPitch = 0.7f) }
        pass(5_000)
        change { copy(speechRate = 1f, speechPitch = 1f) }
        pass(5_000)
        assertEquals(listOf(1.5f to 0.7f, 1f to 1f), samples().takeLast(2).map { it.rate to it.pitch })
    }

    @Test
    fun whatIsNotTheVoiceHasNoSample() = appTest {
        open(permission = false)
        change { copy(dwellMillis = 2_000) }
        change { copy(yesNo = YesNoMapping.LEFT_YES) }
        change { this }
        pass(5_000)
        assertEquals(emptyList(), voice.texts)
    }

    @Test
    fun theSampleNeverCutsNorCoversAnyone() = appTest {
        open()
        var rate = 1f
        fun touched() {
            rate = if (rate == 1f) 1.1f else 1f
            val before = samples().size
            change { copy(speechRate = rate) }
            pass(100)
            assertEquals(before, samples().size)
        }
        app.act(UiAction.SelectItem("agua"))
        pass(100)
        touched()
        pass(5_000)
        assertTrue(voice.said.single().run { toMillis!! - fromMillis > 800 }, "a frase foi cortada")

        bell.ring()
        pass(100)
        touched()
        bell.silence()
        pass(100)

        device.reading = device.reading.copy(overheated = true)
        passUntil(5_000) { app.alerts.isSpeaking }
        touched()
        pass(20_000)
        assertEquals(1, voice.said.count { it.text == app.alerts.shown.value?.text }, "o aviso foi cortado e repetido")

        app.act(UiAction.StartCalibration)
        pass(100)
        touched()
    }

    @Test
    fun aPhraseAWarningTheBellAndTheCalibrationCutTheSample() = appTest {
        open()
        fun cutBy(what: String, other: () -> Unit) {
            change { copy(speechPitch = if (speechPitch == 1f) 1.1f else 1f) }
            pass(20)
            assertEquals(null, samples().last().toMillis, what)
            other()
            pass(100)
            assertNotNull(samples().last().toMillis, what)
        }
        voice.hangs = true // nem uma fala que nunca termina segura as outras
        cutBy("frase") { app.act(UiAction.SelectItem("agua")) }
        assertEquals("Quero água", voice.texts.last())
        voice.hangs = false
        app.act(UiAction.StopSpeech)
        pass(5_000)
        cutBy("campainha") { bell.ring() }
        bell.silence()
        pass(100)
        cutBy("calibração") { app.act(UiAction.StartCalibration) }
        app.act(UiAction.CancelCalibration)
        pass(100)
        voice.hangs = true
        cutBy("aviso do aparelho") {
            device.reading = device.reading.copy(overheated = true)
            pass(3_000)
        }
        assertTrue(app.alerts.isSpeaking)
    }

    /** Quem cuida pode estar longe: o aviso nunca sai mais rápido que hoje nem com outro tom; mais devagar, acompanha. */
    @Test
    fun guidanceKeepsItsToneAndItsTopSpeed() {
        listOf(0.5f to 0.8f, 1f to 1.6f, 1.5f to 1.6f).forEach { (rate, expected) ->
            appTest(settings = FakeSettingsRepository(AppSettings(speechRate = rate, speechPitch = 1.3f))) {
                open()
                app.act(UiAction.StartCalibration)
                pass(100)
                assertEquals(expected to 1f, voice.said.last().run { this.rate to pitch })
                app.act(UiAction.CancelCalibration)
                app.act(UiAction.SelectItem("agua"))
                pass(100)
                assertEquals(rate to 1.3f, voice.said.last().run { this.rate to pitch })
            }
        }
    }

    @Test
    fun theVoiceIsKeptThroughACalibrationAndAReopening() {
        val disk = object : KeyValueStore {
            val texts = mutableMapOf<String, String>()
            override suspend fun read(key: String): String? = texts[key]
            override suspend fun write(key: String, value: String?) { if (value == null) texts.remove(key) else texts[key] = value }
            override suspend fun removeByPrefix(prefix: String) = Unit
        }
        fun opening(body: suspend AppRig.() -> Unit) =
            appTest(settings = StoredSettingsRepository(disk, CoroutineScope(Dispatchers.Unconfined)), body = body)
        opening {
            open()
            change { copy(speechRate = 0.8f, speechPitch = 1.2f) }
            pass(5_000)
            calibrate()
            pass(5_000)
        }
        opening {
            open()
            calibrate()
            pass(5_000)
            app.act(UiAction.SelectItem("agua"))
            pass(5_000)
            assertEquals(0.8f to 1.2f, voice.said.last().run { rate to pitch })
            assertEquals(0, samples().size, "ler do disco não é um toque")
        }
    }
}
