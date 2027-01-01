package io.github.takeshinishikawa.comunicador.ui.designsystem

import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason

/** O que a faixa de estado mostra. @property gazeOn muda o desenho ao lado do texto (cheio ou riscado), que só existe se [aboutGaze]. */
data class StatusLine(val text: String, val tone: Tone, val gazeOn: Boolean, val aboutGaze: Boolean = true)

/** Gesto da campainha primeiro, porque exige resposta imediata; depois o olhar indisponível; por fim a campainha. */
fun statusLine(gaze: GazeAvailability, holdingBell: Boolean, bellActive: Boolean): StatusLine = when {
    holdingBell -> StatusLine("Continue olhando para cima: campainha. Para cancelar, olhe para o meio.", Tone.BELL, true)
    gaze is GazeAvailability.Unavailable -> StatusLine(unavailableText(gaze.reason), Tone.WARNING, false)
    gaze == GazeAvailability.Starting -> StatusLine("Ligando a câmera. Você já pode usar o toque.", Tone.QUIET, false)
    bellActive -> StatusLine("Campainha tocando. Para parar, toque em Silenciar.", Tone.BELL, true)
    else -> StatusLine("Olhar ligado.", Tone.QUIET, true)
}

/** O motivo e o que fazer. O toque segue valendo em todos, e o texto diz isso. */
fun unavailableText(reason: GazeUnavailableReason): String = when (reason) {
    GazeUnavailableReason.SAFE_MODE ->
        "Olhar desligado: o app falhou várias vezes. Toque aqui para ligar de novo ou use o toque."
    GazeUnavailableReason.NO_PERMISSION ->
        "Olhar desligado: falta permitir a câmera. Libere nos ajustes do celular ou use o toque."
    GazeUnavailableReason.CAMERA_ERROR ->
        "Olhar desligado: a câmera não abriu. Feche outros aplicativos ou use o toque."
    GazeUnavailableReason.NO_FRAMES ->
        "Olhar desligado: a câmera parou. Feche e abra o aplicativo ou use o toque."
    GazeUnavailableReason.NO_FACE ->
        "Olhar parado: não vejo seu rosto. Fique de frente para a câmera ou use o toque."
    GazeUnavailableReason.NOT_CALIBRATED ->
        "Olhar desligado: falta calibrar. Toque aqui para calibrar ou use só o toque."
    GazeUnavailableReason.OUT_OF_PLACE ->
        "Olhar parado: o celular ou o rosto saiu do lugar. Use o toque."
    GazeUnavailableReason.CENTER_CHECK ->
        "Olhar parado: olhe para o meio da tela ou use o toque."
    GazeUnavailableReason.TOUCH_ONLY ->
        "Olhar desligado por escolha. Use o toque."
}
