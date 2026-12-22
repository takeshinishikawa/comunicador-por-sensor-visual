package io.github.takeshinishikawa.comunicador.lab.f0

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction

/**
 * Fundo preto opaco (sem a imagem da câmera, para não distrair) com um ponto-alvo no centro ou junto a uma borda
 * (cima, baixo, esquerda, direita), [TARGET_MARGIN] para dentro da área segura. [content] desenha textos e botões.
 */
@Composable
internal fun TargetOverlay(target: Direction?, dim: Boolean = false, content: @Composable BoxScope.() -> Unit = {}) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            if (target != null && target != Direction.UNKNOWN) {
                val halfW = maxWidth / 2 - TARGET_MARGIN - DOT / 2
                val halfH = maxHeight / 2 - TARGET_MARGIN - DOT / 2
                val (dx, dy) = when (target) {
                    Direction.UP -> 0.dp to -halfH
                    Direction.DOWN -> 0.dp to halfH
                    Direction.LEFT -> -halfW to 0.dp
                    Direction.RIGHT -> halfW to 0.dp
                    else -> 0.dp to 0.dp
                }
                Dot(Modifier.align(Alignment.Center).offset(dx, dy), dim)
            }
            content()
        }
    }
}

@Composable
private fun Dot(modifier: Modifier, dim: Boolean) {
    Box(modifier = modifier.size(DOT).background(if (dim) Color(0xFF777777) else Color.White, CircleShape)) {
        Box(
            Modifier.align(Alignment.Center).size(DOT / 3)
                .background(if (dim) Color(0xFF444444) else Color(0xFFE53935), CircleShape),
        )
    }
}

private val DOT: Dp = 28.dp
private val TARGET_MARGIN: Dp = 24.dp
