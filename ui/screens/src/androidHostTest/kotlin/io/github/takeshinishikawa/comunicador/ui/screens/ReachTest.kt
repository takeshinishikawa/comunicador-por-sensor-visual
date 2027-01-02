package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.PhraseCopyUi
import org.robolectric.annotation.Config
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Quantos arrastos (80% da área que rola) até cada ajuste, com letra normal e tudo ligado. Em pé, num A56 e em 360 dp: nenhum, na primeira tela
 * ou a um toque dela. Deitado, no máximo um. Antes das seções eram até 5 em pé e 10 deitado.
 */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w1000dp-h1000dp-xhdpi")
class ReachTest : UiHostTest() {
    private val first = listOf(
        "Editar frases", "Calibrar o olhar de novo", "Diminuir o tempo", "Aumentar o tempo", "Rápido", "Médio", "Calmo",
    ) + SettingsPart.SECTIONS.map { it.title }
    private val inside = mapOf(
        SettingsPart.VOICE to listOf("Testar a campainha", "Voz mais devagar", "Voz mais rápida", "Voz mais grave", "Voz mais aguda", "Voz normal"),
        SettingsPart.DIRECTIONS to listOf("Três lados", "Só cima e baixo", "Em cima e embaixo", "Nos lados"),
        SettingsPart.COPY to listOf("Salvar em arquivo", "Restaurar de um arquivo", "Esquecer palavras"),
        SettingsPart.PHONE to listOf("Fixar o app na tela", "Versão instalada", "Diagnóstico do app", "Créditos"),
    )

    @Test
    fun everythingIsAtMostOneTouchAwayWithoutDragging() = runComposeUiTest {
        var phone by mutableStateOf(PORTRAIT)
        setContent {
            Phone(phone, 1f) {
                ComunicadorScreen(
                    AppUiState(AppScreen.PACE, gaze = GazeAvailability.Available), {}, "0.1.7",
                    pin = ScreenPin(false) {}, copy = PhraseFile(PhraseCopyUi(), {}, {}, {}, {}),
                    voice = VoiceSetup("Voz em português: pronta.", false, null, 0, BellTestButton("Testar a campainha") {}) {},
                    diagnosis = DiagnosisSetup({ emptyList() }, { true }), credits = { emptyList() },
                )
            }
        }
        onNodeWithText("Entendi").performClick()
        val problems = mutableListOf<String>()
        for ((size, most) in listOf(DpSize(384.dp, 784.dp) to 0, PORTRAIT to 0, LANDSCAPE to 1)) {
            phone = size
            waitForIdle()
            fun check(where: String, names: List<String>) = names.forEach { name ->
                val (swipes, seen) = swipesTo(name)
                if (swipes > most) problems += "$size, $where, $name: $swipes arrastos, $seen"
            }
            check("primeira tela", first)
            for ((part, names) in inside) {
                openPart(part)
                check(part.title, names)
                onNodeWithText("Voltar aos ajustes").performClick()
                waitForIdle()
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n", prefix = "${problems.size} problemas\n"))
    }

    /** Conta a partir do alto: aqui ninguém rolou ainda. */
    private fun ComposeUiTest.swipesTo(name: String): Pair<Int, String> {
        val node = onAllNodes(hasText(name, substring = true) or hasContentDescription(name)).onFirst().fetchSemanticsNode()
        val scroll = generateSequence(node.parent) { it.parent }.first { SemanticsActions.ScrollBy in it.config }
        val view = scroll.size.height / density.density
        val bottom = (node.positionInRoot.y + node.size.height - scroll.positionInRoot.y) / density.density
        val swipes = if (bottom <= view) 0 else ceil((bottom - view) / (view * 0.8f)).toInt()
        return swipes to "termina em ${bottom.toInt()} de ${view.toInt()} dp"
    }
}
