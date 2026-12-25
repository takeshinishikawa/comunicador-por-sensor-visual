package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** Com alvo na tela só há o alvo e a mensagem embaixo; sem alvo, ou quando falha, mensagem grande e o que dá para refazer. */
@Composable
internal fun CalibrationContent(calibration: CalibrationUi?, onAction: (UiAction) -> Unit, modifier: Modifier) {
    val step = calibration?.step
    if (calibration != null && step != null && !calibration.failed) {
        Collecting(step, calibration.message, modifier)
    } else {
        Outcome(calibration, onAction, modifier)
    }
}

/** A mensagem fica fora do meio e longe do alvo de cima: texto novo onde a pessoa olha estragaria a medida. */
@Composable
private fun Collecting(step: Direction, message: String, modifier: Modifier) {
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(16.dp)) {
            Canvas(
                Modifier
                    .size(56.dp)
                    .align(targetAlignment(step))
                    .semantics { contentDescription = targetDescription(step) },
            ) {
                val stroke = 4.dp.toPx()
                val color = Color(Tone.SCREEN.content)
                drawCircle(color, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
                drawCircle(color, radius = size.minDimension / 6)
            }
        }
        FitText(message, Tone.SCREEN, Modifier.fillMaxWidth().height(56.dp), maxSp = 18)
    }
}

@Composable
private fun Outcome(calibration: CalibrationUi?, onAction: (UiAction) -> Unit, modifier: Modifier) {
    val failed = calibration?.failed == true
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (failed) Text("Não deu certo", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(
            text = calibration?.message ?: "Preparando a calibração.",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        val button = Modifier.fillMaxWidth().height(64.dp)
        calibration?.weakSides.orEmpty().sorted().forEach { side ->
            BarButton("Refazer só o lado: ${sideName(side)}", { onAction(UiAction.RedoTarget(side)) }, button, Tone.WARNING)
        }
        if (failed) BarButton("Tentar de novo", { onAction(UiAction.StartCalibration) }, button, Tone.REGION)
        if (failed) Text("Se preferir, toque em Cancelar e use só o toque.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

private fun targetAlignment(step: Direction): Alignment = when (step) {
    Direction.UP -> Alignment.TopCenter
    Direction.DOWN -> Alignment.BottomCenter
    Direction.LEFT -> Alignment.CenterStart
    Direction.RIGHT -> Alignment.CenterEnd
    Direction.CENTER, Direction.UNKNOWN -> Alignment.Center
}

private fun sideName(side: Direction): String = when (side) {
    Direction.UP -> "cima"
    Direction.DOWN -> "baixo"
    Direction.LEFT -> "esquerda"
    Direction.RIGHT -> "direita"
    Direction.CENTER, Direction.UNKNOWN -> "meio"
}

internal fun targetDescription(step: Direction): String = when (step) {
    Direction.UP, Direction.DOWN -> "Olhe para ${sideName(step)}"
    Direction.LEFT, Direction.RIGHT -> "Olhe para a ${sideName(step)}"
    Direction.CENTER, Direction.UNKNOWN -> "Olhe para o meio"
}
