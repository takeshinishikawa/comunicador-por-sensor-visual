package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.testing.FakePhraseRepository
import io.github.takeshinishikawa.comunicador.core.testing.FakeSettingsRepository
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.data.DefaultPhrases
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O modo só vertical com as peças de verdade: câmera → roteiro → trava → estimador → sessão → voz, campainha e disco (TK-240). */
class VerticalWiringTest {
    private val uncalibrated = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)
    private val vertical = AppSettings(directionMode = DirectionMode.TWO_VERTICAL)
    private val sideways = setOf(Direction.LEFT, Direction.RIGHT)

    private fun AppRig.choose(mode: DirectionMode) {
        app.act(UiAction.UpdateSettings(state.settings.copy(directionMode = mode)))
        pass(300)
    }

    private fun AppRig.calm() = assertTrue(uncaught.isEmpty() && events.isEmpty(), "$events $uncaught")

    /** Passa pelo meio e olha para [side] até algo mudar. */
    private fun AppRig.pick(side: Direction, millis: Long = 1_600) {
        look(Direction.CENTER, 900)
        look(side, millis)
    }

    private fun AppRig.sideOf(id: String): Direction = state.regions.single { r -> r.items.any { it.id == id } }.direction

    /** A pessoa não move os olhos para os lados: a calibração de quatro lados falha só por eles. */
    private fun AppRig.failOnTheSides() {
        camera.look = { state.calibration?.step?.takeIf { it !in sideways } ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        passUntil(90_000) { state.calibration?.failed == true }
        assertEquals(sideways, state.calibration?.weakSides)
    }

    private fun AppRig.answersUpAndDown() {
        camera.look = { Direction.CENTER }
        pass(3_000)
        assertEquals(GazeAvailability.Available, state.gaze)
        app.act(UiAction.OpenQuickPanel)
        pick(Direction.UP)
        assertEquals("Sim", state.speaking)
        pick(Direction.CENTER, 1_500)
        pick(Direction.DOWN)
        assertEquals("Não", state.speaking)
        look(Direction.CENTER, 2_000)
        app.act(UiAction.Back)
    }

    /** O dia inteiro de quem só tem cima e baixo, sem um toque depois de calibrar. */
    @Test
    fun everythingIsReachedLookingOnlyUpAndDown() = appTest(settings = FakeSettingsRepository(vertical), phrases = FakePhraseRepository(DefaultPhrases.TREE)) {
        open()
        assertEquals(uncalibrated, state.gaze)
        val asked = mutableSetOf<Direction>()
        camera.look = { (state.calibration?.step ?: Direction.CENTER).also { asked += it } }
        app.act(UiAction.StartCalibration)
        assertTrue(passUntil(60_000) { state.calibration == null } < 12_000)
        assertEquals(setOf(Direction.CENTER, Direction.UP, Direction.DOWN), asked)
        assertTrue(voice.texts.none { "esquerda" in it || "direita" in it }, "${voice.texts}")
        look(Direction.CENTER, 1_000)

        // Uma frase.
        for (id in listOf("desconforto", "desconforto-sede")) {
            var looks = 0
            while (state.speaking == null && state.regions.any { r -> r.items.any { it.id == id } }) {
                pick(sideOf(id))
                assertTrue(++looks <= 8, "$id ${state.regions}")
            }
        }
        assertEquals("Estou com sede.", state.speaking)
        look(Direction.CENTER, 3_000)

        // CIMA sustentado abre o painel; solto antes da campainha.
        look(Direction.UP, 2_500)
        assertEquals(AppScreen.QUICK_PANEL, state.screen)
        assertEquals(0, bell.rings)
        pick(Direction.UP)
        assertEquals("Sim", state.speaking)
        look(Direction.CENTER, 1_500)
        pick(Direction.DOWN)
        assertEquals("Não", state.speaking)

        // Sai sozinho.
        look(Direction.CENTER, 14_000)
        assertEquals(AppScreen.QUICK_PANEL, state.screen)
        look(Direction.CENTER, 3_000)
        assertEquals(AppScreen.PHRASES, state.screen)

        // Pausa pela lista, e volta com duas olhadas.
        var looks = 0
        while (state.screen == AppScreen.PHRASES) {
            pick(sideOf("@pausa"))
            assertTrue(++looks <= 5)
        }
        assertEquals(AppScreen.PAUSE, state.screen)
        look(Direction.CENTER, 20_000)
        assertEquals(AppScreen.PAUSE, state.screen)
        val beeps = voice.beeps.size
        pick(Direction.DOWN, 2_000)
        assertEquals(AppScreen.PAUSE to 0.5f, state.screen to state.progress.fraction)
        assertTrue(voice.beeps.size > beeps, "a primeira olhada dá sinal sonoro")
        pick(Direction.DOWN, 2_000)
        assertEquals(AppScreen.PHRASES, state.screen)
        calm()
    }

    @Test
    fun theBellRingsByGazeOnEveryScreenOfTheMode() = appTest(settings = FakeSettingsRepository(vertical)) {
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
        calm()
    }

    /** O celular sai do lugar e volta torto: quem só tem cima e baixo refaz o centro sem mãos, e continua sem lados. */
    @Test
    fun aMovedPhoneComesBackWithoutHands() = appTest(settings = FakeSettingsRepository(vertical)) {
        open()
        calibrate()
        look(Direction.CENTER, 2_000)
        for (place in listOf(Place(side = 12f, reads = Direction.RIGHT), Place(height = 11f, reads = Direction.UP))) {
            camera.place = place
            look(Direction.CENTER, 2_000)
            assertEquals(GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE), state.gaze)
            val phrases = voice.phrases.size
            follow()
            assertTrue(passUntil(60_000) { state.gaze == GazeAvailability.Available } < 30_000, "$place")
            assertEquals(phrases, voice.phrases.size)
            answersUpAndDown()
        }
        assertEquals(0, bell.rings)
        calm()
    }

    /** Ligar com a completa guardada: vale na hora, sem medir nem gravar, e desligar a traz de volta inteira. */
    @Test
    fun turningItOnUsesTheFullCalibrationAndKeepsItOnTheDisk() {
        val disk = FakeDisk()
        appTest(disk) {
            open()
            calibrate()
            look(Direction.CENTER, 1_000)
            val full = disk.stored.values.single()
            app.act(UiAction.OpenPace)
            choose(DirectionMode.TWO_VERTICAL)
            app.act(UiAction.Back)
            answersUpAndDown()
            look(Direction.LEFT, 4_000) // o lado não existe mais: nada enche nem escolhe
            assertNull(state.progress.direction)
            assertEquals(full, disk.stored.values.single())
            choose(DirectionMode.THREE)
            look(Direction.CENTER, 3_000)
            look(Direction.LEFT, 1_600)
            assertEquals("Quero água", state.speaking)
            assertEquals(full, disk.stored.values.single())
            choose(DirectionMode.TWO_VERTICAL)
            calm()
        }
        appTest(disk, settings = FakeSettingsRepository(vertical)) { // e na próxima abertura
            open()
            answersUpAndDown()
            assertEquals(1, disk.stored.size)
            calm()
        }
    }

    /** A só vertical não serve para três lados, e a completa com BAIXO fraco não serve para o modo: o convite de sempre, em todo caminho. */
    @Test
    fun aCalibrationThatDoesNotFitTheModeIsAskedForAgain() {
        val onlyVertical = FakeDisk()
        appTest(onlyVertical, settings = FakeSettingsRepository(vertical)) {
            open()
            calibrate()
            pass(300)
            assertEquals(GazeAvailability.Available, state.gaze)
            choose(DirectionMode.THREE)
            assertEquals(uncalibrated, state.gaze)
            assertEquals(InviteKind.CALIBRATE, inviteFor(state, cameraBlocked = false))
            choose(DirectionMode.TWO_VERTICAL)
            answersUpAndDown()
        }
        appTest(onlyVertical) { // abriu em três lados, e girou, e voltou do segundo plano
            open()
            pass(50_000)
            assertEquals(uncalibrated, state.gaze)
            app.onRotation(90)
            pass(1_500)
            app.onRotation(0)
            pass(1_500)
            assertEquals(uncalibrated, state.gaze)
            app.onVisible(false)
            pass(500)
            app.onVisible(true)
            pass(2_000)
            assertEquals(uncalibrated, state.gaze)
            assertTrue(voice.said.isEmpty(), "${voice.texts}")
            calibrate()
            pass(300)
            assertEquals(GazeAvailability.Available, state.gaze)
            calm()
        }
        val weakDown = FakeDisk()
        appTest(weakDown) { open(); calibrate(); pass(100) }
        weakDown.stored.replaceAll { _, c -> c.copy(values = c.values.toMutableList().also { it[6] = it[4] }) }
        appTest(weakDown, settings = FakeSettingsRepository(vertical)) {
            open()
            pass(5_000)
            assertEquals(uncalibrated, state.gaze)
            assertTrue(voice.said.isEmpty(), "o aviso de BAIXO fraco é de quem a usa: ${voice.texts}")
            choose(DirectionMode.THREE)
            pass(2_000)
            assertEquals(GazeAvailability.Available, state.gaze)
        }
    }

    /** O giro usa a calibração de cada posição como o modo a lê, e o de volta também. */
    @Test
    fun turningKeepsTheMode() = appTest(settings = FakeSettingsRepository(vertical)) {
        open()
        calibrate()
        app.onRotation(90)
        pass(1_500)
        assertEquals(uncalibrated, state.gaze)
        camera.look = { state.calibration?.step ?: Direction.CENTER }
        app.act(UiAction.StartCalibration)
        pass(3_000)
        app.onRotation(0) // no meio da coleta: recomeça, no modo
        assertTrue(passUntil(60_000) { state.calibration == null } < 15_000)
        assertTrue(voice.texts.none { "esquerda" in it || "direita" in it })
        answersUpAndDown()
        calm()
    }

    /** A oferta: falhou só pelos lados, quem cuida toca, e o que já foi medido vale e fica guardado. */
    @Test
    fun theOfferUsesWhatWasJustMeasured() {
        val disk = FakeDisk()
        val settings = FakeSettingsRepository()
        appTest(disk, settings = settings) {
            open()
            failOnTheSides()
            assertTrue(disk.stored.isEmpty())
            pass(5_000)
            assertEquals(DirectionMode.THREE, state.settings.directionMode, "nada liga sozinho")
            val said = voice.texts.size
            choose(DirectionMode.TWO_VERTICAL)
            assertEquals(AppScreen.PHRASES to null, state.screen to state.calibration)
            answersUpAndDown()
            assertTrue(voice.texts.drop(said).none { "calibrar" in it })
            assertEquals(1, disk.stored.size)
            calm()
        }
        appTest(disk, settings = FakeSettingsRepository(settings.saved.last())) {
            open()
            answersUpAndDown()
        }
    }

    /** Idem com o disco das calibrações travado: a busca que não acaba não pode apagar a que acabou de ser medida. */
    @Test
    fun theOfferWorksWithTheDiskStuck() {
        val disk = FakeDisk().apply { hangs = true }
        appTest(disk) {
            open()
            failOnTheSides()
            choose(DirectionMode.TWO_VERTICAL)
            pass(10_000)
            answersUpAndDown()
        }
    }

    /** Sem câmera, a calibração nem começa; com ela de volta, refazer e tentar de novo são no modo certo. */
    @Test
    fun tryingAgainAfterAFailureWithoutCollectingUsesTheMode() {
        for (again in listOf(UiAction.StartCalibration, UiAction.RedoTarget(Direction.UP))) appTest(settings = FakeSettingsRepository(vertical)) {
            open(permission = false)
            app.act(UiAction.StartCalibration)
            pass(3_000)
            assertEquals(true, state.calibration?.failed)
            app.onCameraPermission(true)
            pass(1_500)
            camera.look = { state.calibration?.step ?: Direction.CENTER }
            app.act(again)
            assertTrue(passUntil(60_000) { state.calibration == null } < 12_000, "$again")
            assertTrue(voice.texts.none { "esquerda" in it || "direita" in it }, "$again ${voice.texts}")
            answersUpAndDown()
        }
    }

    /** O ajuste chega do disco com a coleta de quatro lados em curso: ela recomeça no modo da pessoa. */
    @Test
    fun aSlowSettingsDiskDoesNotAskForTheSides() {
        val settings = FakeSettingsRepository()
        appTest(settings = settings) {
            open()
            camera.look = { state.calibration?.step ?: Direction.CENTER }
            app.act(UiAction.StartCalibration)
            pass(3_000)
            assertNotNull(state.calibration)
            settings.settings.value = vertical
            assertTrue(passUntil(60_000) { state.calibration == null } < 12_000)
            assertTrue(voice.texts.none { "esquerda" in it || "direita" in it })
            answersUpAndDown()
            calm()
        }
    }

    /** Uma cópia com o outro modo: nada muda antes de confirmar, e depois a calibração que não serve é pedida de novo. */
    @Test
    fun restoringACopyWithTheOtherModeAsksForTheCalibrationThatIsMissing() {
        val files = FakeCopyFiles()
        appTest(files = files, phrases = FakePhraseRepository(DefaultPhrases.TREE)) { open(); app.copy.saveTo("copia"); pass(500) }
        appTest(files = files, settings = FakeSettingsRepository(vertical), phrases = FakePhraseRepository(DefaultPhrases.TREE)) {
            open()
            calibrate()
            pass(300)
            app.copy.openFrom("copia")
            pass(500)
            assertEquals(DirectionMode.THREE, app.copy.ui.value.summary?.settings?.directionMode)
            assertEquals(DirectionMode.TWO_VERTICAL to GazeAvailability.Available, state.settings.directionMode to state.gaze)
            app.copy.confirm()
            pass(500)
            assertEquals(DirectionMode.THREE to uncalibrated, state.settings.directionMode to state.gaze)
            app.act(UiAction.Back)
            assertEquals(InviteKind.CALIBRATE, inviteFor(state, cameraBlocked = false))
            calm()
        }
    }
}
