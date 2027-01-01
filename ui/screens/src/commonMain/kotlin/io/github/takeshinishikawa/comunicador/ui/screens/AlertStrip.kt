package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.StatusLine
import io.github.takeshinishikawa.comunicador.ui.designsystem.StatusStrip
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/**
 * Aviso do aparelho a quem cuida, no lugar da faixa de estado.
 * @property onTop ganha do estado do olhar; `false` = só quando a faixa diria que está tudo bem.
 * @property onFix tocar no aviso resolve; `null` = ele só informa. Fechar é sempre à parte.
 */
class AlertNotice(val message: String, val onTop: Boolean, val onFix: (() -> Unit)?, val onDismiss: () -> Unit)

/** O gesto da campainha ganha de todo aviso. */
internal fun AlertNotice.fits(state: AppUiState): Boolean {
    val allWell = !state.bell.isActive &&
        (state.gaze == GazeAvailability.Available || state.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY))
    return state.bellHold == null && (onTop || allWell)
}

@Composable
internal fun AlertStrip(alert: AlertNotice, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusStrip(StatusLine(alert.message, Tone.WARNING, gazeOn = false, aboutGaze = false), 0f, alert.onFix, Modifier.weight(1f).fillMaxHeight())
        BarButton("Fechar", alert.onDismiss, Modifier.width(64.dp).fillMaxHeight(), Tone.WARNING, "Fechar o aviso")
    }
}
