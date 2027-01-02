package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.ComunicadorTheme

/** Tela de 6" com barras do sistema de três botões descontadas: o pior caso dos aparelhos de teste. */
internal val PORTRAIT = DpSize(360.dp, 712.dp)
internal val LANDSCAPE = DpSize(712.dp, 336.dp)

/** Um celular menor, ou com o "Zoom da tela" no máximo. Só as telas de quem cuida entram com ele. */
internal val SMALL = DpSize(320.dp, 620.dp)

/** Desenha num espaço exato e com a fonte do sistema em [fontScale]. As barras já saíram de [size]: não descontar de novo. */
@Composable
internal fun Phone(size: DpSize, fontScale: Float, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.size(size).consumeWindowInsets(WindowInsets.safeDrawing)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ComunicadorTheme(content)
            }
        }
    }
}

/**
 * O que está errado na tela, ou vazio: texto cortado, fora da tela ou com palavra partida; alvo de toque cortado ou com
 * menos de 48 dp (36 dp se é uma letra do teclado), ou sem nenhuma palavra para o leitor de tela dizer. Devolve em vez de falhar para uma rodada da CI mostrar todos os casos.
 *
 * @param scrolls esta tela pode rolar: traz à vista, antes de medir, o que está dentro de uma área que rola.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.readingProblems(scrolls: Boolean = false): List<String> {
    val problems = mutableListOf<String>()
    fun forEachInView(all: SemanticsNodeInteractionCollection, check: (SemanticsNode) -> Unit) =
        all.fetchSemanticsNodes().forEachIndexed { i, node ->
            val inScroll = generateSequence(node.parent) { it.parent }.any { SemanticsActions.ScrollBy in it.config }
            check(if (scrolls && inScroll) all[i].performScrollTo().fetchSemanticsNode() else node)
        }
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
    if (texts.fetchSemanticsNodes().isEmpty()) problems += "nenhum texto"
    forEachInView(texts) { node ->
        val layout = node.textLayout()
        val text = layout.layoutInput.text.text
        val size = layout.layoutInput.style.fontSize
        // `hasVisualOverflow` acusa toda linha única centralizada; aqui se mede a tinta: linhas dentro do espaço e texto até o fim.
        val last = layout.lineCount - 1
        val widest = (0..last).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        val inked = widest <= node.size.width + 1 && layout.getLineBottom(last) <= node.size.height + 1
        if (!inked || layout.getLineEnd(last) < text.length) problems += "\"$text\" ($size) não coube em ${node.size}"
        if (!node.isWhole()) problems += "\"$text\" ($size) cortado: ${node.boundsInRoot} de ${node.size}"
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            if (!text[end - 1].isWhitespace() && !text[end].isWhitespace()) problems += "palavra partida em \"$text\" ($size)"
        }
    }
    val min = with(density) { 48.dp.toPx() } - 1
    val key = with(density) { 36.dp.toPx() } - 1
    forEachInView(onAllNodes(hasClickAction())) { node ->
        val name = node.config.getOrNull(SemanticsProperties.ContentDescription) ?: node.config.getOrNull(SemanticsProperties.Text)
        val least = if (node.isLetter()) key else min
        // O leitor diz a descrição no lugar do texto: uma seta ou um "+" sem ela não dizem nada.
        if (!node.isLetter() && !WORD.containsMatchIn(name?.toString().orEmpty())) problems += "botão sem palavra: $name"
        if (node.size.width < least || node.size.height < least) problems += "alvo pequeno: $name ${node.size}"
        if (!node.isWhole()) problems += "alvo cortado: $name ${node.boundsInRoot} de ${node.size}"
    }
    return problems
}

internal fun SemanticsNode.textLayout(): TextLayoutResult {
    val results = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
    return results.single()
}

/** Da primeira tela dos Ajustes a [part], pelos botões que quem cuida toca. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.openPart(part: SettingsPart) {
    if (part !in SettingsPart.SECTIONS) openPart(SettingsPart.PHONE)
    onNodeWithText(part.title, substring = true).performScrollTo().performClick()
    settle()
}

/** De uma parte dos Ajustes à primeira tela, pelo botão do alto. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.backToSettings() {
    settle()
    onNodeWithText("Voltar aos ajustes").performClick()
    settle()
}

/** Passa o tempo em que a parte que acabou de aparecer ainda não aceita toque. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.settle() {
    waitForIdle()
    mainClock.advanceTimeBy(SETTLE_MILLIS + 100)
    waitForIdle()
}

/** A letra escrita, em dp, já com a fonte do sistema. */
internal fun SemanticsNode.letterDp(fontScale: Float): Float = textLayout().layoutInput.style.fontSize.value * fontScale

private val WORD = Regex("\\p{L}{2,}")

private fun SemanticsNode.isLetter() = config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.singleOrNull()?.isLetter() == true

private fun SemanticsNode.isWhole() = boundsInRoot.width >= size.width - 1 && boundsInRoot.height >= size.height - 1
