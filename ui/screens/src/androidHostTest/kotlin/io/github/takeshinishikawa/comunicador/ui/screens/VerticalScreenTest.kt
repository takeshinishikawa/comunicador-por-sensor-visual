package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.FaceMark
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** As telas do modo só vertical, com letra de verdade, nos mesmos tamanhos de [LayoutTest]. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w1000dp-h1000dp-xhdpi")
class VerticalScreenTest : UiHostTest() {
    private val vertical = AppSettings(directionMode = DirectionMode.TWO_VERTICAL)
    private val available = GazeAvailability.Available

    private fun side(direction: Direction, labels: List<String>) = Region(direction, labels.singleOrNull().orEmpty(), labels.map { RegionItem("@$it", it) })
    private fun state(screen: AppScreen, vararg regions: Region, path: List<String> = emptyList()) =
        AppUiState(screen, regions.toList(), gaze = available, breadcrumb = path, settings = vertical)

    /** A tela inicial como sai das frases padrão: doze e a Pausa, sem Escrever. */
    private val root = state(
        AppScreen.PHRASES, side(Direction.UP, listOf("Sentimentos", "Espera", "Dor", "Respirar", "Desconforto", "Banheiro")),
        side(Direction.DOWN, listOf("Mudar posição", "Algo errado", "Sim", "Não", "Chamar ajuda", "Pausa")),
    )
    private val inside = state(
        AppScreen.PHRASES, side(Direction.UP, listOf("Coceira", "Frio", "Calor", "Sede")), side(Direction.DOWN, listOf("Boca seca", "Enjoo", "Olhos ardendo", "Água", "Voltar")),
        path = listOf("Desconforto"),
    )
    private val last = state(AppScreen.PHRASES, side(Direction.UP, listOf("Olhos ardendo")), side(Direction.DOWN, listOf("Água", "Voltar")), path = listOf("Desconforto"))
    private fun resume(title: String) = state(AppScreen.PAUSE, side(Direction.DOWN, listOf(title)))
    private val cases = mapOf(
        "tela inicial" to root, "num grupo" to inside, "última divisão" to last,
        "só Voltar embaixo" to state(AppScreen.PHRASES, side(Direction.UP, listOf("Medo")), side(Direction.DOWN, listOf("Voltar")), path = listOf("Dor")),
        "falando" to inside.copy(speaking = "Água"), "a voz falhou" to root.copy(highlightText = "Dor forte na barriga"),
        "painel" to state(AppScreen.QUICK_PANEL), "painel com campainha" to state(AppScreen.QUICK_PANEL).copy(bellHold = BellHold(0.5f)),
        "painel com o ajuste nos lados" to state(AppScreen.QUICK_PANEL).copy(settings = vertical.copy(yesNo = YesNoMapping.LEFT_YES)),
        "pausa" to resume("Retomar: olhe para baixo duas vezes"),
        "pausa na metade" to resume("Retomar: olhe para o meio e para baixo de novo").copy(progress = SelectionProgress(Direction.DOWN, 0.5f)),
    )

    private class Screen(val test: ComposeUiTest) {
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
        var position by mutableStateOf<PositionUi?>(null)
        var copy by mutableStateOf<PhraseFile?>(null)
        val actions = mutableListOf<UiAction>()

        init {
            test.setContent { Phone(phone, scale) { ComunicadorScreen(state, { actions += it }, "0.1.7", position = position, copy = copy) } }
            test.onNodeWithText("Entendi").performClick()
        }

        fun everySize(scales: List<Float> = listOf(1f, 1.3f), check: (String) -> Unit) {
            for (size in listOf(PORTRAIT, LANDSCAPE)) for (fontScale in scales) {
                phone = size
                scale = fontScale
                test.waitForIdle()
                check("$size, fonte $fontScale×")
            }
        }

        fun touchable(): List<Rect> = test.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
    }

