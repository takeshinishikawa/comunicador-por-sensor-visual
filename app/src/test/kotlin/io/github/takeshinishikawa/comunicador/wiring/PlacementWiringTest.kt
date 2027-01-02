package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.gaze.PhoneAdvice
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A posição ao vivo com as peças de verdade: câmera e luz → orientação → calibração → voz. Coletar [AppController.placement] é estar com ela na tela. */
class PlacementWiringTest {
    private val uncalibrated = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)
    private val good = "Posição boa. Toque em Calibrar."
    private val goodAgain = "Posição boa. Pode tentar de novo."
    private val waiting = "Ponha o celular de frente para o rosto, a 35 a 50 cm."
    private val dark = "Está escuro. Acenda uma luz de frente para o rosto."
    private val far = Place(distance = 70f / 45f - 1f)

    private val AppRig.line get() = app.placement.value?.message

    /** A tela abre: daí em diante, tudo o que ela mostrou. */
    private fun AppRig.show(into: MutableList<PositionUi?> = mutableListOf()): Job = scope.launch { app.placement.collect { into += it } }.also { pass(1_500) }

    private fun AppRig.calm() = assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")

    private fun AppRig.failToCalibrate() {
        camera.irisMisses = Direction.UP
        camera.look = { state.calibration?.step ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        passUntil(90_000) { state.calibration?.failed == true }
        pass(1_500)
    }

    @Test
    fun fromTooFarToAPhraseSpokenByGaze() = appTest {
        camera.place = far
        open()
        assertEquals(uncalibrated, state.gaze)
        show()
        assertEquals("Longe demais. Aproxime o celular do rosto.", line)
        val shown = assertNotNull(app.placement.value)
        assertTrue(assertNotNull(shown.outline).width < assertNotNull(shown.mold).width)
        camera.place = Place()
        pass(1_500)
        assertEquals(good, line)
        assertTrue(voice.texts.isEmpty(), "esta tela não fala: ${voice.texts}")
        calibrate()
        assertTrue(voice.texts.none { said -> PhoneAdvice.entries.any { it.text in said } }, "boa na tela, e a calibração reclamou: ${voice.texts}")
        assertNull(line)
        look(Direction.CENTER, 3_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        app.act(UiAction.OpenQuickPanel)
        look(Direction.CENTER, 900)
        look(Direction.UP, 1_600)
        assertEquals(listOf("Sim"), voice.phrases)
        assertNull(line)
        calm()
    }

    @Test
    fun theLightAndTheFaceAreSaidAsTheyChange() = appTest {
        light.value.value = 10f
        camera.face = false
        open()
        show()
        assertEquals(dark, line)
        light.value.value = 300f
        pass(1_000)
        assertEquals("Não vejo o rosto. Ponha o celular de frente para a pessoa.", line)
        assertNull(app.placement.value?.outline)
        camera.face = true
        camera.place = Place(side = 25f)
        pass(1_500)
        assertEquals("Ponha o celular na frente do rosto." to Direction.RIGHT, line to app.placement.value?.arrow)
        camera.place = Place()
        camera.pitch = 20f
        pass(1_500)
        assertEquals(PhoneAdvice.LOW.text, line)
        camera.pitch = 0f
        light.value.value = 10f
        pass(1_500)
        assertEquals(dark, line)
        light.value.value = Float.NaN
        pass(1_500)
        assertEquals(good, line)
        calm()
    }

    /** O que a calibração vai criticar por voz já está dito na tela, com as mesmas palavras; e "Calibrar" vale assim mesmo. */
    @Test
    fun theAngleIsTheSameForTheScreenAndForTheVoiceAndNeverBlocks() = appTest {
        camera.pitch = 16f
        open()
        show()
        assertEquals(PhoneAdvice.LOW.text, line)
        calibrate()
        assertTrue(PhoneAdvice.LOW.text in voice.texts)
        pass(3_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        calm()
    }

    @Test
    fun aFailedCalibrationShowsThePositionAndTheNextOneWorks() = appTest {
        open()
        show()
        failToCalibrate()
        assertEquals(AppScreen.CALIBRATION, state.screen)
        assertEquals(goodAgain, line)
        camera.place = far
        pass(1_500)
        assertEquals("Longe demais. Aproxime o celular do rosto.", line)
        assertEquals(1, light.on)
        camera.place = Place()
        camera.irisMisses = null
        pass(1_500)
        assertEquals(goodAgain, line)
        app.act(UiAction.StartCalibration)
        pass(100)
        assertNull(line, "calibrando, só o alvo")
        assertEquals(0, light.on)
        passUntil(60_000) { state.calibration == null }
        look(Direction.CENTER, 3_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        assertNull(line)
        assertEquals(1, light.mostOn)
        calm()
    }

    /** Refazer uma calibração que já havia, e falhar, também precisa da orientação; cancelada, ela some. */
    @Test
    fun aFailedRecalibrationShowsItAndLeavingHidesIt() = appTest {
        open()
        calibrate()
        show()
        assertNull(line)
        failToCalibrate()
        assertEquals(goodAgain, line)
        app.act(UiAction.CancelCalibration)
        pass(300)
        assertNull(line)
        assertEquals(0, light.on)
        calm()
    }

    @Test
    fun withNobodyShowingItNothingIsComputedAndTheSensorStaysOff() = appTest {
        open()
        pass(5_000)
        assertEquals(uncalibrated, state.gaze)
        assertNull(line)
        assertEquals(0, light.mostOn)
        val screen = show()
        assertEquals(good to 1, line to light.on)
        screen.cancel()
        pass(300)
        assertNull(line)
        assertEquals(0, light.on)
        calm()
    }

    @Test
    fun calibratedNothingIsPublishedAndTheSensorStaysOff() = appTest {
        open()
        calibrate()
        val seen = mutableListOf<PositionUi?>()
        show(seen)
        look(Direction.CENTER, 5_000)
        camera.face = false
        pass(3_000)
        camera.face = true
        camera.place = Place(side = -12f, reads = Direction.RIGHT)
        pass(10_000)
        assertEquals(listOf<PositionUi?>(null), seen)
        assertEquals(0, light.mostOn)
    }

    @Test
    fun theBackgroundTurnsItOffAndTheReturnStartsOver() = appTest {
        open()
        val seen = mutableListOf<PositionUi?>()
        show(seen)
        assertEquals(good, line)
        app.onVisible(false)
        pass(50)
        assertNull(line)
        assertEquals(0, light.on)
        camera.place = far
        pass(20_000)
        assertNull(line)
        assertEquals(0, light.on)
        val before = seen.size
        app.onVisible(true)
        pass(3_000)
        assertEquals("Longe demais. Aproxime o celular do rosto.", line)
        assertTrue(seen.drop(before).none { it?.message == good }, "${seen.drop(before)}")
        assertEquals(1, light.on)
        calm()
    }

    @Test
    fun aTurnForgetsWhatWasSeen() = appTest {
        open()
        show()
        assertEquals(good, line)
        camera.place = far
        val seen = mutableListOf<PositionUi?>()
        app.onRotation(90)
        scope.launch { app.placement.collect { seen += it } }
        pass(3_000)
        assertEquals("Longe demais. Aproxime o celular do rosto.", line)
        assertTrue(seen.none { it?.message == good }, "$seen")
        calm()
    }

    @Test
    fun aCameraThatStopsTakesTheGoodAway() = appTest {
        open()
        show()
        assertEquals(good, line)
        camera.muted = true
        pass(1_300)
        assertEquals(waiting, line)
        assertNull(app.placement.value?.outline)
        pass(2_500)
        assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FRAMES), state.gaze)
        assertNull(line)
        assertEquals(0, light.on)
        camera.muted = false
        pass(2_500)
        assertEquals(good, line)
    }

    @Test
    fun withoutTheCameraThereIsNothingToGuide() = appTest {
        open(permission = false)
        show()
        app.act(UiAction.StartCalibration)
        pass(500)
        assertEquals(true, state.calibration?.failed)
        assertNull(line)
        assertEquals(0, light.mostOn)
    }

    @Test
    fun aMissingOrBrokenSensorOnlyMeansNoWordAboutLight() {
        appTest {
            light.missing = true
            light.value.value = 1f
            open()
            show()
            assertEquals(good, line)
            calm()
        }
        appTest {
            light.value.value = 1f
            open()
            show()
            assertEquals(dark, line)
            light.failure = { IllegalStateException() }
            light.value.value = 2f
            pass(1_500)
            assertEquals(good, line, "a leitura velha não fica")
            pass(5_000)
            assertEquals(listOf(EventCode.APP_ERROR), events, "uma vez só")
            assertTrue(uncaught.isEmpty())
            calibrate()
            look(Direction.CENTER, 3_000)
            assertEquals(GazeAvailability.Available, state.gaze)
        }
    }

    /** Com tudo parado, a tela não é redesenhada a cada quadro. */
    @Test
    fun aStillFacePublishesOnlyOnce() = appTest {
        open()
        val seen = mutableListOf<PositionUi?>()
        show(seen)
        val before = seen.size
        pass(10_000)
        assertEquals(before, seen.size, "$seen")
        assertTrue(before <= 5, "$seen")
    }
}
