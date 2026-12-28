package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.Direction.CENTER
import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UNKNOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TalkSessionTest {
    private fun speak(text: String) = AppEffect.Speak(text)
    private fun SessionDriver.itemIds() = state.regions.flatMap { it.items }.map { it.id }

    // Frases

    @Test
    fun gazeChoosesAGroupAndThenSpeaksReturningToTheRoot() {
        val d = SessionDriver()
        d.center()
        assertEquals(listOf(SELECTED), d.look(RIGHT, 1_050))
        assertEquals(listOf("C"), d.state.breadcrumb)
        d.center()
        assertEquals(listOf<AppEffect>(AppEffect.Speak("fala c3", alertCaregiver = true)), d.look(UP, 1_050))
        assertEquals("fala c3", d.state.speaking)
        assertEquals(emptyList(), d.state.breadcrumb)
    }

    @Test
    fun callingForHelpSpeaksAndRingsTheBellByGazeAndByTouch() {
        val help = PhraseNode("ajuda", "Chamar ajuda", "Venha aqui.", alertCaregiver = true, ringsBell = true)
        val tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(PhraseNode("a", "A", "Fala A"), help)))
        // Sem o som curto: a campainha já chama, e os dois juntos cobririam a frase.
        val expected = listOf(AppEffect.Speak("Venha aqui."), AppEffect.RingBell)
        assertEquals(expected, SessionDriver(tree = tree).touch(UiAction.SelectItem("ajuda")))
        val d = SessionDriver(tree = tree)
        d.center()
        assertEquals(expected, d.look(RIGHT, 1_050))
    }

    @Test
    fun holdingTheSameSideDoesNotChooseTwice() {
        val d = SessionDriver()
        d.center()
        assertEquals(listOf(SELECTED), d.look(RIGHT, 3_900))
    }

    @Test
    fun downGoesBackAndDoesNothingAtTheRoot() {
        val d = SessionDriver()
        d.center()
        assertEquals(emptyList(), d.look(DOWN, 5_000))
        d.look(RIGHT, 1_050)
        d.center()
        assertEquals(listOf(SELECTED), d.look(DOWN, 1_050))
        assertEquals(emptyList(), d.state.breadcrumb)
    }

    // Permanência e tempo do olhar

    @Test
    fun shortBlinkKeepsTheDwellAndLongLossClearsIt() {
        val short = SessionDriver()
        short.center()
        short.look(RIGHT, 700)
        val before = short.state.progress
        short.look(UNKNOWN, 490)
        assertEquals(before, short.state.progress, "a piscada não soma nem tira")
        assertEquals(listOf(SELECTED), short.look(RIGHT, 400))

        val long = SessionDriver()
        long.center()
        long.look(RIGHT, 700)
        long.look(UNKNOWN, 560)
        assertEquals(SelectionProgress(), long.state.progress)
        assertEquals(emptyList(), long.look(RIGHT, 3_900), "rosto recuperado: precisa do centro")
    }

    @Test
    fun framesThatStopDoNotAdvanceTheDwell() {
        val d = SessionDriver()
        d.center()
        d.look(RIGHT, 900)
        assertEquals(emptyList(), d.ticks(400))
        assertTrue(d.state.progress.fraction in 0.8f..0.95f)
        assertEquals(emptyList(), d.ticks(5_000))
        assertEquals(SelectionProgress(), d.state.progress, "a tela não fica com o lado meio cheio")
        d.frameNanos += 5_000_000_000L
        assertEquals(emptyList(), d.look(RIGHT, 2_000))
    }

    @Test
    fun aGapBetweenFramesIsNotDwellTime() {
        val d = SessionDriver()
        d.center()
        d.look(RIGHT, 700)
        d.frameNanos += 400_000_000L
        assertEquals(emptyList(), d.look(RIGHT, 200))
        assertEquals(listOf(SELECTED), d.look(RIGHT, 200))
    }

    @Test
    fun timestampGoingBackStartsOver() {
        val d = SessionDriver()
        d.center()
        d.look(RIGHT, 900)
        d.frameNanos -= 600_000_000L
        assertEquals(emptyList(), d.look(RIGHT, 2_000))
        d.center()
        assertEquals(listOf(SELECTED), d.look(RIGHT, 1_050))
    }

    // Toque

    @Test
    fun touchActsAtOnceAndCancelsTheDwell() {
        val d = SessionDriver()
        d.center()
        d.look(RIGHT, 950)
        assertEquals(listOf<AppEffect>(speak("fala a")), d.touch(UiAction.SelectItem("a")))
        assertEquals(SelectionProgress(), d.state.progress)
        d.finishSpeech()
        assertEquals(emptyList(), d.look(RIGHT, 3_900))
    }

    @Test
    fun touchBeatsTheBellGesture() {
        val d = SessionDriver()
        d.touch(UiAction.Pause)
        d.center()
        d.look(UP, 2_600)
        d.touch(UiAction.OpenPace)
        assertNull(d.state.bellHold)
        assertFalse(AppEffect.RingBell in d.look(UP, 3_900))
    }

    @Test
    fun touchAndBellWorkInEveryStateWithoutGaze() {
        val states: List<SessionDriver.() -> Unit> = listOf(
            {}, { touch(UiAction.OpenQuickPanel) }, { touch(UiAction.Pause) }, { touch(UiAction.OpenPace) },
            { session.onCalibration(CalibrationUi(CENTER, "")) },
            { session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.CAMERA_ERROR)) },
            { touch(UiAction.UpdateSettings(AppSettings(accessMode = AccessMode.TOUCH_ONLY))) },
            { touch(UiAction.SelectItem("a")) },
        )
        for (prepare in states) {
            val d = SessionDriver(available = false).apply(prepare)
            assertEquals(listOf<AppEffect>(AppEffect.RingBell), d.touch(UiAction.RingBell))
            assertEquals(listOf<AppEffect>(AppEffect.SilenceBell), d.touch(UiAction.SilenceBell))
            assertTrue(speak("fala c1") in d.touch(UiAction.SelectItem("c1")))
        }
    }

    @Test
    fun fixedItemsAndRegionsAnswerToTouch() {
        val d = SessionDriver()
        d.touch(UiAction.SelectItem("c"))
        assertEquals(listOf("C"), d.state.breadcrumb)
        d.touch(UiAction.SelectItem(DirectionNavigator.ITEM_BACK))
        assertEquals(emptyList(), d.state.breadcrumb)
        d.touch(UiAction.SelectRegion(LEFT))
        assertEquals(listOf("a", "b"), d.itemIds().take(2))
        d.touch(UiAction.OpenQuickPanel)
        assertEquals(listOf<AppEffect>(speak("Não")), d.touch(UiAction.SelectItem(TalkSession.ITEM_NO)))
        d.touch(UiAction.SelectItem(TalkSession.ITEM_PAUSE))
        assertEquals(AppScreen.PAUSE, d.state.screen)
        d.touch(UiAction.SelectItem(TalkSession.ITEM_RESUME))
        assertEquals(AppScreen.PHRASES, d.state.screen)
        assertEquals(listOf("a", "b"), d.itemIds().take(2), "painel e pausa não perdem o nível")
        assertEquals(emptyList(), d.touch(UiAction.SelectItem("não existe")))
    }

    /** O toque vale para o nível em que o item aparecia: nunca um grupo dentro dele mesmo ou do vizinho. */
    @Test
    fun touchingAGroupTwiceOrJustAfterTheGazeOpenedAnotherOpensItOnce() {
        val twice = SessionDriver()
        twice.touch(UiAction.SelectItem("c"))
        twice.touch(UiAction.SelectItem("c"))
        assertEquals(listOf("C"), twice.state.breadcrumb)
        assertEquals(listOf("c1", "c2", "c3", DirectionNavigator.ITEM_BACK), twice.itemIds())
        twice.touch(UiAction.Back)
        assertEquals(listOf("a", "b", "c", "d"), twice.itemIds())

        val late = SessionDriver()
        late.center()
        late.look(UP, 1_050)
        assertEquals(listOf("D"), late.state.breadcrumb)
        late.touch(UiAction.SelectItem("c"))
        assertEquals(listOf("C"), late.state.breadcrumb)
        late.touch(UiAction.Back)
        assertEquals(listOf("a", "b", "c", "d"), late.itemIds())
    }

    // Painel rápido

    @Test
    fun quickPanelAnswersByGazeAndStaysOpen() {
        val d = SessionDriver()
        d.touch(UiAction.OpenQuickPanel)
        d.center()
        assertEquals(listOf<AppEffect>(speak("Sim")), d.look(UP, 1_050))
        d.finishSpeech()
        d.center()
        assertEquals(listOf<AppEffect>(speak("Não")), d.look(DOWN, 1_050))
        d.finishSpeech()
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.center()
        d.look(LEFT, 1_050)
        assertEquals(AppScreen.PHRASES, d.state.screen)
    }

    @Test
    fun quickPanelFollowsTheMapping() {
        val d = SessionDriver(AppSettings(yesNo = YesNoMapping.LEFT_YES))
        d.touch(UiAction.OpenQuickPanel)
        assertEquals("Sim", d.state.regions.single { it.direction == LEFT }.title)
        d.center()
        assertEquals(listOf<AppEffect>(speak("Sim")), d.look(LEFT, 1_050))
    }

    // Pausa

    @Test
    fun pauseOnlyResumesWithALongerDwell() {
        for ((dwell, resume) in listOf(400L to 1_500L, 1_000L to 1_500L, 2_000L to 3_000L)) {
            val d = SessionDriver(AppSettings(dwellMillis = dwell))
            d.touch(UiAction.Pause)
            d.center()
            for (side in listOf(LEFT, DOWN)) assertEquals(emptyList(), d.look(side, 3_900) + d.center())
            val millis = assertNotNull(d.millisUntil(RIGHT) { it == SELECTED })
            assertTrue(millis in resume..resume + 34, "dwell $dwell: retomou em $millis")
            assertEquals(AppScreen.PHRASES, d.state.screen)
        }
    }

    // Fala

    @Test
    fun gazeCannotReplaceASpeechAndNeedsTheCenterAfterIt() {
        val d = SessionDriver()
        d.touch(UiAction.SelectItem("a"))
        d.center()
        assertEquals(emptyList(), d.look(RIGHT, 5_000))
        assertEquals(SelectionProgress(), d.state.progress)
        d.finishSpeech()
        assertNull(d.state.speaking)
        assertEquals(emptyList(), d.look(RIGHT, 3_900), "o olhar que acompanhou a fala não vira escolha")
        d.center()
        assertEquals(listOf(SELECTED), d.look(RIGHT, 1_050))
    }

    @Test
    fun touchReplacesTheSpeechAndOldNewsIsIgnored() {
        val d = SessionDriver()
        d.touch(UiAction.SelectItem("a"))
        d.touch(UiAction.SelectItem("b"))
        d.session.onSpeech(SpeechUpdate.Finished("fala a"))
        d.session.onSpeech(SpeechUpdate.Failed("fala a"))
        assertEquals("fala b", d.state.speaking)
        assertNull(d.state.highlightText)
        assertEquals(listOf<AppEffect>(AppEffect.StopSpeech), d.touch(UiAction.StopSpeech))
        assertNull(d.state.speaking)
    }

    @Test
    fun failedSpeechShowsTheTextUntilTheNextTouchOrSpeech() {
        val d = SessionDriver()
        d.touch(UiAction.SelectItem("a"))
        d.session.onSpeech(SpeechUpdate.Failed("fala a"))
        assertEquals("fala a", d.state.highlightText)
        d.touch(UiAction.SilenceBell)
        assertEquals("fala a", d.state.highlightText)
        d.touch(UiAction.Back)
        assertNull(d.state.highlightText)
    }

    @Test
    fun slowSpeechIsNotCutAndSpeechWithoutNewsIsAbandoned() {
        val text = "x".repeat(150)
        val tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(PhraseNode("longa", "Longa", text))))
        val slow = SessionDriver(AppSettings(speechRate = 0.5f), tree)
        slow.touch(UiAction.SelectItem("longa"))
        slow.ticks(1_500)
        slow.session.onSpeech(SpeechUpdate.Started(text))
        assertEquals(emptyList(), slow.ticks(150 * 80 * 2 * 2)) // ~80 ms por letra, a meia velocidade, e o dobro disso

        val stuck = SessionDriver(tree = tree)
        stuck.center()
        assertEquals(listOf<AppEffect>(speak(text)), stuck.look(LEFT, 1_050)) // pedida pelo olhar: só o tick conhece a hora
        assertEquals(listOf<AppEffect>(AppEffect.StopSpeech), stuck.ticks(TalkSession.speechLimitMillis(text, 1f) + 300))
        assertNull(stuck.state.speaking)
        assertEquals(text, stuck.state.highlightText)
        stuck.frameNanos += 60_000_000_000L
        stuck.center()
        assertEquals(1, stuck.look(LEFT, 1_050).size, "o olhar volta a valer")
    }

    // Centro que não vem

    @Test
    fun asksForTheCenterThreeTimesThenSlowlyAndNeverStops() {
        val d = SessionDriver()
        assertEquals(emptyList(), d.look(LEFT, 3_900))
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 19_000))
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 2_000))
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 130_000), "o 3º, e depois espaça")
        assertEquals(List(10) { LOOK_AT_CENTER }, d.look(LEFT, 1_200_000), "1 a cada 2 min, sem fim")
        assertEquals(listOf<AppEffect>(speak("fala a")), d.touch(UiAction.SelectItem("a")))
        d.finishSpeech()
        d.center()
        d.look(LEFT, 1_050)
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 10_000), "armou: volta a contar")
    }

    @Test
    fun asksAgainAtTheNormalPaceWhenTheFaceReturnsTheCalibrationEndsOrTheScreenChanges() {
        val news: List<SessionDriver.() -> Unit> = listOf(
            {
                session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE))
                session.onGazeAvailability(GazeAvailability.Available)
            },
            { session.onCalibration(CalibrationUi(UP, "")); session.onCalibration(null) },
            { touch(UiAction.OpenPace) },
        )
        for ((i, happen) in news.withIndex()) {
            val d = SessionDriver()
            assertEquals(3, d.look(LEFT, 70_000).size)
            d.happen()
            assertEquals(3, d.look(LEFT, 50_000).size, "caso $i")
            assertEquals(1, d.look(LEFT, 120_000).size, "caso $i: e volta a espaçar")
        }
    }

    /** Quem parou o olhar para conferir o centro cuida do intervalo entre pedidos; daqui a suspeita sai de novo em 4 s, não em 20. */
    @Test
    fun aGazeThatCameBackAndStillDoesNotArmIsSuspectAgainInFourSeconds() {
        val d = SessionDriver()
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 4_100))
        d.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK))
        d.session.onGazeAvailability(GazeAvailability.Available)
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 4_100))
    }

    @Test
    fun asksForTheCenterRarelyInPauseAndNeverInTouchOnly() {
        val d = SessionDriver()
        d.touch(UiAction.Pause)
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 290_000))
        assertEquals(listOf(LOOK_AT_CENTER), d.look(LEFT, 30_000))
        d.touch(UiAction.UpdateSettings(AppSettings(accessMode = AccessMode.TOUCH_ONLY)))
        d.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY))
        assertEquals(emptyList(), d.look(LEFT, 60_000))
    }

    // Calibração, ajustes e o resto

    @Test
    fun calibrationTakesTheScreenAndGivesItBack() {
        val d = SessionDriver()
        assertEquals(listOf<AppEffect>(AppEffect.StartCalibration), d.touch(UiAction.StartCalibration))
        val ui = CalibrationUi(UP, "Olhe para cima", weakSides = setOf(UP))
        d.session.onCalibration(ui)
        assertEquals(AppScreen.CALIBRATION, d.state.screen)
        assertEquals(ui, d.state.calibration)
        assertEquals(listOf<AppEffect>(AppEffect.RedoTarget(UP)), d.touch(UiAction.RedoTarget(UP)))
        d.session.onCalibration(null)
        assertEquals(AppScreen.PHRASES, d.state.screen)
        d.session.onCalibration(ui)
        assertEquals(listOf<AppEffect>(AppEffect.CancelCalibration), d.touch(UiAction.CancelCalibration))
        assertEquals(AppScreen.PHRASES, d.state.screen)
        assertNull(d.state.calibration)
        d.session.onCalibration(ui)
        assertEquals(listOf<AppEffect>(AppEffect.CancelCalibration), d.touch(UiAction.Pause), "sair da tela não deixa a coleta correndo")
        d.session.onCalibration(null)
        assertEquals(AppScreen.PAUSE, d.state.screen)
    }

    @Test
    fun settingsApplyAtOnceAndAreSavedOnlyWhenTouched() {
        val d = SessionDriver()
        val fast = AppSettings(dwellMillis = 600)
        assertEquals(listOf<AppEffect>(AppEffect.SaveSettings(fast)), d.touch(UiAction.UpdateSettings(fast)))
        d.center()
        assertEquals(listOf(SELECTED), d.look(RIGHT, 640))
        assertEquals(emptyList(), d.session.onSettings(AppSettings(dwellMillis = 2_000)))
        assertEquals(2_000L, d.state.settings.dwellMillis)
    }

    @Test
    fun losingAndRecoveringTheGazeNeedsTheCenter() {
        val d = SessionDriver()
        d.center()
        d.look(RIGHT, 950)
        d.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE))
        assertEquals(SelectionProgress(), d.state.progress)
        d.session.onGazeAvailability(GazeAvailability.Available)
        assertEquals(emptyList(), d.look(RIGHT, 3_000))
    }

    @Test
    fun newPhrasesGoBackToTheRoot() {
        val d = SessionDriver()
        d.touch(UiAction.SelectItem("c"))
        d.session.onPhrases(PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(leaf("z")))))
        assertEquals(emptyList(), d.state.breadcrumb)
        assertEquals("z", d.state.regions.single().items.single().id)
    }

    @Test
    fun returnedEffectsAreNotChangedByTheNextInput() {
        val d = SessionDriver()
        val nothing = d.session.onGaze(GazeSample(1L, Direction.CENTER, 1f))
        d.touch(UiAction.RingBell)
        assertEquals(emptyList(), nothing)
    }
}
