package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.PhraseText
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Draft
import io.github.takeshinishikawa.comunicador.core.ui.FaceMark
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopySummary
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorItem
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseForm
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w1000dp-h1000dp-xhdpi")
class MedidaA11yTest : UiHostTest() {
    private val ok = GazeAvailability.Available
    private val out = java.io.File("build/medida.txt").apply { parentFile.mkdirs() }
    private val zoom = DpSize(320.dp, 620.dp)
    private fun say(s: String) { out.appendText(s + "\n") }
    private fun line(label: String, spoken: String?, hidden: Boolean = false, fixed: Boolean = false) = PhraseEditorItem(
        label, label, spoken, hidden, isGroup = spoken == null, canEdit = spoken != null && !fixed, canHide = !hidden && !fixed, canMoveUp = true, canMoveDown = true)
    private fun editing(ui: PhraseEditorUi) = AppUiState(AppScreen.PHRASE_EDITOR, gaze = ok, editor = ui)
    private val regions = listOf(Direction.LEFT to "Corpo", Direction.RIGHT to "Conforto", Direction.UP to "Pessoas").mapIndexed { i, (d, t) ->
        Region(d, t, listOf("Água", "Dor", "Banheiro", "Frio", "Calor", "Respirar", "Desconforto", "Espera", "Sentimentos", "Mudar posição", "Chamar ajuda", "Algo errado").drop(i * 4).take(4).map { RegionItem(it, it) }) }
    private val cuidador = mapOf(
        "ritmo" to AppUiState(AppScreen.PACE, gaze = ok),
        "editor-lista" to editing(PhraseEditorUi(PhraseStorage.UNSAVED, "Desconforto", canAdd = true, moved = listOf("Estou pensando", "Repete", "Não sei", "Mudar posição"), saved = "Ajustar a máscara",
            items = listOf(line("Ajustar a máscara", "Preciso ajustar a máscara agora, por favor."), line("Coceira", "Estou com coceira.", hidden = true), line("Cabeça", null)))),
        "editor-form" to editing(PhraseEditorUi(PhraseStorage.READY, "Espera", form = PhraseForm("a", "Ajustar a máscara", "Preciso ajustar a máscara agora, por favor."))),
        "calibra-falhou" to AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(null, "Alguns lados ficaram fracos. Olhe bem para a borda da tela.", failed = true, weakSides = setOf(Direction.LEFT, Direction.RIGHT))),
        "frases" to AppUiState(AppScreen.PHRASES, regions, gaze = ok),
        "frases-falhou-voz" to AppUiState(AppScreen.PHRASES, regions, gaze = ok, highlightText = "Dor forte na barriga"),
        "sim-nao" to AppUiState(AppScreen.QUICK_PANEL, gaze = ok),
        "pausa" to AppUiState(AppScreen.PAUSE, gaze = ok),
    )
    private fun ComposeUiTest.texts(): Map<String, Float> {
        val all = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        return all.associate { n -> val l = n.textLayout().layoutInput; l.text.text.replace("\n", " ") to with(l.density) { l.style.fontSize.toDp().value } }
    }
    private fun ComposeUiTest.labels(name: String) {
        onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { n ->
            val c = n.config; val desc = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(); val text = c.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            say("ROTULO|$name|desc=$desc|texto=$text|edit=${c.getOrNull(SemanticsProperties.EditableText)}|papel=${c.getOrNull(SemanticsProperties.Role)}|sel=${c.getOrNull(SemanticsProperties.Selected)}|estado=${c.getOrNull(SemanticsProperties.StateDescription)}|viva=${c.getOrNull(SemanticsProperties.LiveRegion)}|desl=${SemanticsProperties.Disabled in c}")
        }
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes().forEach { n ->
            say("VIVA|$name|${n.config.getOrNull(SemanticsProperties.LiveRegion)}|${n.config.getOrNull(SemanticsProperties.ContentDescription)}|${n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }}") }
    }
    private fun measure(names: Map<String, AppUiState>, invite: Invite? = null, notice: Boolean = false, credits: List<Credit>? = null) = runComposeUiTest {
        var phone by mutableStateOf(PORTRAIT); var scale by mutableStateOf(1f); var state by mutableStateOf(names.values.first())
        val voice = VoiceSetup("Este celular não tem a voz em português. Sem ela, o comunicador só apita e mostra o texto. Toque em Baixar a voz e, na lista, escolha português (Brasil). Precisa de internet só para baixar.",
            missing = true, action = "Abrir os ajustes de voz", asked = 0, bell = BellTestButton("Não ouviu? Toque aqui para tocar mais alto.") {}) {}
        setContent { Phone(phone, scale) { ComunicadorScreen(state, {}, "0.1.265-ae066ce", invite, pin = ScreenPin(false) {}, copy = PhraseFile(PhraseCopyUi(), {}, {}, {}, {}), voice = voice, credits = credits?.let { c -> { c } },
            placement = MutableStateFlow(PositionUi("O celular está baixo ou inclinado. Se der, ponha na altura dos olhos, reto.", mold = FaceMark(0f, 0f, 0.29f, 0.41f)))) } }
        if (!notice) onNodeWithText("Entendi").performClick()
        if (credits != null) onNodeWithText("Créditos e licenças").performScrollTo().performClick()
        for ((name, s) in names) {
            state = s
            for (size in listOf(PORTRAIT, zoom, LANDSCAPE)) {
                phone = size; scale = 1f; waitForIdle(); val at1 = texts()
                if (size == PORTRAIT) labels(name)
                scale = 1.3f; waitForIdle(); val at13 = texts(); val p13 = readingProblems(scrolls = true)
                scale = 2f; waitForIdle(); val at2 = texts(); val p2 = readingProblems(scrolls = true)
                at1.forEach { (t, v) -> say("LETRA|$name|${size.width}|${"%.1f".format(v)}|${at13[t]?.let { "%.1f".format(it) }}|${at2[t]?.let { "%.1f".format(it) }}|${t.take(60)}") }
                p13.forEach { say("PROBLEMA|$name|${size.width}|1.3|$it") }; p2.forEach { say("PROBLEMA|$name|${size.width}|2.0|$it") }
            }
        }
    }
    @Test fun telas() = measure(cuidador)
    @Test fun aviso() = measure(mapOf("aviso" to AppUiState(AppScreen.PHRASES, regions, gaze = ok)), notice = true)
    @Test fun convite() = measure(mapOf("convite" to AppUiState(AppScreen.PHRASES, regions, gaze = GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED))),
        Invite("Para quem cuida: falta calibrar o olhar.", "Calibrar", {}, {}, showsPlacement = true, details = listOf("Prenda o celular num suporte firme, com cordão de segurança.", "Distância do rosto: 35 a 50 cm.")))
    @Test fun creditos() = measure(mapOf("creditos" to AppUiState(AppScreen.PACE, gaze = ok)), credits = listOf(
        Credit("AndroidX (Compose, CameraX, Media3 e outras)", "Apache-2.0", "Copyright 2019 The Android Open Source Project", "Telas, câmera e ligação com o Android.", "a")))
}
