package io.github.takeshinishikawa.comunicador.ui.screens

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Draft
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorItem
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseForm
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.unavailableText
import org.robolectric.annotation.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** O que cada tela mostra e devolve. A disposição está em [LayoutTest]. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w1000dp-h1000dp-xhdpi")
class ComunicadorScreenTest : UiHostTest() {
    private var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
    private var position by mutableStateOf<PositionUi?>(null)
    private val actions = mutableListOf<UiAction>()

    private val phrases = AppUiState(
        screen = AppScreen.PHRASES,
        regions = listOf(
            Region(Direction.LEFT, "Corpo", listOf(RegionItem("dor", "Dor"), RegionItem("frio", "Frio"))),
            Region(Direction.RIGHT, "", listOf(RegionItem("agua", "Água"))),
            Region(Direction.UP, "Pessoas", listOf(RegionItem("errado", "Algo errado"), RegionItem("medo", "Medo"))),
        ),
        gaze = GazeAvailability.Available,
    )

    private fun showing(first: AppUiState, closeNotice: Boolean = true, placement: StateFlow<PositionUi?>? = null, block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        state = first
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(state, { actions += it }, "0.1.7-abc", position = position, placement = placement) } }
        if (closeNotice && onAllNodesWithText("Entendi").fetchSemanticsNodes().isNotEmpty()) onNodeWithText("Entendi").performClick()
        waitForIdle()
        block()
    }

    private fun ComposeUiTest.show(next: AppUiState) {
        state = next
        waitForIdle()
    }

    private fun ComposeUiTest.tap(description: String) = onNodeWithContentDescription(description, substring = true).performClick()
    private fun ComposeUiTest.absent(text: String) = onAllNodesWithText(text, substring = true).assertCountEquals(0)

    private fun <T> ComposeUiTest.every(key: SemanticsPropertyKey<T>): List<T> =
        onAllNodes(SemanticsMatcher.keyIsDefined(key), useUnmergedTree = true).fetchSemanticsNodes().map { it.config[key] }

    /** O leitor de tela não fala por cima da pessoa nem da campainha; só o destaque, que é a voz dela quando a do app falha. */
    @Test
    fun nothingIsReadAloudDuringTheSpeechOrTheBellExceptTheHighlight() {
        val editor = PhraseEditorUi(PhraseStorage.UNSAVED, "Corpo", isFull = true, moved = listOf("Frio"), saved = "Medo")
        val failed = AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(null, "Não deu certo.", failed = true))
        val live = MutableStateFlow<PositionUi?>(PositionUi("Longe demais. Aproxime o celular do rosto.")) // na calibração que falhou
        for (screen in listOf(phrases, AppUiState(AppScreen.PACE), editing(editor), failed)) showing(screen, placement = live) {
            assertTrue(LiveRegionMode.Polite in every(SemanticsProperties.LiveRegion), "${screen.screen}: nada seria lido nem no silêncio")
            listOf(
                screen.copy(speaking = "Dor"), screen.copy(bell = BellState(BellPhase.RINGING, 1L)), screen.copy(bell = BellState(BellPhase.SILENT_WAIT, 1L)),
            ).forEach { busy ->
                show(busy)
                assertEquals(emptyList(), every(SemanticsProperties.LiveRegion), "$busy")
                show(busy.copy(highlightText = "Dor"))
                assertEquals(listOf(LiveRegionMode.Assertive), every(SemanticsProperties.LiveRegion), "$busy")
            }
        }
    }

    /** No fim da fala: o que mudou durante ela é lido; o que não mudou só volta a ser lido quando mudar. */
    @Test
    fun theEndOfTheSpeechReadsOnlyWhatChanged() = showing(phrases) {
        val lost = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)
        show(phrases.copy(speaking = "Dor"))
        show(phrases)
        assertEquals(emptyList(), every(SemanticsProperties.LiveRegion), "releria a faixa a cada frase")
        show(phrases.copy(gaze = lost))
        assertEquals(listOf(LiveRegionMode.Polite), every(SemanticsProperties.LiveRegion))
        show(phrases.copy(speaking = "Dor", gaze = lost))
        show(phrases.copy(speaking = "Dor"))
        assertEquals(emptyList(), every(SemanticsProperties.LiveRegion))
        show(phrases)
        assertEquals(listOf(LiveRegionMode.Polite), every(SemanticsProperties.LiveRegion))
    }

    /** O leitor diz em que tela de quem cuida está. Nas do olhar, não: falaria a cada escolha. */
    @Test
    fun onlyTheCaregiverScreensSayTheirNameWhenTheyOpen() = showing(phrases) {
        show(AppUiState(AppScreen.PACE))
        assertEquals(listOf("Ajustes"), every(SemanticsProperties.PaneTitle))
        show(editing(PhraseEditorUi(PhraseStorage.READY, "Corpo")))
        assertEquals(listOf("Editar frases"), every(SemanticsProperties.PaneTitle))
        for (screen in AppScreen.entries - AppScreen.PACE - AppScreen.PHRASE_EDITOR) {
            show(phrases.copy(screen = screen, calibration = CalibrationUi(Direction.UP, "Olhe para cima").takeIf { screen == AppScreen.CALIBRATION }))
            assertEquals(emptyList(), every(SemanticsProperties.PaneTitle), "$screen")
        }
    }

    @Test
    fun opensOnTheWholeNoticeWithTheBellAtHandAndItStaysReachable() = showing(phrases, closeNotice = false) {
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed()
        onNodeWithText("0.1.7-abc").assertIsDisplayed()
        onNodeWithText("Campainha").assertIsDisplayed()
        onNodeWithText("Entendi").performClick()
        absent(NOTICE_TEXT)
        onNodeWithText("Dor").assertIsDisplayed()
        onNodeWithText("Versão de teste").assertIsDisplayed().performClick()
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed()
        assertEquals(emptyList(), actions)
    }

    @Test
    fun theNoticeLeavesWhenTheGazeStartsChoosingButNotWithATremor() = showing(phrases, closeNotice = false) {
        show(phrases.copy(progress = SelectionProgress(Direction.LEFT, 0.1f, armed = true)))
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed()
        show(phrases.copy(progress = SelectionProgress(Direction.LEFT, 0.3f, armed = true)))
        absent(NOTICE_TEXT)
        onNodeWithText("Versão de teste").assertIsDisplayed()
    }

    @Test
    fun phrasesReturnTheItemTheGroupAndTheSideButtons() = showing(phrases) {
        onNodeWithText("Frio").performClick()
        onNodeWithText("Corpo", useUnmergedTree = true).performClick()
        tap("Direita: Água")
        onNodeWithText("Sim ou não").performClick()
        onNodeWithText("Pausa").performClick()
        onNodeWithText("Ajustes").performClick()
        onNodeWithText("Campainha").performClick()
        assertEquals(
            listOf(
                UiAction.SelectItem("frio"), UiAction.SelectRegion(Direction.LEFT), UiAction.SelectItem("agua"),
                UiAction.OpenQuickPanel, UiAction.Pause, UiAction.OpenPace, UiAction.RingBell,
            ),
            actions,
        )
    }

    @Test
    fun theRegionBeingLookedAtFillsAndTheOthersDoNot() = showing(phrases) {
        show(phrases.copy(progress = SelectionProgress(Direction.UP, 0.5f, armed = true)))
        onNodeWithContentDescription("Cima: ", substring = true).assert(hasStateDescription("escolhendo"))
        onNodeWithContentDescription("Esquerda: ", substring = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun asksForTheMiddleOnlyWhileTheGazeWorksAndIsNotArmed() = showing(phrases) {
        onNodeWithText("Olhe para o meio").assertIsDisplayed()
        show(phrases.copy(progress = SelectionProgress(armed = true)))
        absent("Olhe para o meio")
        show(phrases.copy(gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)))
        absent("Olhe para o meio")
    }

    @Test
    fun pathAndBackShowOnlyInsideALevel() = showing(phrases) {
        absent("Voltar")
        show(phrases.copy(breadcrumb = listOf("Dor", "Onde dói?")))
        onNodeWithText("Dor › Onde dói?").assertIsDisplayed()
        onNodeWithText("Voltar").performClick()
        // Baixo ocupado: "Voltar" vira botão, sem sumir.
        show(state.copy(regions = listOf(Region(Direction.DOWN, "Mais", listOf(RegionItem("a", "Aqui"), RegionItem("b", "Ali"))))))
        onNodeWithText("Voltar").performClick()
        assertEquals(listOf<UiAction>(UiAction.Back, UiAction.Back), actions)
    }

    @Test
    fun speakingOffersStopAndTheHighlightedTextIsLarge() = showing(phrases) {
        absent("Parar")
        show(phrases.copy(speaking = "Dor forte", highlightText = "Dor forte"))
        onNodeWithText("Parar").performClick()
        val size = onNodeWithText("Dor forte").fetchSemanticsNode().textLayout().layoutInput.style.fontSize.value
        assertTrue(size >= 32f, "letra de $size sp")
        assertEquals(listOf<UiAction>(UiAction.StopSpeech), actions)
    }

    @Test
    fun theBellTurnsIntoSilenceOnEveryScreen() = showing(phrases) {
        for (screen in AppScreen.entries) for (phase in listOf(BellPhase.RINGING, BellPhase.SILENT_WAIT)) {
            show(phrases.copy(screen = screen, bell = BellState(phase, 1L)))
            actions.clear()
            tap("Silenciar a campainha")
            assertEquals(listOf<UiAction>(UiAction.SilenceBell), actions, "$screen $phase")
            show(phrases.copy(screen = screen, bell = BellState(BellPhase.SILENCED, 1L)))
            tap("Tocar a campainha")
            assertEquals(UiAction.RingBell, actions.last(), "$screen silenciada")
        }
    }

    @Test
    fun theBellGestureShowsItsProgressOnTopAndOnTheButton() = showing(phrases) {
        show(phrases.copy(screen = AppScreen.QUICK_PANEL, bellHold = BellHold(0.4f)))
        onNodeWithText("Continue olhando para cima", substring = true).assertIsDisplayed()
        onNodeWithContentDescription("Tocar a campainha").assert(hasStateDescription("continue olhando para cima"))
    }

    @Test
    fun everyScreenSaysWhyTheGazeIsOffAndTouchStillWorks() = showing(phrases) {
        for (screen in AppScreen.entries) for (reason in GazeUnavailableReason.entries - GazeUnavailableReason.NOT_CALIBRATED - GazeUnavailableReason.SAFE_MODE) {
            show(phrases.copy(screen = screen, gaze = GazeAvailability.Unavailable(reason)))
            val calibrating = screen == AppScreen.CALIBRATION && reason in listOf(GazeUnavailableReason.OUT_OF_PLACE, GazeUnavailableReason.CENTER_CHECK)
            onNodeWithText(if (calibrating) "Calibrando o olhar." else unavailableText(reason)).assertIsDisplayed()
            actions.clear()
            tap("Tocar a campainha")
            assertEquals(listOf<UiAction>(UiAction.RingBell), actions, "$screen $reason")
        }
        show(phrases.copy(gaze = GazeAvailability.Unavailable(GazeUnavailableReason.CAMERA_ERROR)))
        onNodeWithText("Frio").performClick()
        assertEquals(UiAction.SelectItem("frio"), actions.last())
    }

    @Test
    fun missingCalibrationIsOneTouchAwayExceptInPauseAndInCalibrationItself() {
        val uncalibrated = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)
        showing(phrases.copy(gaze = uncalibrated)) {
            onNodeWithText(unavailableText(GazeUnavailableReason.NOT_CALIBRATED)).performClick()
            assertEquals(listOf<UiAction>(UiAction.StartCalibration), actions)
            show(AppUiState(AppScreen.PAUSE, gaze = uncalibrated))
            onNodeWithText("falta calibrar", substring = true).performClick()
            show(AppUiState(AppScreen.CALIBRATION, gaze = uncalibrated))
            onNodeWithText("Calibrando o olhar.").performClick()
            assertEquals(1, actions.size)
        }
    }

    /** Onde a faixa não aceita toque, ela não manda tocar. */
    @Test
    fun safeModeIsLeftByTouchingTheStripExceptInPauseCalibrationAndTheEditor() {
        val safe = GazeAvailability.Unavailable(GazeUnavailableReason.SAFE_MODE)
        showing(phrases.copy(gaze = safe)) {
            val touchable = listOf(AppScreen.PHRASES, AppScreen.KEYBOARD, AppScreen.QUICK_PANEL, AppScreen.PACE)
            for (screen in AppScreen.entries) {
                show(phrases.copy(screen = screen, gaze = safe))
                actions.clear()
                if (screen in touchable) {
                    onNodeWithText(unavailableText(GazeUnavailableReason.SAFE_MODE)).assertIsDisplayed().performClick()
                } else {
                    onNodeWithText("Volte às frases para ligar de novo", substring = true).assertIsDisplayed().performClick()
                }
                assertEquals(if (screen in touchable) listOf<UiAction>(UiAction.LeaveSafeMode) else emptyList(), actions, "$screen")
            }
        }
    }

    private val outOfPlace = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)

    /** O ponto a olhar aparece por cima e o toque passa por ele; o aviso de versão sai da frente. */
    @Test
    fun theLockedGazeKeepsEveryTouchEvenUnderThePointToLookAt() = showing(phrases, closeNotice = false) {
        position = PositionUi("O celular saiu do lugar. Ponha na frente do rosto.")
        show(phrases.copy(gaze = outOfPlace))
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed() // quem cuida pode estar lendo
        position = PositionUi("Olhe para cima.", Direction.UP)
        waitForIdle()
        absent(NOTICE_TEXT)
        val point = onNodeWithContentDescription("Olhe para cima").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val up = onNodeWithContentDescription("Cima: ", substring = true)
        val card = up.fetchSemanticsNode().boundsInRoot
        assertTrue(card.contains(point.center))
        up.performTouchInput { click(point.center - card.topLeft) }
        assertEquals(1, actions.size)
        onNodeWithText("Frio").performClick()
        onNodeWithText("Campainha").performClick()
        assertEquals(listOf(UiAction.SelectItem("frio"), UiAction.RingBell), actions.drop(1))
        position = null
        show(phrases)
        onNodeWithText("Olhe para o meio").assertIsDisplayed()
        absent("Olhe para cima.")
    }

    @Test
    fun calibratingIsOneTouchAwayOnlyWhenTheAdjustmentKeepsFailing() = showing(phrases) {
        position = PositionUi("O celular saiu do lugar. Ponha na frente do rosto.")
        show(phrases.copy(gaze = outOfPlace))
        onNodeWithText(unavailableText(GazeUnavailableReason.OUT_OF_PLACE)).performClick()
        assertEquals(emptyList(), actions)
        position = PositionUi("Ponha o celular na frente do rosto.", offersCalibration = true)
        waitForIdle()
        onNodeWithText("Toque aqui para calibrar", substring = true).performClick()
        assertEquals(listOf<UiAction>(UiAction.StartCalibration), actions)
        show(AppUiState(AppScreen.PAUSE, gaze = outOfPlace))
        absent("Toque aqui para calibrar")
        onNodeWithText("Ponha o celular na frente do rosto.").assertIsDisplayed()
    }

    /** Conferindo o centro: com o ponto da trava, ou sem ela por um instante (fala em curso), o quadro pede o meio. */
    @Test
    fun checkingTheCenterAsksForTheMiddleAndOffersToCalibrateWhenNobodyAnswers() = showing(phrases) {
        val checking = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)
        show(phrases.copy(gaze = checking))
        onNodeWithText("Olhe para o meio").assertIsDisplayed()
        onNodeWithText(unavailableText(GazeUnavailableReason.CENTER_CHECK)).performClick()
        assertEquals(emptyList(), actions)
        position = PositionUi("Olhe para o meio.", Direction.CENTER, offersCalibration = true)
        waitForIdle()
        onNodeWithContentDescription("Olhe para o meio").assertIsDisplayed()
        onNodeWithText("Toque aqui para calibrar", substring = true).performClick()
        assertEquals(listOf<UiAction>(UiAction.StartCalibration), actions)
    }

    @Test
    fun quickPanelAnswersYesNoReturnsAndPauses() = showing(AppUiState(AppScreen.QUICK_PANEL, gaze = GazeAvailability.Available)) {
        tap("Cima: Sim")
        tap("Baixo: Não")
        tap("Esquerda: Voltar às frases")
        tap("Direita: Pausa")
        assertEquals(listOf(UiAction.Yes, UiAction.No, UiAction.Back, UiAction.Pause), actions)
    }

    @Test
    fun pauseHasNothingToTouchBesidesResumeBellAndNotice() = showing(AppUiState(AppScreen.PAUSE, phrases.regions, gaze = GazeAvailability.Available)) {
        onAllNodes(hasClickAction()).assertCountEquals(4) // Retomar, campainha em cima, campainha da barra, aviso
        tap("Direita: Retomar")
        tap("Cima: Campainha")
        tap("Tocar a campainha")
        assertEquals(listOf(UiAction.Resume, UiAction.RingBell, UiAction.RingBell), actions)
    }

    @Test
    fun calibrationShowsOneTargetAtATimeAndCanBeCancelled() = showing(AppUiState(AppScreen.CALIBRATION, gaze = GazeAvailability.Available)) {
        onNodeWithText("Preparando a calibração.").assertIsDisplayed()
        val targets = mapOf(
            Direction.CENTER to "Olhe para o meio", Direction.LEFT to "Olhe para a esquerda", Direction.RIGHT to "Olhe para a direita",
            Direction.UP to "Olhe para cima", Direction.DOWN to "Olhe para baixo",
        )
        targets.forEach { (step, description) ->
            show(state.copy(calibration = CalibrationUi(step, "Siga o ponto")))
            onNodeWithContentDescription(description).assertIsDisplayed()
        }
        onNodeWithText("Cancelar").performClick()
        assertEquals(listOf<UiAction>(UiAction.CancelCalibration), actions)
    }

    @Test
    fun failedCalibrationSaysSoAndRedoesOneSideOrEverything() = showing(
        AppUiState(
            AppScreen.CALIBRATION,
            calibration = CalibrationUi(Direction.LEFT, "Não vi seus olhos na esquerda.", failed = true, weakSides = setOf(Direction.LEFT, Direction.UP)),
        ),
    ) {
        onNodeWithText("Não deu certo").assertIsDisplayed()
        onNodeWithText("Não vi seus olhos na esquerda.").assertIsDisplayed()
        onNodeWithText("Refazer só o lado: esquerda").performClick()
        onNodeWithText("Refazer só o lado: cima").performClick()
        onNodeWithText("Tentar de novo").performClick()
        assertEquals(
            listOf(UiAction.RedoTarget(Direction.LEFT), UiAction.RedoTarget(Direction.UP), UiAction.StartCalibration),
            actions,
        )
    }

    @Test
    fun paceChangesOneThingAtATimeAndKeepsTheRest() {
        val settings = AppSettings(dwellMillis = 1_500, speechRate = 1.2f, bellCapMinutes = 5)
        showing(AppUiState(AppScreen.PACE, settings = settings)) {
            onNodeWithText("Médio: 1,5 s (escolhido)").assertIsSelected()
            onNodeWithText("Calmo: 2,5 s").performScrollTo().performClick()
            onNodeWithContentDescription("Diminuir o tempo").performScrollTo().performClick()
            onNodeWithContentDescription("Aumentar o tempo").performScrollTo().performClick()
            openPart(SettingsPart.VOICE)
            onNodeWithContentDescription("Voz mais devagar").performScrollTo().performClick()
            onNodeWithContentDescription("Voz mais rápida").performScrollTo().performClick()
            onNodeWithContentDescription("Voz mais grave").performScrollTo().performClick()
            onNodeWithContentDescription("Voz mais aguda").performScrollTo().performClick()
            onNodeWithText("Voltar à voz normal").performScrollTo().performClick()
            backToSettings()
            onNodeWithText("Calibrar o olhar de novo").performScrollTo().performClick()
            onNodeWithText("Voltar às frases").performClick()
            assertEquals(
                listOf(
                    UiAction.UpdateSettings(settings.copy(dwellMillis = 2_500)),
                    UiAction.UpdateSettings(settings.copy(dwellMillis = 1_400)),
                    UiAction.UpdateSettings(settings.copy(dwellMillis = 1_600)),
                    UiAction.UpdateSettings(settings.copy(speechRate = 1.1f)),
                    UiAction.UpdateSettings(settings.copy(speechRate = 1.3f)),
                    UiAction.UpdateSettings(settings.copy(speechPitch = 0.9f)),
                    UiAction.UpdateSettings(settings.copy(speechPitch = 1.1f)),
                    UiAction.UpdateSettings(settings.copy(speechRate = 1f)),
                    UiAction.StartCalibration,
                    UiAction.Back,
                ),
                actions,
            )
        }
    }

    /**
     * Um toque duplo no botão da seção não muda o ajuste que aparece embaixo do dedo, nem na volta; passado o tempo, o mesmo toque vale.
     * A campainha e as frases, na barra, valem na hora.
     */
    @Test
    fun aDoubleTouchOnASectionDoesNotReachWhatAppearsUnderTheFinger() = runComposeUiTest {
        val voice = VoiceSetup("Voz em português: pronta.", problem = null, action = null, asked = 0, bell = BellTestButton("Testar a campainha") {}) {}
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), { actions += it }, "0.1.7", voice = voice) } }
        onNodeWithText("Entendi").performClick()
        fun paneTitle() = every(SemanticsProperties.PaneTitle).single()
        fun touch(at: Offset) {
            onRoot().performTouchInput { click(at) }
            mainClock.advanceTimeBy(100)
        }
        fun under(one: Rect, other: Rect): Offset {
            assertTrue(one.overlaps(other), "$one e $other: o dedo não cairia nos dois")
            return one.intersect(other).center
        }
        for ((part, target) in listOf(SettingsPart.DIRECTIONS to hasText("Nos lados"), SettingsPart.VOICE to hasContentDescription("Voz mais grave"))) {
            val button = onNodeWithText(part.title).fetchSemanticsNode().boundsInRoot
            openPart(part)
            val finger = under(button, onNode(target).fetchSemanticsNode().boundsInRoot)
            backToSettings()
            actions.clear()
            mainClock.autoAdvance = false
            touch(finger)
            assertEquals(part.title, paneTitle())
            touch(finger)
            assertEquals(emptyList(), actions, part.title)
            onNodeWithContentDescription("Tocar a campainha").performClick()
            onNodeWithText("Voltar às frases").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals(listOf(UiAction.RingBell, UiAction.Back), actions, "a barra, ${part.title}")
            mainClock.advanceTimeBy(SETTLE_MILLIS)
            touch(finger)
            assertTrue(actions.size == 3 && actions.last() is UiAction.UpdateSettings, "${part.title}: $actions")

            onNodeWithText("Voltar aos ajustes").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals("Ajustes", paneTitle())
            onNodeWithText("Editar frases").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals(3, actions.size, "na volta de ${part.title}")
            mainClock.advanceTimeBy(SETTLE_MILLIS)
            onNodeWithText("Editar frases").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals(UiAction.OpenPhraseEditor, actions.last())
            mainClock.autoAdvance = true
        }
    }

    /** O que muda sem trocar de parte não deixa a tela surda. */
    @Test
    fun turningThePhoneOrANewAnswerInTheSamePartDoesNotHoldTheTouch() = runComposeUiTest {
        val asked = mutableListOf<String>()
        var phone by mutableStateOf(PORTRAIT)
        var copy by mutableStateOf(PhraseCopyUi())
        setContent { Phone(phone, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", copy = PhraseFile(copy, { asked += "salvar" }, {}, {}, {})) } }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.COPY)
        mainClock.autoAdvance = false
        fun save(what: String) {
            mainClock.advanceTimeBy(100)
            onNodeWithText("Salvar em arquivo").performScrollTo()
            mainClock.advanceTimeBy(400) // a rolagem; com os 100 de antes, ainda menos que SETTLE_MILLIS
            onNodeWithText("Salvar em arquivo").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals(listOf("salvar"), asked, what)
            asked.clear()
        }
        copy = PhraseCopyUi(message = "Salvo.")
        save("resposta nova")
        phone = LANDSCAPE
        save("girou")
    }

    @Test
    fun theKeyboardWritesByTouchAndItsBarLeavesAndPauses() = showing(
        AppUiState(
            AppScreen.KEYBOARD,
            listOf(
                Region(Direction.LEFT, "", listOf(RegionItem("tecla:a", "a"), RegionItem("tecla:b", "b"))),
                Region(Direction.RIGHT, "banheiro", listOf(RegionItem("@palavra:banheiro", "banheiro"))),
                Region(Direction.DOWN, "Falar e mais", listOf(RegionItem("@falar", "Falar"), RegionItem("@apagar", "Apagar"))),
            ),
            gaze = GazeAvailability.Available, draft = Draft("Quero", spoken = false),
        ),
    ) {
        onNodeWithContentDescription("Texto escrito: Quero").assertIsDisplayed()
        onNodeWithText("b").performClick()
        tap("Direita: banheiro")
        onNodeWithText("Falar").performClick()
        onNodeWithText("Frases").performClick()
        onNodeWithText("Pausa").performClick()
        onNodeWithText("Campainha").performClick()
        assertEquals(
            listOf(
                UiAction.SelectItem("tecla:b"), UiAction.SelectItem("@palavra:banheiro"), UiAction.SelectItem("@falar"),
                UiAction.Back, UiAction.Pause, UiAction.RingBell,
            ),
            actions,
        )
    }

    private fun editing(ui: PhraseEditorUi) =
        AppUiState(AppScreen.PHRASE_EDITOR, gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED), editor = ui)

    @Test
    fun theEditorOpensFromPaceAndEachLineAsksForItsOwnPhrase() = showing(AppUiState(AppScreen.PACE)) {
        onNodeWithText("Editar frases").performClick()
        val group = PhraseEditorItem("dor", "Dor", null, hidden = false, isGroup = true, canEdit = false, canHide = false, canMoveUp = false, canMoveDown = false)
        val shown = PhraseEditorItem("frio", "Frio", "Estou com frio.", hidden = false, isGroup = false, canEdit = true, canHide = true, canMoveUp = true, canMoveDown = true)
        show(editing(PhraseEditorUi(PhraseStorage.READY, "Corpo", listOf(group, shown, shown.copy("medo", "Medo", hidden = true)), canAdd = true)))
        onNodeWithText("Nova frase").performClick()
        listOf("Abrir Dor", "Editar Frio", "Ocultar Frio", "Subir Frio", "Descer Frio", "Mostrar Medo").forEach {
            onNodeWithContentDescription(it).performScrollTo().performClick()
        }
        onNodeWithText("Olhar desligado: falta calibrar", substring = true).performClick() // aqui só informa
        onNodeWithText("Voltar").performClick()
        assertEquals(
            listOf(
                UiAction.OpenPhraseEditor, UiAction.NewPhrase, UiAction.OpenPhraseGroup("dor"), UiAction.EditPhrase("frio"), UiAction.HidePhrase("frio", true),
                UiAction.MovePhrase("frio", up = true), UiAction.MovePhrase("frio", up = false), UiAction.HidePhrase("medo", false), UiAction.Back,
            ),
            actions,
        )
    }

    /** O texto digitado não se perde ao girar, o aviso não o cobre (o Voltar do Android o descartaria por baixo), e o formulário seguinte começa do zero. */
    @Test
    fun theFormSavesOnlyWhatFitsAndKeepsTheTextWhenThePhoneTurns() = runComposeUiTest {
        val ui = PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm(null, moves = listOf("Repete", "Não sei")))
        var phone by mutableStateOf(PORTRAIT)
        state = editing(ui)
        setContent { Phone(phone, 1f) { ComunicadorScreen(state, { actions += it }, "0.1.7-abc") } }
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Mudam de lugar: Repete, Não sei. Mostre à pessoa.").performScrollTo().assertIsDisplayed()
        onNodeWithText("Salvar").performScrollTo().performClick() // vazio
        onNodeWithContentDescription(LABEL_FIELD).performScrollTo().performTextInput("Banho".repeat(7))
        onNodeWithText("O texto da tela está com 35 letras. Cabem até 22.").performScrollTo().assertIsDisplayed()
        onNodeWithText("Salvar").performScrollTo().performClick() // longo demais
        assertEquals(emptyList(), actions)
        onNodeWithContentDescription(LABEL_FIELD).performScrollTo().performTextReplacement("Banho")
        onNodeWithContentDescription(SPOKEN_FIELD).performScrollTo().performTextInput("Quero banho")
        phone = LANDSCAPE
        waitForIdle()
        onNodeWithContentDescription("Versão de teste. Ler o aviso").performClick()
        absent(NOTICE_TEXT)
        onNodeWithText("Salvar").performScrollTo().performClick()
        assertEquals(listOf<UiAction>(UiAction.SavePhrase(null, "Banho", "Quero banho")), actions)
        show(editing(ui.copy(form = null)))
        show(editing(ui))
        onNodeWithText("Escreva o que aparece na tela.").performScrollTo().assertIsDisplayed()
        absent("Banho")
    }

    /** O pedido como o teclado do celular o recebe. Se ele o cumpre, só o aparelho diz. */
    @Test
    fun theAndroidKeyboardIsAskedNotToLearnWhatIsTyped() = runComposeUiTest {
        lateinit var view: View
        state = editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm(null)))
        setContent {
            view = LocalView.current
            Phone(PORTRAIT, 1f) { ComunicadorScreen(state, {}, "0.1.7-abc") }
        }
        onNodeWithText("Entendi").performClick()
        for (name in listOf(LABEL_FIELD, SPOKEN_FIELD)) {
            onNodeWithContentDescription(name).performScrollTo().performClick()
            waitForIdle()
            val field = EditorInfo()
            assertNotNull(view.onCreateInputConnection(field), "$name não está ligado ao teclado")
            assertTrue(field.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0, name)
        }
    }

    @Test
    fun forgettingTheLearnedWordsAsksFirst() = showing(AppUiState(AppScreen.PACE)) {
        openPart(SettingsPart.COPY)
        onNodeWithText("Esquecer palavras aprendidas").performScrollTo().performClick()
        assertEquals(emptyList(), actions)
        onNodeWithText("Não esquecer").performScrollTo().performClick()
        onNodeWithText("Esquecer palavras aprendidas").performScrollTo().performClick()
        onNodeWithText("Sim, esquecer").performScrollTo().performClick()
        assertEquals(listOf<UiAction>(UiAction.ForgetWords), actions)
        onNodeWithText("Pronto: o teclado esqueceu as palavras aprendidas.").performScrollTo().assertIsDisplayed()
        absent("Sim, esquecer")
    }

    @Test
    fun paceMovesYesAndNoToTheSidesAndSaysWhereTheyAre() {
        val settings = AppSettings(dwellMillis = 1_500)
        showing(AppUiState(AppScreen.PACE, settings = settings)) {
            openPart(SettingsPart.DIRECTIONS)
            onNodeWithText("Em cima e embaixo (escolhido)").performScrollTo().assertIsSelected().performClick()
            onNodeWithText("Sim: em cima. Não: embaixo.").performScrollTo().assertIsDisplayed()
            onNodeWithText("Nos lados").performScrollTo().performClick()
            assertEquals(listOf<UiAction>(UiAction.UpdateSettings(settings.copy(yesNo = YesNoMapping.LEFT_YES))), actions)
        }
    }

    @Test
    fun theInviteComesAfterTheNoticeInPlaceOfThePhrasesAndFitsEverywhere() = runComposeUiTest {
        val message = "Para quem cuida: falta calibrar o olhar. Deixe o celular parado, de frente para a pessoa."
        val pressed = mutableListOf<String>()
        var size by mutableStateOf(PORTRAIT)
        val invite = Invite(message, "Calibrar", { pressed += "sim" }, { pressed += "não" })
        setContent { Phone(size, 1.3f) { ComunicadorScreen(phrases, { actions += it }, "0.1.7", invite) } }
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed()
        assertTrue(onAllNodesWithText(message).fetchSemanticsNodes().isEmpty())
        onNodeWithText("Entendi").performClick()
        for (phone in listOf(PORTRAIT, LANDSCAPE)) {
            size = phone
            waitForIdle()
            onNodeWithText("Calibrar").assertIsDisplayed().performClick()
            onNodeWithText("Agora não, usar o toque").assertIsDisplayed().performClick()
            onNodeWithText("Campainha").assertIsDisplayed()
        }
        assertEquals(listOf("sim", "não", "sim", "não"), pressed)
    }

    /** A voz chegou, e o convite de calibrar tomou o lugar do dela com o dedo a caminho. */
    @Test
    fun anInviteThatReplacesAnotherIgnoresTheTouchMeantForTheFirst() = runComposeUiTest {
        val pressed = mutableListOf<String>()
        fun invite(name: String) = Invite("Convite $name", "Botão $name", { pressed += name }, { pressed += "não $name" }, "Agora não")
        var invite by mutableStateOf(invite("a"))
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(phrases, { actions += it }, "0.1.7", invite) } }
        onNodeWithText("Entendi").performClick()
        mainClock.autoAdvance = false
        invite = invite("b")
        mainClock.advanceTimeBy(100)
        onNodeWithText("Botão b").performClick()
        onNodeWithText("Agora não").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), pressed)
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Botão b").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals(listOf("b"), pressed)
    }

    /** A linha ao vivo muda o tempo todo: "Calibrar" não pode ficar surdo por causa dela. */
    @Test
    fun calibratingIsAcceptedWhileTheLivePlacementChanges() = runComposeUiTest {
        var pressed = 0
        val placement = MutableStateFlow<PositionUi?>(null)
        val invite = Invite("Falta calibrar.", "Calibrar", { pressed++ }, {}, showsPlacement = true)
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(phrases, { actions += it }, "0.1.7", invite, placement = placement) } }
        onNodeWithText("Entendi").performClick()
        mainClock.autoAdvance = false
        repeat(5) { i ->
            placement.value = PositionUi("Linha $i")
            mainClock.advanceTimeBy(100)
            onNodeWithText("Linha $i").assertIsDisplayed()
            onNodeWithText("Calibrar").performClick()
            mainClock.advanceTimeBy(50)
            assertEquals(i + 1, pressed)
        }
    }

    /** Quem coleta a posição liga o sensor de luz: só o convite de calibrar e a calibração que falhou, e só à vista. */
    @Test
    fun thePlacementIsCollectedOnlyWhileItIsOnTheScreen() = runComposeUiTest {
        val placement = MutableStateFlow<PositionUi?>(PositionUi("Posição boa."))
        val calibrate = Invite("Falta calibrar.", "Calibrar", {}, {}, showsPlacement = true)
        var invite by mutableStateOf<Invite?>(calibrate)
        var state by mutableStateOf(phrases)
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(state, { actions += it }, "0.1.7", invite, placement = placement) } }
        fun collected(what: String, expected: Int) {
            waitForIdle()
            mainClock.advanceTimeByFrame()
            waitForIdle()
            assertEquals(expected, placement.subscriptionCount.value, what)
            assertEquals(expected, onAllNodesWithText("Posição boa.").fetchSemanticsNodes().size, what)
        }
        collected("coberta pelo aviso", 0)
        onNodeWithText("Entendi").performClick()
        collected("convite de calibrar", 1)
        invite = Invite("Falta a câmera.", "Permitir", {}, {})
        collected("outro convite", 0)
        invite = null
        collected("frases", 0)
        state = AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(Direction.UP, "Olhe para cima."))
        collected("calibrando", 0)
        state = AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(null, "Não vi o rosto.", failed = true))
        collected("falhou", 1)
        state = AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(null, "Já dá para usar.", weakSides = setOf(Direction.DOWN)))
        collected("valeu com um lado fraco", 0)
    }

    /** Pronta, a parte da voz é uma linha só; faltando, um botão só. */
    @Test
    fun paceSaysHowTheVoiceIsAndOffersOneButton() = runComposeUiTest {
        var fixed = 0
        var voice by mutableStateOf(VoiceSetup("Voz em português: pronta.", problem = null, action = null, asked = 0) { fixed++ })
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", voice = voice, credits = { emptyList() }) } }
        fun asked() {
            voice = VoiceSetup("Falta.", problem = "falta a voz", action = "Baixar a voz", asked = voice.asked + 1) { fixed++ }
            waitForIdle()
            onNodeWithText("Falta.").assertIsDisplayed()
            assertEquals(listOf("Voz e campainha"), every(SemanticsProperties.PaneTitle))
        }
        onNodeWithText("Entendi").performClick()
        onNodeWithText("Voz e campainha").assertIsDisplayed()
        openPart(SettingsPart.VOICE)
        onNodeWithText("Voz em português: pronta.").assertIsDisplayed()
        backToSettings()
        voice = VoiceSetup("Falta.", problem = "falta a voz", action = "Baixar a voz", asked = 0) { fixed++ }
        waitForIdle()
        onNodeWithText("Voz e campainha: falta a voz").assertIsDisplayed()
        voice = VoiceSetup("Não respondeu.", problem = "a voz não respondeu", action = null, asked = 0) {}
        onNodeWithText("Voz e campainha: a voz não respondeu").assertIsDisplayed()
        absent("falta a voz")
        voice = VoiceSetup("Falta.", problem = "falta a voz", action = "Baixar a voz", asked = 0) { fixed++ }
        openPart(SettingsPart.VOICE)
        onNodeWithText("Falta.").assertIsDisplayed()
        onNodeWithText("Baixar a voz").assertIsDisplayed().performClick()
        assertEquals(1, fixed)
        // Da primeira tela, de outra seção, dos créditos ou com o aviso por cima, tocar na faixa abre esta parte.
        backToSettings()
        asked()
        for (other in listOf(SettingsPart.COPY, SettingsPart.CREDITS)) {
            backToSettings()
            openPart(other)
            absent("Falta.")
            asked()
        }
        onNodeWithText("Versão de teste").performClick()
        absent("Falta.")
        asked()
    }

    /** O texto do botão acompanha o teste da campainha; ele e o que está embaixo dele não saem do lugar. */
    @Test
    fun paceTestsTheBellWithoutMovingAnyButton() = runComposeUiTest {
        var pressed = 0
        fun setup(label: String) = VoiceSetup("Voz em português: pronta.", problem = null, action = null, asked = 0, bell = BellTestButton(label) { pressed++ }) {}
        var voice by mutableStateOf(setup("Testar a campainha"))
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), { actions += it }, "0.1.7", voice = voice) } }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.VOICE)
        fun places() = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        val before = places()
        onNodeWithText("Testar a campainha").assertIsDisplayed().performClick()
        for (label in listOf("Testando a campainha…", "Campainha sem som. Aumente o volume do alarme nos ajustes do celular.")) {
            voice = setup(label)
            waitForIdle()
            onNodeWithText(label).assertIsDisplayed()
            assertEquals(before, places(), label)
        }
        assertEquals(1, pressed)
        assertTrue(actions.isEmpty(), "testar não é chamar")
    }

    @Test
    fun theDeviceAlertTakesTheStatusPlaceAndHasItsOwnTouches() = runComposeUiTest {
        val touched = mutableListOf<String>()
        fun notice(onTop: Boolean, fixes: Boolean) = AlertNotice("Aviso", onTop, if (fixes) ({ touched += "resolver" }) else null) { touched += "fechar" }
        var alert by mutableStateOf<AlertNotice?>(notice(onTop = true, fixes = true))
        var invite by mutableStateOf<Invite?>(null)
        state = phrases
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(state, { actions += it }, "0.1.7", alert = alert, invite = invite) } }
        onNodeWithText("Aviso").assertIsDisplayed() // com o aviso de versão ainda aberto
        onNodeWithText("Entendi").performClick()

        onNodeWithText("Aviso").performClick()
        onNodeWithContentDescription("Fechar o aviso").performClick()
        assertEquals(listOf("resolver", "fechar"), touched)
        alert = notice(onTop = true, fixes = false)
        waitForIdle()
        onNodeWithText("Aviso").performClick()
        assertEquals(2, touched.size, "aviso que só informa")
        assertTrue(actions.isEmpty())

        val off = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)
        val byChoice = GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY)
        fun shows(next: AppUiState, onTop: Boolean): Boolean {
            alert = notice(onTop, fixes = false)
            show(next)
            return onAllNodesWithText("Aviso").fetchSemanticsNodes().isNotEmpty()
        }
        for (screen in listOf(phrases, phrases.copy(screen = AppScreen.QUICK_PANEL), phrases.copy(screen = AppScreen.PAUSE), phrases.copy(screen = AppScreen.PACE))) {
            assertTrue(shows(screen.copy(gaze = off), onTop = true))
            assertTrue(shows(screen, onTop = false) && shows(screen.copy(gaze = byChoice), onTop = false))
            assertTrue(!shows(screen.copy(gaze = off), onTop = false), "cobriu o estado do olhar")
            assertTrue(!shows(screen.copy(bell = BellState(BellPhase.RINGING, 1L)), onTop = false), "cobriu a campainha")
            assertTrue(!shows(screen.copy(bellHold = BellHold(0.4f)), onTop = true), "cobriu o gesto da campainha")
        }

        invite = Invite("Convite", "Permitir", { touched += "convite" }, {})
        assertTrue(shows(phrases.copy(gaze = off), onTop = true))
        onNodeWithText("Permitir").performClick()
        onNodeWithText("Campainha").performClick()
        assertEquals("convite", touched.last())
        assertEquals(listOf<UiAction>(UiAction.RingBell), actions)
    }

    @Test
    fun paceAsksToPinAndToLetGoAndSaysHowItIs() = runComposeUiTest {
        var pin by mutableStateOf<ScreenPin?>(null)
        val asked = mutableListOf<Boolean>()
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", pin = pin) } }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.PHONE)
        assertTrue(onAllNodesWithText("App na tela").fetchSemanticsNodes().isEmpty())
        pin = ScreenPin(false) { asked += it }
        onNodeWithText("Para usar o telefone, solte antes.", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Fixar o app na tela").performScrollTo().performClick()
        pin = ScreenPin(true) { asked += it }
        onNodeWithText("O app está fixado.").performScrollTo().assertIsDisplayed()
        onNodeWithText("Soltar o app").performScrollTo().performClick()
        assertEquals(listOf(true, false), asked)
    }

    /** Cada resposta aparece sozinha, da primeira tela ou de outra seção, e a campainha segue à vista. */
    @Test
    fun theCopySaysWhatHappenedWithoutAnyoneHavingToScroll() = runComposeUiTest {
        val asked = mutableListOf<String>()
        var copy by mutableStateOf(PhraseCopyUi())
        fun file(ui: PhraseCopyUi) = PhraseFile(ui, { asked += "salvar" }, { asked += "restaurar" }, { asked += "confirmar" }, { asked += "desistir" })
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", copy = file(copy)) } }
        onNodeWithText("Entendi").performClick()
        fun gone(text: String) = assertTrue(onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty(), text)
        copy = PhraseCopyUi(busy = "Lendo o arquivo…")
        onNodeWithText("Lendo o arquivo…").assertIsDisplayed()
        gone("Salvar em arquivo")
        gone("Restaurar de um arquivo")
        backToSettings()
        openPart(SettingsPart.VOICE)
        copy = PhraseCopyUi(message = "Não consegui ler o arquivo. Nada mudou.", failed = true)
        onNodeWithText("Não consegui ler o arquivo. Nada mudou.").assertIsDisplayed()
        settle()
        onNodeWithText("sem senha", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Salvar em arquivo").performScrollTo().performClick()
        onNodeWithText("Restaurar de um arquivo").performScrollTo().performClick()
        copy = PhraseCopyUi(summary = PhraseCopySummary("2026-12-31", 5, 2, samePhrases = false, AppSettings(yesNo = YesNoMapping.DOWN_YES, dwellMillis = 1_500)))
        onNodeWithText("Cópia de 31/12/2026. Nada mudou ainda.").assertIsDisplayed()
        onNodeWithText("Atenção: o lugar do Sim e do Não muda.", substring = true).assertIsDisplayed()
        onNodeWithText("5 no arquivo, 2 hoje no app", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Não junta.", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Tempo olhando para escolher: de 1,0 s para 1,5 s.").performScrollTo().assertIsDisplayed()
        onNodeWithText("Não restaurar").performScrollTo().performClick()
        onNodeWithText("Restaurar agora").performScrollTo().performClick()
        onNodeWithText("Campainha").assertIsDisplayed()
        assertEquals(listOf("salvar", "restaurar", "desistir", "confirmar"), asked)
        copy = PhraseCopyUi(summary = PhraseCopySummary("2026-12-31", 0, 0, samePhrases = true, AppSettings()))
        onNodeWithText("As frases são as mesmas de hoje.").performScrollTo().assertIsDisplayed()
        onNodeWithText("Os ajustes são os mesmos de hoje.").performScrollTo().assertIsDisplayed()
        gone("Atenção")
        gone("Não junta")
    }

    /** Cada seção diz o nome ao abrir, com a campainha e as frases a um toque; girar a mantém, e sair dos Ajustes a fecha. */
    @Test
    fun eachSectionOpensSurvivesTurningThePhoneAndClosesWithTheScreen() = runComposeUiTest {
        var state by mutableStateOf(AppUiState(AppScreen.PACE))
        var phone by mutableStateOf(PORTRAIT)
        setContent { Phone(phone, 1f) { ComunicadorScreen(state, {}, "0.1.7") } }
        fun shows(title: String) {
            waitForIdle()
            assertEquals(listOf(title), every(SemanticsProperties.PaneTitle))
            onNodeWithContentDescription("Tocar a campainha").assertIsDisplayed()
            onNodeWithText("Voltar às frases").assertIsDisplayed()
        }
        onNodeWithText("Entendi").performClick()
        for (part in SettingsPart.SECTIONS) {
            shows("Ajustes")
            openPart(part)
            shows(part.title)
            phone = LANDSCAPE
            shows(part.title)
            phone = PORTRAIT
            shows(part.title)
            backToSettings()
        }
        openPart(SettingsPart.DIRECTIONS)
        state = AppUiState(AppScreen.PHRASES)
        waitForIdle()
        state = AppUiState(AppScreen.PACE)
        shows("Ajustes")
    }

    /** A resposta que chega antes de os Ajustes abrirem espera por eles; já vista e parada, não puxa de volta quem foi para outra parte. */
    @Test
    fun anAnswerAboutTheCopyOpensItsSectionOnceOnly() = runComposeUiTest {
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
        var phone by mutableStateOf(PORTRAIT)
        var copy by mutableStateOf(PhraseCopyUi())
        setContent { Phone(phone, 1f) { ComunicadorScreen(state, {}, "0.1.7", copy = PhraseFile(copy, {}, {}, {}, {})) } }
        fun shows(title: String) {
            waitForIdle()
            assertEquals(listOf(title), every(SemanticsProperties.PaneTitle))
        }
        onNodeWithText("Entendi").performClick()
        copy = PhraseCopyUi(message = "Salvo.")
        waitForIdle()
        state = AppUiState(AppScreen.PACE)
        shows(SettingsPart.COPY.title)
        onNodeWithText("Salvo.").assertIsDisplayed()
        backToSettings()
        shows("Ajustes")
        state = AppUiState(AppScreen.PACE, settings = AppSettings(dwellMillis = 1_500))
        phone = LANDSCAPE
        shows("Ajustes")
        openPart(SettingsPart.VOICE)
        phone = PORTRAIT
        shows(SettingsPart.VOICE.title)
        copy = PhraseCopyUi(busy = "Salvando…")
        shows(SettingsPart.COPY.title)
        openVoiceAgain()
        copy = PhraseCopyUi(message = "Salvo.") // outro pedido, com a mesma resposta
        shows(SettingsPart.COPY.title)
        openVoiceAgain()
        copy = PhraseCopyUi() // começar limpo não abre nada
        shows(SettingsPart.VOICE.title)
    }

    private fun ComposeUiTest.openVoiceAgain() {
        backToSettings()
        openPart(SettingsPart.VOICE)
    }

    @Test
    fun theCreditsOpenFromThePaceSurviveTurningThePhoneAndCloseWithTheScreen() = runComposeUiTest {
        var state by mutableStateOf(AppUiState(AppScreen.PACE))
        var phone by mutableStateOf(PORTRAIT)
        var list by mutableStateOf<List<Credit>?>(null)
        setContent { Phone(phone, 1f) { ComunicadorScreen(state, {}, "0.1.7", credits = list?.let { { it } }) } }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.PHONE)
        assertTrue(onAllNodesWithText("Créditos e licenças").fetchSemanticsNodes().isEmpty())
        list = listOf(Credit("Okio", "Apache-2.0", "Copyright da Okio", "Arquivos", "Texto inteiro da licença"))
        onNodeWithText("Créditos e licenças").performScrollTo().performClick()
        settle()
        onNodeWithText(CREDITS_INTRO).assertIsDisplayed()
        assertEquals(listOf("Créditos e licenças"), every(SemanticsProperties.PaneTitle))
        assertTrue(onAllNodesWithText("Texto inteiro da licença").fetchSemanticsNodes().isEmpty())
        phone = LANDSCAPE
        onNodeWithText("Okio").performScrollTo().performClick()
        onNodeWithText("Copyright da Okio").assertIsDisplayed()
        onNodeWithText("Texto inteiro da licença").performScrollTo().assertIsDisplayed()
        onNodeWithText("Voltar à lista").performClick()
        backToSettings()
        onNodeWithText("Editar frases").performScrollTo().assertIsDisplayed()
        openPart(SettingsPart.CREDITS)
        state = AppUiState(AppScreen.PHRASES)
        waitForIdle()
        state = AppUiState(AppScreen.PACE)
        onNodeWithText("Editar frases").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun creditsThatCannotBeReadSayWhereTheyAre() = runComposeUiTest {
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", credits = { emptyList() }) } }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.CREDITS)
        onNodeWithText(CREDITS_MISSING).assertIsDisplayed()
    }

    @Test
    fun theDiagnosisIsReadOnlyWhileShownAndClosesWithTheScreen() = runComposeUiTest {
        var state by mutableStateOf(AppUiState(AppScreen.PACE))
        var phone by mutableStateOf(PORTRAIT)
        var voice by mutableStateOf(VoiceSetup("Falta.", problem = "falta a voz", action = null, asked = 0) {})
        var setup by mutableStateOf<DiagnosisSetup?>(null)
        val live = MutableStateFlow(emptyList<String>())
        setContent { Phone(phone, 1f) { ComunicadorScreen(state, {}, "0.1.7", diagnosis = setup, voice = voice) } }
        fun collected(what: String, expected: Int) {
            waitForIdle()
            mainClock.advanceTimeByFrame()
            waitForIdle()
            assertEquals(expected, live.subscriptionCount.value, what)
        }
        fun open() = openPart(SettingsPart.DIAGNOSIS)
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.PHONE)
        absent(SettingsPart.DIAGNOSIS.title)
        backToSettings()
        setup = DiagnosisSetup({ live.collectAsState().value }, { true })
        collected("nos Ajustes", 0)
        open()
        collected("aberta", 1)
        assertEquals(listOf(SettingsPart.DIAGNOSIS.title), every(SemanticsProperties.PaneTitle))
        onNodeWithText("Lendo o celular.").assertIsDisplayed()
        absent("Copiar relatório")
        live.value = listOf("Olhar: funcionando")
        phone = LANDSCAPE
        collected("girou", 1)
        onNodeWithText("Olhar: funcionando").performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription("Tocar a campainha").assertIsDisplayed()
        backToSettings()
        collected("voltou aos Ajustes", 0)
        open()
        voice = VoiceSetup("Falta.", problem = "falta a voz", action = null, asked = 1) {}
        collected("tocaram na faixa da voz", 0)
        settle()
        onNodeWithText("Voltar aos ajustes").performScrollTo().performClick()
        settle()
        open()
        state = AppUiState(AppScreen.PHRASES)
        collected("saiu dos Ajustes", 0)
        state = AppUiState(AppScreen.PACE)
        collected("voltou a ele", 0)
        onNodeWithText("Editar frases").assertExists()
    }

    /** O que se copia é o que está na tela na hora do toque. Os números mudam calados; só a resposta do botão se lê sozinha. */
    @Test
    fun theReportIsCopiedAsShownAndOnlyTheAnswerIsReadAloud() = runComposeUiTest {
        val live = MutableStateFlow(listOf("Olhar: funcionando", "Bateria: 80%"))
        val copied = mutableListOf<String>()
        var works = true
        val setup = DiagnosisSetup({ live.collectAsState().value }, { copied += it; works }, TestMeasurement(listOf("Abertura do olho: 0,30"), false, {}) {})
        setContent { Phone(PORTRAIT, 1f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", diagnosis = setup) } }
        fun readAlone() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.DIAGNOSIS)
        val before = readAlone()
        assertTrue(copied.isEmpty())
        live.value = listOf("Olhar: não vê o rosto", "Bateria: 79%")
        waitForIdle()
        assertEquals(before, readAlone())
        assertTrue(before.none { "Bateria" in it || "Olhar: " in it }, "$before")
        onNodeWithText("Copiar relatório").performClick()
        assertEquals(listOf("Olhar: não vê o rosto\nBateria: 79%"), copied)
        val done = "Copiado. Cole numa mensagem para quem ajuda você."
        onNodeWithText(done).assertIsDisplayed()
        assertEquals(before + done, readAlone())
        works = false
        onNodeWithText("Copiar relatório").performClick()
        onNodeWithText("Não consegui copiar. Tire uma foto desta tela.").assertIsDisplayed()
        absent(done)
    }

    @Test
    fun theMeasurementIsAtTheEndOfTheDiagnosisOnlyWhenGiven() = runComposeUiTest {
        var resets = 0
        var measurement by mutableStateOf<TestMeasurement?>(null)
        setContent {
            Phone(LANDSCAPE, 1.3f) { ComunicadorScreen(AppUiState(AppScreen.PACE), {}, "0.1.7", diagnosis = DiagnosisSetup({ listOf("Bateria: 80%") }, { true }, measurement)) }
        }
        onNodeWithText("Entendi").performClick()
        openPart(SettingsPart.DIAGNOSIS)
        assertTrue(onAllNodesWithText("Zerar a medição").fetchSemanticsNodes().isEmpty())
        val asked = mutableListOf<Boolean>()
        measurement = TestMeasurement(listOf("Escolhas pelo olhar: 3"), true, { asked += it }) { resets++ }
        onNodeWithText("Escolhas pelo olhar: 3").performScrollTo().assertIsDisplayed()
        onNodeWithText("Zerar a medição").performScrollTo().performClick()
        assertEquals(1, resets)
        onNodeWithText("Correção do descanso: ligada (escolhido)").performScrollTo().performClick() // já é: não zera nada
        onNodeWithText("Correção do descanso: desligada").performScrollTo().performClick()
        assertEquals(listOf(false), asked)
        assertTrue(onAllNodesWithText("Forçar", substring = true).fetchSemanticsNodes().isEmpty())
        var falls = 0
        measurement = TestMeasurement(emptyList(), false, { asked += it }, listOf("Forçar erro" to { falls++ })) { resets++ }
        onNodeWithText("Forçar erro").performScrollTo().performClick()
        assertEquals(1, falls)
        onNodeWithText("Correção do descanso: desligada (escolhido)").performScrollTo().assertIsDisplayed()
        onNodeWithText("Correção do descanso: ligada").performScrollTo().performClick()
        assertEquals(listOf(false, true), asked)
    }
}
