package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Campainha da barra fixa. Enquanto a chamada está ativa vira "Silenciar", nas repetições e entre elas (não pisca).
 * @param holdFraction andamento do gesto do olhar; 0 = sem gesto.
 */
@Composable
fun BellButton(active: Boolean, holdFraction: Float, onRing: () -> Unit, onSilence: () -> Unit, modifier: Modifier = Modifier) {
    GazeTarget(
        fraction = if (active) 0f else holdFraction,
        tone = Tone.BELL,
        onClick = if (active) onSilence else onRing,
        modifier = modifier,
        description = if (active) "Silenciar a campainha" else "Tocar a campainha",
        progressText = "continue olhando para cima",
    ) {
        FitText(if (active) "Silenciar" else "Campainha", Tone.BELL, Modifier.fillMaxSize())
    }
}

/** Botão de apoio, só por toque. [modifier] precisa limitar largura e altura. */
@Composable
fun BarButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.QUIET,
    description: String? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(tone.background.toColor())
            .border(1.dp, OUTLINE.toColor(), shape)
            .semantics { if (description != null) contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        FitText(text, tone, Modifier.fillMaxSize(), maxSp = 18)
    }
}

/**
 * Faixa de estado do olhar, presente em toda tela e sempre do mesmo tamanho, para o resto não pular quando o rosto some.
 * @param fraction andamento do gesto da campainha, que aparece aqui porque a pessoa está olhando para cima.
 * @param onClick `null` = só informa.
 */
@Composable
fun StatusStrip(line: StatusLine, fraction: Float, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    val shown = rememberSteadyFraction(fraction)
    Row(
        modifier = modifier
            .clip(shape)
            .background(line.tone.background.toColor())
            .drawBehind {
                drawRect(line.tone.fill.toColor(), size = Size(size.width * shown.value, size.height))
            }
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (line.aboutGaze) GazeMark(line.gazeOn, line.tone)
        FitText(line.text, line.tone, Modifier.weight(1f).fillMaxHeight(), maxSp = 16, textAlign = TextAlign.Start)
    }
}

/** Olhar ligado = círculo cheio; desligado = anel riscado. */
@Composable
private fun GazeMark(on: Boolean, tone: Tone) {
    Canvas(Modifier.size(16.dp)) {
        val color = tone.content.toColor()
        if (on) {
            drawCircle(color)
        } else {
            val stroke = 2.dp.toPx()
            drawCircle(color, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
            drawLine(color, Offset(0f, size.height), Offset(size.width, 0f), stroke)
        }
    }
}
