package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction

/** Menor lado de qualquer coisa tocável. */
val MIN_TOUCH: Dp = 48.dp

/** Menos só para letra de teclado, como nos teclados de celular: treze num lado não cabem com [MIN_TOUCH] numa tela de 6". */
val MIN_KEY: Dp = 36.dp

/**
 * Alvo do olhar e do toque: preenche de baixo para cima conforme [fraction], com uma linha clara na frente do
 * preenchimento, para o andamento não depender só de cor. O preenchimento passa por [SteadyFill].
 *
 * @param description o que o TalkBack lê; `null` = o texto de dentro.
 * @param progressText estado lido pelo TalkBack enquanto há preenchimento.
 */
@Composable
fun GazeTarget(
    fraction: Float,
    tone: Tone,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    progressText: String = "escolhendo",
    content: @Composable BoxScope.() -> Unit,
) {
    val shown = rememberSteadyFraction(fraction)
    val filling by remember { derivedStateOf { shown.value > 0f } }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(tone.background.toColor())
            .drawBehind {
                val height = size.height * shown.value
                if (height <= 0f) return@drawBehind
                val top = size.height - height
                drawRect(tone.fill.toColor(), topLeft = Offset(0f, top), size = Size(size.width, height))
                drawLine(tone.content.toColor(), Offset(0f, top), Offset(size.width, top), strokeWidth = 4.dp.toPx())
            }
            .border(2.dp, OUTLINE.toColor(), shape)
            .semantics {
                if (description != null) contentDescription = description
                if (filling) stateDescription = progressText
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(CARD_PADDING),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** Fração mostrada, atualizada por quadro só enquanto difere de [target]. */
@Composable
internal fun rememberSteadyFraction(target: Float): State<Float> {
    val steady = remember { SteadyFill() }
    val shown = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(target) {
        while (steady.shown != target) {
            withFrameMillis { shown.floatValue = steady.update(target, it) }
        }
    }
    return shown
}

/** Seta cheia para um dos quatro lados; não desenha nada para o centro. */
@Composable
internal fun DirectionArrow(direction: Direction, tone: Tone, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val points = when (direction) {
            Direction.UP -> listOf(Offset(w / 2, 0f), Offset(w, h), Offset(0f, h))
            Direction.DOWN -> listOf(Offset(0f, 0f), Offset(w, 0f), Offset(w / 2, h))
            Direction.LEFT -> listOf(Offset(0f, h / 2), Offset(w, 0f), Offset(w, h))
            Direction.RIGHT -> listOf(Offset(0f, 0f), Offset(w, h / 2), Offset(0f, h))
            Direction.CENTER, Direction.UNKNOWN -> return@Canvas
        }
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            lineTo(points[1].x, points[1].y)
            lineTo(points[2].x, points[2].y)
            close()
        }
        drawPath(path, tone.content.toColor())
    }
}

/** Nome do lado, para textos e para o TalkBack. */
fun directionName(direction: Direction): String = when (direction) {
    Direction.UP -> "Cima"
    Direction.DOWN -> "Baixo"
    Direction.LEFT -> "Esquerda"
    Direction.RIGHT -> "Direita"
    Direction.CENTER -> "Meio"
    Direction.UNKNOWN -> "Lado desconhecido"
}

internal val CARD_PADDING = 6.dp
