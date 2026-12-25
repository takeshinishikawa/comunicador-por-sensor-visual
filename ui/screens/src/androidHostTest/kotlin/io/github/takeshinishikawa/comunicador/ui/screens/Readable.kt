package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.ComunicadorTheme
import kotlin.test.assertTrue

/** Tela de 6" com barras do sistema de três botões descontadas: o pior caso dos aparelhos de teste. */
internal val PORTRAIT = DpSize(360.dp, 712.dp)
internal val LANDSCAPE = DpSize(712.dp, 336.dp)

/** Desenha num espaço exato e com a fonte do sistema em [fontScale]. */
@Composable
internal fun Phone(size: DpSize, fontScale: Float, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.size(size)) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ComunicadorTheme(content)
            }
        }
    }
}

/** Nenhum texto cortado, fora da tela ou com palavra partida; todo alvo de toque inteiro à mostra e com 48 dp ou mais. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.assertEverythingReadable(where: String) {
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
    assertTrue(texts.isNotEmpty(), "$where: nenhum texto")
    texts.forEach { node ->
        val layout = node.textLayout()
        val text = layout.layoutInput.text.text
        assertTrue(!layout.hasVisualOverflow, "$where: \"$text\" não coube")
        assertTrue(node.isWhole(), "$where: \"$text\" cortado (${node.boundsInRoot} de ${node.size})")
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            assertTrue(text[end - 1].isWhitespace() || text[end].isWhitespace(), "$where: palavra partida em \"$text\"")
        }
    }
    val min = with(density) { 48.dp.toPx() } - 1
    onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { node ->
        assertTrue(node.size.width >= min && node.size.height >= min, "$where: alvo pequeno ${node.config}")
        assertTrue(node.isWhole(), "$where: alvo cortado ${node.config}")
    }
}

internal fun SemanticsNode.textLayout(): TextLayoutResult {
    val results = mutableListOf<TextLayoutResult>()
    config[SemanticsActions.GetTextLayoutResult].action!!(results)
    return results.single()
}

private fun SemanticsNode.isWhole() = boundsInRoot.width >= size.width - 1 && boundsInRoot.height >= size.height - 1
