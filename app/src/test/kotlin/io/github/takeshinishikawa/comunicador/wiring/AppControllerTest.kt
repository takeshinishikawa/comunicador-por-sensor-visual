package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O caminho inteiro, da câmera à voz, com estimador, roteiro, sessão e codec de verdade. */
class AppControllerTest {
    private fun off(reason: GazeUnavailableReason) = GazeAvailability.Unavailable(reason)

    @Test
    fun calibratesChoosesAPhraseByGazeAndSpeaks() = appTest {
        open()
        assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
        assertTrue(calibrate() <= 20_000)
        pass(300)
        assertEquals(GazeAvailability.Available, state.gaze)
        assertEquals(26, disk.stored.values.single().values.size)

        look(Direction.CENTER, 1_000)
        look(Direction.LEFT, 1_600) // "Água", sozinha no grupo da esquerda
        assertEquals("Quero água", state.speaking)
        look(Direction.CENTER, 3_000)
        assertEquals("Quero água", voice.texts.last())
        assertNull(state.speaking)
        assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")
    }

    @Test
    fun nothingIsCollectedUntilSomeoneTouchesCalibrate() = appTest {
        open()
        pass(60_000)
        assertEquals(AppScreen.PHRASES, state.screen)
        assertTrue(voice.said.isEmpty())
        assertTrue(disk.stored.isEmpty())
    }

    @Test
    fun theStoredCalibrationIsUsedOnTheNextOpening() {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        appTest(disk) {
            open()
            assertEquals(GazeAvailability.Available, state.gaze)
            look(Direction.CENTER, 1_000)
            look(Direction.LEFT, 1_600)
            assertEquals("Quero água", state.speaking)
        }
    }

