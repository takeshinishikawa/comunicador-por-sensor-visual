package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

/** Disposição com letra de verdade: 6" em retrato e paisagem, fonte do sistema normal, 1,3× e 2×. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w1000dp-h1000dp-xhdpi")
class LayoutTest : UiHostTest() {
    private val available = GazeAvailability.Available

    private fun regions(labels: List<String>, titles: List<String>) =
        listOf(Direction.LEFT, Direction.RIGHT, Direction.UP).mapIndexed { i, direction ->
            Region(direction, titles[i], labels.drop(i * 4).take(4).map { RegionItem(it, it) })
        }

    private val short = regions(
        listOf("Água", "Dor", "Banheiro", "Frio", "Calor", "Respirar", "Desconforto", "Espera", "Sentimentos", "Mudar posição", "Chamar ajuda", "Algo errado"),
        listOf("Corpo", "Conforto", "Pessoas"),
    )
    private val long = regions(
        listOf(
            "Fale comigo, não sobre mim", "Quero mudar de posição", "Preciso ir ao banheiro", "Ajustar a máscara",
            "Desconforto no travesseiro", "Quero ficar sem companhia", "Está muito quente aqui", "Preciso de aspiração",
            "Repita o que você disse", "Estou pensando, espere", "Chame minha família agora", "Algo errado, venha rápido",
        ),
        listOf("Corpo e respiração", "Conforto no quarto", "Conversa e pedidos de ajuda"),
    )

    /** Como a sessão manda dentro de um nível: pedaços sem nome e "Voltar" como item de BAIXO. */
    private val inside = long.map { it.copy(title = "") } + Region(Direction.DOWN, "Voltar", listOf(RegionItem("@voltar", "Voltar")))

    /** Mostra cada caso em cada tamanho e escala, com o aviso já fechado ou, com [notice], aberto. */
    private fun forEachCase(
        cases: Map<String, AppUiState>,
        scales: List<Float> = listOf(1f, 1.3f),
        notice: Boolean = false,
        check: ComposeUiTest.() -> List<String>,
    ) = runComposeUiTest {
        var phone by mutableStateOf(PORTRAIT)
        var scale by mutableStateOf(1f)
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES))
        val problems = mutableListOf<String>()
        setContent { Phone(phone, scale) { ComunicadorScreen(state, {}, "0.1.7") } }
        if (!notice) onNodeWithText("Entendi").performClick()
        for (size in listOf(PORTRAIT, LANDSCAPE)) for (fontScale in scales) for ((name, case) in cases) {
            phone = size
            scale = fontScale
            state = case
            waitForIdle()
            problems += check().map { "$name, $size, fonte $fontScale×: $it" }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    private fun ComposeUiTest.bounds(description: String): Rect =
        onNodeWithContentDescription(description, substring = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun twelvePhrasesAreWholeAndTouchable() = forEachCase(
        mapOf(
            "12 curtas" to AppUiState(AppScreen.PHRASES, short, gaze = available),
            "12 longas" to AppUiState(AppScreen.PHRASES, long, gaze = available),
            "12 longas como a sessão manda" to AppUiState(AppScreen.PHRASES, inside, gaze = available, breadcrumb = listOf("Dor")),
            "destaque sem rosto" to AppUiState(
                AppScreen.PHRASES, short, gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE), highlightText = "Dor forte na barriga",
            ),
            "12 longas com caminho, fala e campainha" to AppUiState(
                AppScreen.PHRASES, long, SelectionProgress(Direction.LEFT, 0.6f, armed = true), BellState(BellPhase.RINGING, 1L),
                gaze = available, speaking = "Água", breadcrumb = listOf("Dor", "Onde dói?", "Barriga"),
            ),
            "12 curtas com texto em destaque" to AppUiState(
                AppScreen.PHRASES, short, gaze = available, speaking = "Dor forte na barriga", highlightText = "Dor forte na barriga",
            ),
        ),
    ) { readingProblems() }

    @Test
    fun everyReasonForTheGazeBeingOffFitsOnEveryScreen() {
        val reasons = GazeUnavailableReason.entries.map { GazeAvailability.Unavailable(it) }
        val cases = listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE).flatMap { screen ->
            (reasons + GazeAvailability.Starting).map { gaze -> "$screen $gaze" to AppUiState(screen, short, gaze = gaze) }
        }
        forEachCase(cases.toMap()) { readingProblems() }
    }

    @Test
    fun theOtherScreensAreWholeToo() = forEachCase(
        YesNoMapping.entries.associate {
            "painel $it" to AppUiState(AppScreen.QUICK_PANEL, gaze = available, bellHold = BellHold(0.5f), settings = AppSettings(yesNo = it))
        } + mapOf(
            "pausa" to AppUiState(AppScreen.PAUSE, gaze = available),
            "pausa com campainha" to AppUiState(AppScreen.PAUSE, bell = BellState(BellPhase.SILENT_WAIT, 1L), gaze = available),
        ) + (Direction.entries - Direction.UNKNOWN).associate {
            "calibração $it" to AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(it, "Olhe para o ponto até ele mudar de lugar"))
        },
        scales = listOf(1f, 1.3f, 2f),
    ) { readingProblems() }

    /** Não rola: quem não vê o fim do aviso não sabe que falta ler. */
    @Test
    fun theNoticeIsWholeWithoutScrolling() = forEachCase(
        mapOf("aviso" to AppUiState(AppScreen.PHRASES, short, gaze = available)),
        scales = listOf(1f, 1.3f, 2f),
        notice = true,
    ) {
        onNodeWithText(NOTICE_TEXT).assertIsDisplayed()
        readingProblems()
    }

    /** Ritmo e resultado da calibração podem rolar; cada texto e botão, trazido à vista, está inteiro. */
    @Test
    fun paceAndCalibrationResultAreWholeWhenScrolled() = forEachCase(
        mapOf(
            "ritmo" to AppUiState(AppScreen.PACE, gaze = available),
            "calibração começando" to AppUiState(AppScreen.CALIBRATION),
            "calibração com lados fracos" to AppUiState(
                AppScreen.CALIBRATION,
                calibration = CalibrationUi(null, "Pronto. O olhar para cima e para baixo saiu fraco.", weakSides = setOf(Direction.UP, Direction.DOWN)),
            ),
            "calibração falhou" to AppUiState(
                AppScreen.CALIBRATION,
                calibration = CalibrationUi(
                    null, "Não consegui ver seus olhos. Ajuste a luz e a posição do celular.", failed = true,
                    weakSides = setOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT),
                ),
            ),
        ),
        scales = listOf(1f, 1.3f, 2f),
    ) { readingProblems(scrolls = true) }

    @Test
    fun eachRegionIsOnItsSideAndTheMiddleStaysEmpty() = forEachCase(
        mapOf(
            "frases" to AppUiState(AppScreen.PHRASES, long, gaze = available, breadcrumb = listOf("Dor")),
            "painel" to AppUiState(AppScreen.QUICK_PANEL, gaze = available),
        ),
    ) {
        val problems = mutableListOf<String>()
        fun expect(ok: Boolean, what: String) { if (!ok) problems += what }
        val middle = onNodeWithTag(CENTER_TAG).fetchSemanticsNode().boundsInRoot
        val left = bounds("Esquerda: ")
        val right = bounds("Direita: ")
        val up = bounds("Cima: ")
        val down = bounds("Baixo: ")
        expect(left.right <= middle.left && right.left >= middle.right, "lados")
        expect(up.bottom <= middle.top && down.top >= middle.bottom, "cima e baixo")
        expect(up.bottom <= left.top && left.width > middle.width, "tamanhos")
        onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
            expect(!it.boundsInRoot.overlaps(middle), "alvo de toque no meio: ${it.config}")
        }
        problems
    }

    @Test
    fun theLayoutDoesNotJumpWhenTheFaceIsLostOrTheSpeechStarts() = runComposeUiTest {
        var state by mutableStateOf(AppUiState(AppScreen.PHRASES, short, gaze = available))
        setContent { Phone(PORTRAIT, 1.3f) { ComunicadorScreen(state, {}, "0.1.7") } }
        onNodeWithText("Entendi").performClick()
        val phrases = state
        for (start in listOf(phrases, phrases.copy(highlightText = "Dor forte na barriga"))) {
            state = start
            waitForIdle()
            val before = bounds("Esquerda: ")
            listOf(
                start.copy(gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)),
                start.copy(speaking = "Água"),
                start.copy(bellHold = BellHold(0.3f)),
                start.copy(progress = SelectionProgress(armed = true)),
            ).forEach {
                state = it
                waitForIdle()
                assertTrue(before == bounds("Esquerda: "), "pulou com $it")
            }
        }
    }

    /** O que não cabe nem na menor letra rola: nada some. */
    @Test
    fun hugeLabelsScrollInsteadOfBeingCut() {
        val huge = long.map { region -> region.copy(items = region.items.map { it.copy(label = it.label + ", por favor, o mais rápido que você puder") }) }
        forEachCase(mapOf("enormes" to AppUiState(AppScreen.PHRASES, huge, gaze = available)), scales = listOf(2f)) {
            var scrolled = 0
            huge.flatMap { it.items }.forEach {
                val inScroll = hasText(it.label) and hasAnyAncestor(hasScrollAction())
                if (onAllNodes(inScroll).fetchSemanticsNodes().isNotEmpty()) {
                    onNodeWithText(it.label).performScrollTo()
                    scrolled++
                }
                onNodeWithText(it.label).assertIsDisplayed()
            }
            if (scrolled == 0) listOf("nada rolou: o caso não testa o que diz") else emptyList()
        }
    }
}