    private fun onScreen(body: ComposeUiTest.(Screen, MutableList<String>) -> Unit) = runComposeUiTest {
        val problems = mutableListOf<String>()
        body(Screen(this), problems)
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    @Test
    fun everyScreenIsWholeTouchableAndWithoutSides() = onScreen { screen, problems ->
        screen.everySize { size ->
            for ((name, case) in cases) {
                screen.state = case
                waitForIdle()
                problems += readingProblems().map { "$name, $size: $it" }
                if (onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty()) problems += "$name, $size: rola"
                val middle = onNodeWithTag(CENTER_TAG).fetchSemanticsNode().boundsInRoot
                if (screen.touchable().any { it.overlaps(middle) }) problems += "$name, $size: toque no meio"
                if (middle.height < 40 * density.density) problems += "$name, $size: meio baixo, ${middle.height}"
                for (side in listOf("esquerda", "direita")) {
                    if (onAllNodes(hasText(side, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()) problems += "$name, $size: diz $side"
                }
            }
        }
    }

    /** Em pé, um grupo cheio com os maiores rótulos do editor: seis em cima, seis e Voltar embaixo. */
    @Test
    fun aFullGroupWithTheLongestLabelsFitsStanding() = onScreen { screen, problems ->
        val labels = listOf(
            "Desconfortável com luz", "Trocar de acompanhante", "Fonoaudióloga hoje não", "Faltam os medicamentos",
            "Traqueostomia incomoda", "Formigamento na cabeça", "Fisioterapeuta de novo", "Levantar o travesseiro",
            "Fechem ar-condicionado", "Eletrocardiograma hoje", "Medicamentos atrasados", "Acompanhante mulher já",
        )
        screen.state = state(AppScreen.PHRASES, side(Direction.UP, labels.take(6)), side(Direction.DOWN, labels.drop(6) + "Voltar"), path = listOf("Desconforto"))
        for (scale in listOf(1f, 1.3f)) {
            screen.scale = scale
            waitForIdle()
            problems += readingProblems().map { "$scale: $it" }
        }
    }

    /** O olhar travado: a mensagem e o guia cabem no meio do modo, nada se mexe, e a mensagem não fica no ponto a olhar. */
    @Test
    fun theLockedGazeFitsInTheMiddleAndMovesNothing() = onScreen { screen, problems ->
        val lost = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)
        val face = FaceMark(0.02f, 0.05f, 0.29f, 0.41f)
        val positions = listOf(
            PositionUi("Olhe para o meio.", Direction.CENTER), PositionUi("Olhe para cima.", Direction.UP),
            PositionUi("O celular saiu do lugar. Ponha na frente do rosto.", mold = face, outline = FaceMark(-0.4f, 0.3f, 0.35f, 0.5f), arrow = Direction.RIGHT),
        )
        screen.everySize(listOf(1f, 1.3f, 2f)) { size ->
            for ((name, case) in cases.filterKeys { it in setOf("painel", "pausa", "última divisão") }) {
                screen.state = case
                screen.position = null
                waitForIdle()
                val before = screen.touchable()
                for (place in positions) {
                    screen.state = case.copy(gaze = lost)
                    screen.position = place
                    waitForIdle()
                    val at = "$name, $size, ${place.message}"
                    problems += readingProblems().map { "$at: $it" }
                    if (!screen.touchable().containsAll(before)) problems += "$at: os alvos mudaram"
                    val message = onNodeWithText(place.message).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    val look = place.look ?: continue
                    val point = onNodeWithContentDescription(targetDescription(look)).fetchSemanticsNode().boundsInRoot
                    if (message.overlaps(point)) problems += "$at: a mensagem está no ponto"
                }
            }
        }
    }

    @Test
    fun paceTurnsItOnAndOffWithTheWarningInView() = onScreen { screen, problems ->
        screen.state = AppUiState(AppScreen.PACE, settings = AppSettings(dwellMillis = 1_500, yesNo = YesNoMapping.LEFT_YES))
        waitForIdle()
        openPart(SettingsPart.DIRECTIONS)
        onNodeWithText("Três lados (escolhido)").performScrollTo().assertIsSelected()
        onNodeWithText("Nos lados (escolhido)").performScrollTo().assertIsDisplayed()
        onNodeWithText(VERTICAL_WARNING).performScrollTo().assertIsDisplayed()
        onNodeWithText("Só cima e baixo").performScrollTo().performClick()
        val on = screen.state.settings.copy(directionMode = DirectionMode.TWO_VERTICAL)
        assertEquals(listOf<UiAction>(UiAction.UpdateSettings(on)), screen.actions)

        screen.state = screen.state.copy(settings = on)
        waitForIdle()
        onNodeWithText("Só cima e baixo (escolhido)").performScrollTo().assertIsSelected()
        for (text in listOf(VERTICAL_WARNING, VERTICAL_NO_KEYBOARD, "Em cima e embaixo (escolhido)", "Sim: em cima. Não: embaixo.")) onNodeWithText(text).performScrollTo().assertIsDisplayed()
        assertTrue(onAllNodesWithText("Nos lados", substring = true).fetchSemanticsNodes().isEmpty())
        screen.everySize(listOf(1f, 1.3f, 2f)) { size -> problems += readingProblems(scrolls = true).map { "$size: $it" } }
        onNodeWithText("Três lados").performScrollTo().performClick()
        assertEquals(DirectionMode.THREE, (screen.actions.last() as UiAction.UpdateSettings).settings.directionMode)
    }

    @Test
    fun theFailedCalibrationOffersTheModeWithTheWarning() = onScreen { screen, problems ->
        val failed = CalibrationUi(null, "Alguns lados ficaram fracos. Olhe bem para a borda da tela.", failed = true, weakSides = setOf(Direction.LEFT, Direction.RIGHT))
        screen.state = AppUiState(AppScreen.CALIBRATION, calibration = failed, settings = AppSettings(dwellMillis = 1_500))
        screen.everySize(listOf(1f, 1.3f, 2f)) { size -> problems += readingProblems(scrolls = true).map { "$size: $it" } }
        onNodeWithText(VERTICAL_WARNING).performScrollTo().assertIsDisplayed()
        onNodeWithText("Usar só cima e baixo").performScrollTo().performClick()
        assertEquals(listOf<UiAction>(UiAction.UpdateSettings(AppSettings(dwellMillis = 1_500, directionMode = DirectionMode.TWO_VERTICAL))), screen.actions)
        screen.state = screen.state.copy(calibration = failed.copy(weakSides = setOf(Direction.LEFT, Direction.DOWN)))
        waitForIdle()
        assertTrue(onAllNodesWithText("Usar só cima e baixo").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theSummaryOfACopyWarnsBeforeTurningItOn() = onScreen { screen, problems ->
        screen.state = AppUiState(AppScreen.PACE)
        screen.copy = PhraseFile(PhraseCopyUi(summary = PhraseCopySummary("2027-01-01", 1, 0, samePhrases = false, vertical)), {}, {}, {}, {})
        waitForIdle()
        onNodeWithText("Atenção: com o arquivo, o olhar fica só com cima e baixo.", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("Direções do olhar: de três lados para só cima e baixo.").performScrollTo().assertIsDisplayed()
        problems += readingProblems(scrolls = true)
    }

    @Test
    fun touchReachesEverythingFromThePanelAndThePause() = onScreen { screen, _ ->
        screen.state = state(AppScreen.QUICK_PANEL)
        waitForIdle()
        for (button in listOf("Frases", "Pausa", "Ajustes", "Sim", "Não")) onNodeWithText(button).performClick()
        screen.state = resume("Retomar: olhe para baixo duas vezes")
        waitForIdle()
        onNodeWithText("Retomar: olhe para baixo duas vezes").performClick()
        assertEquals(listOf(UiAction.Back, UiAction.Pause, UiAction.OpenPace, UiAction.Yes, UiAction.No, UiAction.Resume), screen.actions)
    }
}