    /** Só a íris, sem compensação: na leitura anterior o queixo mais baixo falava "Sim" sozinho. A medição mostra o desvio inteiro da íris. */
    @Test
    fun aLowerChinDoesNotAnswerByItselfAndYesStillWorks() = appTest {
        open()
        calibrate()
        pass(2_000)
        val said = voice.said.size
        listOf(null, UiAction.OpenQuickPanel, UiAction.Pause).forEach { screen ->
            screen?.let(app::act)
            repeat(3) {
                camera.chinDown = false
                look(Direction.CENTER, 2_000)
                camera.chinDown = true
                look(Direction.CENTER, 5_000)
            }
            assertEquals(0, bell.rings, "$screen")
            assertEquals(said, voice.said.size, "$screen: ${voice.texts}")
            app.act(UiAction.Resume)
        }
        app.act(UiAction.OpenQuickPanel)
        look(Direction.CENTER, 1_000)
        look(Direction.UP, 1_600)
        assertEquals("Sim", voice.texts.last())
        look(Direction.CENTER, 5_000)
        app.resetMeasurement()
        look(Direction.CENTER, 10_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        assertEquals(0.31f, assertNotNull(app.measurement.value.medianVertical), 0.03f)
    }

    @Test
    fun aSideTheIrisMissesIsNotAcceptedEvenIfTheBlendshapesSeeIt() = appTest {
        open()
        camera.irisMisses = Direction.UP
        camera.look = { state.calibration?.step ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        passUntil(60_000) { state.calibration?.failed == true }
        assertEquals(setOf(Direction.UP), state.calibration?.weakSides)
        assertTrue(disk.stored.isEmpty())
    }

    /** Gravada quando os blendshapes decidiam: [axis] é onde começam os 4 números do eixo, [side] o extremo que some (1 = +, 2 = −). */
    private fun openingWithWeakSide(axis: Int, side: Int, body: suspend AppRig.() -> Unit) {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        disk.stored.replaceAll { _, c -> c.copy(values = c.values.toMutableList().also { it[axis + side] = it[axis] }) }
        appTest(disk, body = body)
    }

    @Test
    fun aStoredCalibrationTheIrisCannotUseAsksForANewOne() {
        listOf(4 to 1, 0 to 1, 0 to 2).forEach { (axis, side) ->
            openingWithWeakSide(axis, side) {
                open()
                pass(50_000)
                assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
                assertTrue(uncaught.isEmpty() && events.isEmpty())
                calibrate()
                pass(300)
                assertEquals(GazeAvailability.Available, state.gaze)
            }
        }
    }

    @Test
    fun aStoredCalibrationWeakOnlyBelowIsUsedAndSaidOnce() {
        openingWithWeakSide(axis = 4, side = 2) {
            open()
            assertEquals(GazeAvailability.Available, state.gaze)
            assertEquals(AppScreen.PHRASES, state.screen) // o aviso não tira o olhar da pessoa
            look(Direction.CENTER, 1_000)
            look(Direction.LEFT, 1_600)
            assertEquals("Quero água", state.speaking)
            look(Direction.CENTER, 5_000)
            app.onRotation(90)
            pass(1_000)
            app.onRotation(0)
            pass(15_000)
            assertEquals(1, voice.texts.count { "olhar para baixo está fraco" in it }, "${voice.texts}")
        }
        openingWithWeakSide(axis = 8, side = 2) { // fraco só nos blendshapes, que o app não usa
            open()
            pass(5_000)
            assertEquals(GazeAvailability.Available, state.gaze)
            assertTrue(voice.said.isEmpty())
        }
    }

    @Test
    fun theWarningAboutTheStoredCalibrationDoesNotCutTheNewOne() {
        val disk = FakeDisk()
        appTest(disk) { open(); calibrate(); pass(100) }
        disk.stored.replaceAll { _, c -> c.copy(values = c.values.toMutableList().also { it[6] = it[4] }) }
        disk.delayMillis = 2_000
        appTest(disk) {
            open()
            calibrate()
            assertTrue(voice.texts.none { "guardada" in it }, "${voice.texts}")
        }
    }

    @Test
    fun turningAsksToCalibrateAndTurningBackReusesWithTheSameLandmarker() = appTest {
        open()
        calibrate()
        listOf(UiAction.OpenQuickPanel, UiAction.Pause, UiAction.Resume, UiAction.OpenPace, UiAction.Back).forEach { app.act(it); pass(200) }
        app.onRotation(90)
        pass(700)
        assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
        look(Direction.LEFT, 3_000)
        assertNull(state.speaking) // a calibração de pé não vale deitado
        look(Direction.CENTER, 100)
        disk.stored.clear()
        app.onRotation(0)
        pass(1_500)
        assertEquals(GazeAvailability.Available, state.gaze)
        assertEquals(1, camera.opened)
        assertEquals(1, camera.mostAlive)
    }

    @Test
    fun turningBetweenTwoCalibratedPositionsDropsWhatTheGazeWasDoing() = appTest {
        open()
        calibrate()
        app.onRotation(90)
        pass(700)
        calibrate()
        look(Direction.CENTER, 1_000)
        look(Direction.LEFT, 700)
        assertNotNull(state.progress.direction)
        app.onRotation(0)
        assertNull(state.progress.direction)
        look(Direction.CENTER, 450)
        assertFalse(state.progress.armed) // quadros ainda da posição antiga não armam
        pass(600)
        assertEquals(off(GazeUnavailableReason.CENTER_CHECK), state.gaze) // mexeram no celular: o centro guardado é conferido
        pass(500)
        assertTrue(state.progress.armed)
    }

    @Test
    fun turningDuringTheCalibrationStartsItOver() = appTest {
        open()
        camera.look = { state.calibration?.step ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        pass(8_000)
        app.onRotation(270)
        passUntil(30_000) { state.calibration == null }
        assertEquals(listOf(270), disk.stored.keys.map { it.rotationDegrees })
        assertTrue("O celular girou. Olhe para o meio." in voice.texts)
    }

    @Test
    fun backgroundReleasesTheCameraAndKeepsTheVoiceAndTheBell() = appTest {
        open()
        app.act(UiAction.RingBell)
        app.act(UiAction.SelectItem("agua"))
        pass(100)
        app.onVisible(false)
        pass(250)
        assertEquals(0, camera.alive)
        pass(5_000)
        assertNull(state.speaking) // a fala terminou, não foi cortada
        assertTrue(assertNotNull(voice.said.single().toMillis) - voice.said.single().fromMillis > 800)
        assertTrue(bell.state.value.isActive)
        assertEquals(1, camera.opened)
        repeat(4) { app.onVisible(it % 2 == 0); pass(20) } // entra e sai rápido
        app.onVisible(true)
        pass(1_500)
        assertEquals(1, camera.alive)
        assertEquals(1, camera.mostAlive)
    }

    @Test
    fun leavingDuringTheCalibrationClosesIt() = appTest {
        open()
        app.act(UiAction.StartCalibration)
        pass(3_000)
        app.onVisible(false)
        pass(500)
        assertNull(state.calibration)
        assertEquals(AppScreen.PHRASES, state.screen)
        val said = voice.said.size
        pass(60_000)
        assertEquals(said, voice.said.size)
    }

    // Toque e campainha com cada peça quebrada

    private fun AppRig.touchStillWorks() {
        val rings = bell.rings
        listOf(
            UiAction.OpenQuickPanel to AppScreen.QUICK_PANEL,
            UiAction.Pause to AppScreen.PAUSE,
            UiAction.Resume to AppScreen.PHRASES,
            UiAction.OpenPace to AppScreen.PACE,
            UiAction.Back to AppScreen.PHRASES,
        ).forEachIndexed { i, (action, screen) ->
            app.act(action)
            assertEquals(screen, state.screen)
            app.act(UiAction.RingBell)
            pass(10)
            assertTrue(state.bell.isActive)
            assertEquals(rings + i + 1, bell.rings)
            app.act(UiAction.SilenceBell)
            pass(10)
            assertEquals(BellPhase.SILENCED, state.bell.phase)
        }
        app.act(UiAction.StartCalibration)
        pass(500)
        assertEquals(AppScreen.CALIBRATION, state.screen)
        app.act(UiAction.RingBell)
        assertEquals(rings + 6, bell.rings)
        app.act(UiAction.SilenceBell)
        app.act(UiAction.CancelCalibration)
        assertEquals(AppScreen.PHRASES, state.screen)
        app.act(UiAction.SelectItem("agua"))
        assertEquals("Quero água", state.speaking)
        app.act(UiAction.StopSpeech)
        assertNull(state.speaking)
        pass(100)
        assertTrue(uncaught.isEmpty(), "$uncaught")
    }

    @Test
    fun withoutPermissionTouchWorksAndCalibratingSaysWhy() = appTest {
        open(permission = false)
        assertEquals(off(GazeUnavailableReason.NO_PERMISSION), state.gaze)
        assertEquals(0, camera.opened)
        touchStillWorks()
        app.act(UiAction.StartCalibration)
        pass(100)
        assertTrue(assertNotNull(state.calibration).failed)
        assertTrue(assertNotNull(state.calibration).message.contains("permitir"))
        app.onCameraPermission(true)
        pass(1_500)
        assertEquals(1, camera.opened)
    }

    @Test
    fun cameraAndLandmarkerFailuresBecomeStatesAndRecoverAlone() {
        val failures = listOf<() -> Throwable>(
            { FeatureSourceException(EventCode.CAMERA_ERROR) },
            { FeatureSourceException(EventCode.LANDMARKER_ERROR) },
            { IllegalStateException() },
            { UnsatisfiedLinkError() },
        )
        failures.forEach { failure ->
            appTest {
                camera.broken = failure
                open()
                assertEquals(off(GazeUnavailableReason.CAMERA_ERROR), state.gaze)
                touchStillWorks()
                pass(60_000)
                assertTrue(camera.opened in 5..9, "tentativas espaçadas: ${camera.opened}")
                camera.broken = null
                pass(32_000)
                assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
                assertEquals(1, camera.mostAlive)
            }
        }
    }

    @Test
    fun aCameraThatComesBackMuteAfterFailingIsTurnedOnAgain() {
        val plans = listOf(
            listOf(FakeCamera.Opening.FAILS, FakeCamera.Opening.MUTE),
            listOf(FakeCamera.Opening.FAILS, FakeCamera.Opening.FAILS, FakeCamera.Opening.MUTE),
            listOf(FakeCamera.Opening.GOOD, FakeCamera.Opening.FAILS, FakeCamera.Opening.MUTE, FakeCamera.Opening.MUTE),
        )
        plans.forEach { plan ->
            appTest {
                camera.openings += plan
                open()
                if (plan.first() == FakeCamera.Opening.GOOD) {
                    app.onVisible(false)
                    pass(300)
                    app.onVisible(true)
                }
                val took = passUntil(60_000) { camera.opened == plan.size + 1 && state.gaze == off(GazeUnavailableReason.NOT_CALIBRATED) }
                assertTrue(took < 36_000, "$plan: ${camera.opened} coletas em $took ms, ${state.gaze}")
                assertEquals(1, camera.mostAlive)
            }
        }
    }

    @Test
    fun aBusyCameraAndOneThatGoesMuteAreShownAndRecover() = appTest {
        open()
        calibrate()
        camera.isFailing = true
        pass(300)
        assertEquals(off(GazeUnavailableReason.CAMERA_ERROR), state.gaze)
        camera.isFailing = false
        pass(300)
        assertEquals(GazeAvailability.Available, state.gaze)

        camera.muted = true
        pass(2_700)
        assertEquals(GazeAvailability.Available, state.gaze)
        pass(600)
        assertEquals(off(GazeUnavailableReason.NO_FRAMES), state.gaze)
        touchStillWorks()
        assertEquals(1, camera.opened)
        pass(9_000)
        assertEquals(2, camera.opened) // religou sozinha
        assertEquals(off(GazeUnavailableReason.NO_FRAMES), state.gaze)
        camera.muted = false
        pass(1_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        assertEquals(1, camera.mostAlive)
    }

    @Test
    fun aMissingFaceIsShownAfterASecondAndClearsAtOnce() = appTest {
        open()
        calibrate()
        pass(300)
        camera.face = false
        pass(700)
        assertEquals(GazeAvailability.Available, state.gaze)
        pass(700)
        assertEquals(off(GazeUnavailableReason.NO_FACE), state.gaze)
        camera.face = true
        pass(100)
        assertEquals(GazeAvailability.Available, state.gaze)
    }

    @Test
    fun aSlowOpeningIsNotCalledAFailure() = appTest {
        camera.muted = true
        open()
        pass(6_000)
        assertEquals(GazeAvailability.Starting, state.gaze)
        pass(1_000)
        assertEquals(off(GazeUnavailableReason.NO_FRAMES), state.gaze)
    }

    @Test
    fun withoutVoiceTheTextStandsOutAndCalibrationStillWorks() {
        appTest {
            voice.failure = { IllegalStateException() }
            open()
            touchStillWorks()
            app.act(UiAction.SelectItem("agua"))
            pass(100)
            assertEquals("Quero água", state.highlightText)
            calibrate()
            assertEquals(1, disk.stored.size)
        }
        appTest {
            voice.hangs = true
            open()
            app.act(UiAction.SelectItem("agua"))
            pass(25_000)
            assertEquals("Quero água", state.highlightText)
            assertNull(state.speaking)
            assertNotNull(voice.said.single().toMillis)
            touchStillWorks()
            app.act(UiAction.SelectItem("agua"))
            app.onVisible(false)
            pass(25_000)
            assertNull(state.speaking) // o limite vale também em segundo plano
        }
    }

    @Test
    fun aDiskThatFailsOrHangsDoesNotStopCalibratingChoosingOrTurningBack() {
        val broken = FakeDisk().apply { failure = { IllegalStateException() } }
        val hung = FakeDisk().apply { hangs = true }
        listOf(broken, hung).forEach { disk ->
            appTest(disk) {
                open()
                pass(3_500)
                assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
                calibrate()
                pass(300)
                app.onRotation(90)
                pass(1_000)
                app.onRotation(0)
                pass(1_300)
                assertEquals(GazeAvailability.Available, state.gaze)
                uncaught.clear() // a gravação que falhou parou no tratador
                touchStillWorks()
            }
        }
    }

    @Test
    fun aStoredCalibrationThatWasSlowOrFailedToLoadIsFoundLater() {
        val stored = FakeDisk()
        appTest(stored) { open(); calibrate(); pass(100) }
        listOf<FakeDisk.(Boolean) -> Unit>(
            { bad -> delayMillis = if (bad) 5_000 else 0 },
            { bad -> failure = if (bad) ({ IllegalStateException() }) else null },
        ).forEach { trouble ->
            val disk = FakeDisk().apply { this.stored += stored.stored; trouble(true) }
            appTest(disk) {
                open()
                pass(3_500)
                assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
                disk.trouble(false)
                assertTrue(passUntil(15_000) { state.gaze == GazeAvailability.Available } < 15_000)

                disk.trouble(true)
                app.onRotation(90) // aqui não há nada gravado: as tentativas acabam
                pass(120_000)
                assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
                disk.stored += disk.stored.mapKeys { (key, _) -> key.copy(rotationDegrees = 90) }
                disk.trouble(false)
                pass(60_000)
                assertEquals(off(GazeUnavailableReason.NOT_CALIBRATED), state.gaze)
                app.onVisible(false)
                pass(300)
                app.onVisible(true) // reabrir procura de novo
                pass(1_500)
                assertEquals(GazeAvailability.Available, state.gaze)
            }
        }
    }

    @Test
    fun theBellRingsByGazeOnEveryScreenWhereTheGazeCounts() = appTest {
        open()
        calibrate()
        listOf(null, UiAction.OpenQuickPanel, UiAction.Pause, UiAction.OpenPace).forEachIndexed { i, action ->
            action?.let(app::act)
            look(Direction.CENTER, 1_000)
            look(Direction.UP, 4_500)
            assertEquals(i + 1, bell.rings, "$action")
            app.act(UiAction.SilenceBell)
            look(Direction.CENTER, 500)
            app.act(UiAction.Resume)
        }
    }

    @Test
    fun aBellThatThrowsDoesNotTakeTheVoiceTheGazeOrTheTouchWithIt() {
        val broken = object : BellPort {
            override val state = MutableStateFlow(BellState())
            override val testing = MutableStateFlow(false)
            override fun ring() = error("serviço recusado")
            override fun silence() = error("serviço recusado")
            override fun test() = error("serviço recusado")
        }
        appTest(bellPort = broken) {
            open()
            calibrate()
            app.bellCheck.press()
            listOf(UiAction.RingBell, UiAction.SilenceBell, UiAction.OpenQuickPanel).forEach(app::act)
            assertEquals(AppScreen.QUICK_PANEL, state.screen)
            look(Direction.CENTER, 1_000)
            look(Direction.UP, 4_500) // "Sim" e, segurando, a campainha
            assertEquals("Sim", voice.texts.last())
            app.act(UiAction.Back)
            look(Direction.CENTER, 1_000)
            look(Direction.LEFT, 1_600)
            assertEquals("Quero água", state.speaking)
            assertTrue(EventCode.APP_ERROR in events && uncaught.isEmpty(), "$events $uncaught")
        }
    }

    @Test
    fun askingForTheBellBetweenRepetitionsAlwaysReachesIt() = appTest {
        open()
        calibrate()
        fun waiting() { bell.state.value = BellState(BellPhase.SILENT_WAIT, 1_000L); pass(10) }
        waiting()
        app.act(UiAction.RingBell)
        assertEquals(BellPhase.RINGING, bell.state.value.phase)
        waiting()
        look(Direction.CENTER, 1_000)
        look(Direction.UP, 4_500)
        assertEquals(BellPhase.RINGING, bell.state.value.phase)
    }

    // Voz

    @Test
    fun theSamePhraseAskedAgainIsNotEndedByTheFirstOne() = listOf(false, true).forEach { swallows ->
        appTest {
            voice.swallowsCancel = swallows
            open()
            app.act(UiAction.SelectItem("agua")) // 900 ms
            pass(500)
            app.act(UiAction.SelectItem("agua"))
            pass(700) // a primeira já teria acabado
            assertEquals("Quero água", state.speaking)
            pass(400)
            assertNull(state.speaking)
            assertNull(state.highlightText)
            assertEquals(2, voice.said.size)
        }
    }

    @Test
    fun guidanceNeverTalksOverThePhraseAndTheCenterReminderIsSilentWhileTheBellRings() = appTest {
        open()
        app.act(UiAction.SelectItem("dor-cabeca"))
        app.act(UiAction.StartCalibration)
        pass(6_000)
        val (phrase, guidance) = voice.said
        assertEquals("Estou com dor de cabeça", phrase.text)
        assertTrue(guidance.fromMillis >= assertNotNull(phrase.toMillis))
        assertEquals(1f, phrase.rate)
        assertEquals(1.6f, guidance.rate)
        app.act(UiAction.CancelCalibration)
        calibrate()

        // "Olhe para o meio" sai com o olhar parado de lado, menos com a campainha tocando.
        app.act(UiAction.Pause)
        look(Direction.CENTER, 100)
        bell.ring()
        val before = voice.said.size
        look(Direction.LEFT, 10_000)
        assertEquals(before, voice.said.size)
        bell.silence()
        look(Direction.CENTER, 1_000)
        app.act(UiAction.Resume)
        app.act(UiAction.Pause)
        look(Direction.LEFT, 25_000)
        assertEquals("Olhe para o meio.", voice.texts.last())
        app.act(UiAction.Resume)
        app.act(UiAction.SelectItem("ajuda"))
        pass(100)
        assertEquals(1, voice.attentions)
    }

    @Test
    fun beepsAlsoWaitForThePhrase() = appTest {
        open(permission = false)
        app.act(UiAction.SelectItem("dor-cabeca"))
        app.act(UiAction.StartCalibration) // falha na hora, com bipe
        assertTrue(assertNotNull(state.calibration).failed)
        assertTrue(voice.beeps.isEmpty())
    }

    @Test
    fun aPhraseCutsTheGuidance() = appTest {
        open()
        calibrate() // termina com "Pronto." ainda soando
        app.act(UiAction.SelectItem("agua"))
        pass(3_000)
        assertEquals(listOf("Pronto.", "Quero água"), voice.texts.takeLast(2))
        val (ready, water) = voice.said.takeLast(2)
        assertTrue(assertNotNull(ready.toMillis) <= water.fromMillis)
    }

    // Ajustes

    @Test
    fun savedSettingsApplyButNeverOverATouch() {
        val repo = FakeSettingsRepository()
        appTest(settings = repo) {
            open()
            repo.settings.value = AppSettings(dwellMillis = 1_500)
            pass(10)
            assertEquals(1_500, state.settings.dwellMillis)
            app.act(UiAction.UpdateSettings(AppSettings(dwellMillis = 2_000)))
            pass(10)
            repo.settings.value = AppSettings(dwellMillis = 700)
            pass(10)
            assertEquals(2_000, state.settings.dwellMillis)
            assertEquals(2_000, repo.saved.single().dwellMillis)
        }
    }

    @Test
    fun yesAndNoCanMoveToTheSides() {
        val repo = FakeSettingsRepository()
        appTest(settings = repo) {
            open()
            calibrate()
            app.act(UiAction.UpdateSettings(state.settings.copy(yesNo = YesNoMapping.LEFT_YES)))
            app.act(UiAction.OpenQuickPanel)
            listOf(Direction.LEFT to "Sim", Direction.RIGHT to "Não").forEach { (side, answer) ->
                look(Direction.CENTER, 2_500)
                look(side, 1_600)
                assertEquals(answer, voice.texts.last())
            }
            assertEquals(YesNoMapping.LEFT_YES, repo.saved.single().yesNo)
        }
    }

    /** TK-224, pela ligação de verdade: fechar os olhos (a íris lida desce, um sinal só denuncia) não fala; o "Não" depois, sim. */
    @Test
    fun closingTheEyesSaysNothingAndNoStillWorksAfterwards() = appTest {
        open()
        calibrate()
        app.act(UiAction.OpenQuickPanel)
        for (eyes in listOf(0.02f to 0.9f, 0.3f to 0.6f, 0.1f to 0.05f)) {
            look(Direction.CENTER, 1_500)
            val before = voice.texts.size
            camera.shut = eyes
            look(Direction.DOWN, 5_000)
            camera.shut = null
            assertEquals(before, voice.texts.size, "$eyes: ${voice.texts}")
            look(Direction.CENTER, 1_500)
            look(Direction.DOWN, 1_600)
            assertEquals(listOf("Não"), voice.texts.drop(before), "$eyes")
        }
    }

    // Medição de teste

    /** A medição de um minuto descansando em 0,4 do extremo, no sim ou não. */
    private fun AppRig.restSkewed(): GazeMeasurement {
        app.act(UiAction.OpenQuickPanel)
        app.resetMeasurement()
        camera.skew = 0.4f
        look(Direction.CENTER, 60_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        return app.measurement.value
    }

    /** TK-225, pela ligação de verdade: a pálpebra da calibração, a mais fechada vista e a parte do tempo fechada; zerar apaga tudo. */
    @Test
    fun theMeasurementShowsHowFarTheLidsWent() = appTest {
        open()
        calibrate()
        app.act(UiAction.OpenQuickPanel)
        app.resetMeasurement()
        look(Direction.CENTER, 8_000)
        camera.shut = 0.1f to 0.6f
        look(Direction.DOWN, 4_000)
        camera.shut = null
        look(Direction.CENTER, 8_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        val m = app.measurement.value
        val (open, blink) = assertNotNull(m.openness) to assertNotNull(m.eyeBlink)
        listOf(0.3f to open.center, 0.3f to open.down, 0.1f to open.mostClosed, 0.05f to blink.center, 0.05f to blink.down, 0.6f to blink.mostClosed)
            .forEach { (expected, seen) -> assertEquals(expected, assertNotNull(seen), 0.001f, "$m") }
        assertEquals(0.2f, assertNotNull(m.closedShare), 0.02f, "$m")
        assertEquals(0, m.selections + m.spoken + m.bells, "$m")
        app.resetMeasurement()
        assertEquals(GazeMeasurement(), app.measurement.value)
    }

    /** Sim (CIMA) e depois não (BAIXO), com o mesmo descanso torto entre eles; devolve o que o app falou. */
    private fun AppRig.answerYesThenNo(): List<String> {
        app.act(UiAction.OpenQuickPanel)
        val before = voice.texts.size
        listOf(Direction.UP, Direction.DOWN).forEach { side ->
            camera.skew = 0.4f
            look(Direction.CENTER, 2_500)
            camera.skew = 0f // só o descanso é torto
            look(side, 1_600)
        }
        return voice.texts.drop(before)
    }

    /** TK-082, ligada: o descanso torto é descontado, a medição mostra os dois números e o sim e o não seguem valendo. */
    @Test
    fun skewedRestIsCorrectedShownAndStillAnswers() = appTest {
        open()
        calibrate()
        app.setRestCorrection(true)
        val m = restSkewed()
        assertEquals(0.4f, assertNotNull(m.medianVertical), 0.05f)
        assertTrue(assertNotNull(m.medianVerticalUsed) < 0.36f, "$m")
        assertTrue(assertNotNull(m.centerShareUsed) > 0.9f && assertNotNull(m.centerShare) < 0.1f, "$m")
        assertEquals(0, m.selections, "$m")
        assertEquals(listOf("Sim", "Não"), answerYesThenNo())
    }

    /** O interruptor do teste: desligado por padrão, vale na hora, na mesma calibração, zera a medição só se mudar, e reabrir desliga. */
    @Test
    fun theRestCorrectionStartsOffSwitchesInMemoryAndGoesOffOnReopening() = appTest {
        open()
        calibrate()
        look(Direction.CENTER, 5_000)
        app.act(UiAction.OpenPace)
        pass(1_500)
        assertFalse(app.restCorrection.value)
        app.setRestCorrection(false)
        assertTrue(app.measurement.value.gazeMillis > 0, "não mudou nada: a medição fica")
        val saved = disk.stored.toMap()
        fun assertUncorrected() = restSkewed().let {
            assertEquals(assertNotNull(it.medianVertical), it.medianVerticalUsed)
            assertEquals(it.centerShare, it.centerShareUsed)
        }
        assertUncorrected()
        assertFalse("Não" in answerYesThenNo(), "o defeito de antes: o descanso torto prende o olhar em CIMA")

        look(Direction.CENTER, 1_000)
        app.setRestCorrection(true)
        assertEquals(GazeMeasurement(), app.measurement.value)
        assertEquals(GazeAvailability.Available, state.gaze)
        assertTrue(assertNotNull(restSkewed().centerShareUsed) > 0.9f)

        app.onVisible(false)
        pass(5_000)
        app.onVisible(true)
        pass(1_500)
        assertTrue(app.restCorrection.value, "ida e volta no meio do teste não troca")
        app.onReopened()
        assertFalse(app.restCorrection.value)
        assertEquals(GazeMeasurement(), app.measurement.value)
        assertUncorrected()
        assertEquals(saved, disk.stored.toMap(), "nada disto é gravado")
    }

    /** Trocar antes de haver calibração vale para a que vier. */
    @Test
    fun theRestCorrectionChosenBeforeCalibratingApplies() = appTest {
        open()
        app.setRestCorrection(true)
        calibrate()
        assertTrue(assertNotNull(restSkewed().centerShareUsed) > 0.9f)
    }

    @Test
    fun theMeasurementTakesOneScreenAtATimeAndReadingItAddsNothing() = appTest {
        open()
        calibrate()
        listOf<UiAction?>(null, UiAction.OpenQuickPanel).forEach { screen ->
            app.act(UiAction.OpenPace)
            pass(3_000)
            app.resetMeasurement()
            pass(3_000)
            assertEquals(0, app.measurement.value.gazeMillis) // nos Ajustes não conta
            app.act(UiAction.Back)
            screen?.let(app::act)
            look(Direction.CENTER, 120_000)
            app.act(UiAction.OpenPace)
            pass(1_500)
            val read = app.measurement.value
            assertTrue(read.gazeMillis in 119_000..120_500, "$read")
            assertEquals(0, read.selections + read.spoken + read.bells)
            look(Direction.LEFT, 5_000)
            assertEquals(read, app.measurement.value)
            look(Direction.CENTER, 100)
        }
    }

    @Test
    fun theMeasurementCountsOnlyWhatTheGazeDidAndResets() = appTest {
        open()
        calibrate()
        app.resetMeasurement()
        app.act(UiAction.SelectItem("agua")) // toque não conta
        look(Direction.CENTER, 10_000)
        look(Direction.LEFT, 1_600)
        look(Direction.CENTER, 8_000)
        look(Direction.UP, 4_500)
        app.act(UiAction.SilenceBell)
        look(Direction.CENTER, 100)
        app.act(UiAction.OpenPace)
        pass(5_000)
        val m = app.measurement.value
        assertEquals(2, m.spoken) // "Água" e, no caminho para a campainha, a frase de cima
        assertEquals(1, m.bells)
        assertEquals(3, m.selections, "$m") // as duas e o Painel rápido
        assertTrue(m.gazeMillis in 23_000..24_500, "$m")
        assertTrue(assertNotNull(m.medianVertical) < 0.1f && assertNotNull(m.medianHorizontal) < 0.1f, "$m")
        assertTrue(assertNotNull(m.centerShare) in 0.75f..0.85f, "$m")
        assertTrue(assertNotNull(m.fps) in 29f..31f, "$m")
        app.resetMeasurement()
        assertEquals(GazeMeasurement(), app.measurement.value)
        assertFalse(state.bell.isActive)
    }
}
