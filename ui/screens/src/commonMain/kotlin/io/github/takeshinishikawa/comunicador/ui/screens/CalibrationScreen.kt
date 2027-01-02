package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.LookPoint
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import kotlinx.coroutines.flow.StateFlow

/** Com alvo na tela só há o alvo e a mensagem embaixo; sem alvo, ou quando falha, mensagem grande e o que dá para refazer. */
@Composable
internal fun CalibrationContent(
    calibration: CalibrationUi?,
    settings: AppSettings,
    placement: StateFlow<PositionUi?>?,
    landscape: Boolean,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
) {
    val step = calibration?.step
    if (calibration != null && step != null && !calibration.failed) {
        Collecting(step, calibration.message, modifier)
    } else if (calibration?.failed == true && placement != null) {
        // A posição ao vivo fica fora da rolagem e com o lugar guardado: ela muda, e os botões não.
        val gap = Arrangement.spacedBy(8.dp)
        if (landscape) {
            Row(modifier, horizontalArrangement = gap) {
                LivePlacement(placement, beside = false, Modifier.weight(0.36f).fillMaxHeight())
                Outcome(calibration, settings, MaterialTheme.typography.titleMedium, onAction, Modifier.weight(0.64f).fillMaxHeight())
            }
        } else {
            Column(modifier, verticalArrangement = gap) {
                LivePlacement(placement, beside = true, Modifier.fillMaxWidth().height(PLACEMENT_HEIGHT))
                Outcome(calibration, settings, MaterialTheme.typography.titleLarge, onAction, Modifier.fillMaxWidth().weight(1f))
            }
        }
    } else {
        Outcome(calibration, settings, MaterialTheme.typography.headlineSmall, onAction, modifier)
    }
}

/** A mensagem fica fora do meio e longe do alvo de cima: texto novo onde a pessoa olha estragaria a medida. */
@Composable
private fun Collecting(step: Direction, message: String, modifier: Modifier) {
    Column(modifier) {
        LookTarget(step, Modifier.fillMaxWidth().weight(1f))
        FitText(message, Tone.SCREEN, Modifier.fillMaxWidth().height(MESSAGE_HEIGHT), maxSp = 18)
    }
}

/** O ponto de [step] na área dos alvos: a tela inteira menos a mensagem de baixo ([MESSAGE_HEIGHT]). */
@Composable
internal fun LookTarget(step: Direction, modifier: Modifier) {
    Box(modifier.padding(16.dp)) {
        LookPoint(Modifier.align(targetAlignment(step)).semantics { contentDescription = targetDescription(step) })
    }
}

internal val MESSAGE_HEIGHT = 56.dp

@Composable
private fun Outcome(calibration: CalibrationUi?, settings: AppSettings, messageStyle: TextStyle, onAction: (UiAction) -> Unit, modifier: Modifier) {
    val failed = calibration?.failed == true
    Column(
        modifier = modifier.verticalScrollWithBar().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (failed) Text("Não deu certo", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(
            text = calibration?.message ?: "Preparando a calibração.",
            style = messageStyle,
            textAlign = TextAlign.Center,
        )
        val button = Modifier.fillMaxWidth().height(64.dp)
        calibration?.weakSides.orEmpty().sorted().forEach { side ->
            BarButton("Refazer só o lado: ${sideName(side)}", { onAction(UiAction.RedoTarget(side)) }, button, Tone.WARNING)
        }
        if (failed) BarButton("Tentar de novo", { onAction(UiAction.StartCalibration) }, button, Tone.REGION)
        if (offersVertical(calibration)) {
            BarButton("Usar só cima e baixo", { onAction(UiAction.UpdateSettings(settings.copy(directionMode = DirectionMode.TWO_VERTICAL))) }, button, Tone.REGION)
            Text(VERTICAL_WARNING, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Text(VERTICAL_NO_KEYBOARD, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        if (failed) Text("Se preferir, toque em Cancelar e use só o toque.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

/** Falhou, e só os lados que o modo só vertical não usa. Quem escolhe é quem cuida: o app só oferece. */
internal fun offersVertical(calibration: CalibrationUi?): Boolean =
    calibration?.failed == true && calibration.weakSides.isNotEmpty() && calibration.weakSides.none { it.isVertical }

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
