package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.FaceMark

/** Ponto para a pessoa olhar: anel com o miolo cheio, num fundo próprio, para aparecer também em cima de um texto. Não recebe toque. */
@Composable
fun LookPoint(modifier: Modifier = Modifier) {
    Canvas(modifier.size(56.dp)) {
        val stroke = 4.dp.toPx()
        val color = Tone.SCREEN.content.toColor()
        drawCircle(Tone.SCREEN.background.toColor())
        drawCircle(color, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
        drawCircle(color, radius = size.minDimension / 6)
    }
}

/**
 * Onde pôr o celular: [mold] tracejado, [outline] do rosto em linha cheia e, na beirada, a seta para onde levar o **celular**. Cabe numa coluna
 * estreita: o rosto que sairia da área fica encostado na borda. Não recebe toque.
 */
@Composable
fun PlaceGuide(mold: FaceMark?, outline: FaceMark?, arrow: Direction?, modifier: Modifier = Modifier) {
    Box(modifier.clipToBounds()) {
        Canvas(Modifier.matchParentSize()) {
            // As frações são do lado menor da imagem; o rosto quase nunca passa do meio dela, então dá para ampliar.
            val unit = minOf(size.width * ZOOM, size.height)
            fun oval(mark: FaceMark, color: Long, stroke: Stroke) {
                val face = Size(mark.width * unit, mark.height * unit)
                val x = (center.x + mark.right * unit - face.width / 2).inside(size.width - face.width)
                val y = (center.y + mark.down * unit - face.height / 2).inside(size.height - face.height)
                drawOval(color.toColor(), Offset(x, y), face, style = stroke)
            }
            val dash = 5.dp.toPx()
            mold?.let { oval(it, Tone.SCREEN.content, Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))) }
            outline?.let { oval(it, OUTLINE, Stroke(4.dp.toPx())) }
        }
        val place = when (arrow) {
            Direction.UP -> Alignment.TopCenter
            Direction.DOWN -> Alignment.BottomCenter
            Direction.LEFT -> Alignment.CenterStart
            Direction.RIGHT -> Alignment.CenterEnd
            else -> null
        }
        if (arrow != null && place != null) DirectionArrow(arrow, Tone.WARNING, Modifier.align(place).padding(1.dp).size(ARROW))
    }
}

private fun Float.inside(room: Float) = coerceIn(0f, room.coerceAtLeast(0f))

private const val ZOOM = 1.4f
private val ARROW: Dp = 18.dp
