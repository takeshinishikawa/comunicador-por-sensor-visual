package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import kotlin.math.roundToInt

/** O que se pede a quem cuida, um de cada vez, na abertura. Depois disso a faixa de estado basta: nada cobre as frases. */
enum class InviteKind(val message: String, val action: String) {
    ALLOW_CAMERA(
        "Para escolher com o olhar, o app precisa usar a câmera da frente. A imagem serve só para ver para onde você olha: " +
            "não é gravada nem sai do celular.",
        "Permitir a câmera",
    ),
    UNBLOCK_CAMERA(
        "O celular está bloqueando a câmera para este app. Nos ajustes, toque em Permissões, depois em Câmera e em Permitir.",
        "Abrir os ajustes",
    ),
    CALIBRATE(
        "Para quem cuida: falta calibrar o olhar. Deixe o celular parado, de frente para a pessoa. A voz diz para onde olhar e " +
            "leva menos de meio minuto.",
        "Calibrar",
    ),
}

/** @param cameraBlocked o Android não mostra mais o pedido de permissão: só os ajustes resolvem. */
fun inviteFor(state: AppUiState, cameraBlocked: Boolean): InviteKind? = when (state.gaze) {
    GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION) ->
        if (cameraBlocked) InviteKind.UNBLOCK_CAMERA else InviteKind.ALLOW_CAMERA
    GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED) -> InviteKind.CALIBRATE
    else -> null
}

/** Os números do teste no aparelho, do jeito que a tela Ritmo mostra. */
fun GazeMeasurement.lines(): List<String> {
    val seconds = gazeMillis / 1_000
    return listOf(
        "Tempo com o olhar valendo: ${seconds / 60} min ${seconds % 60} s",
        "Escolhas pelo olhar: $selections; falas: $spoken; campainhas: $bells",
        "Distância do meio (0 = meio, 1 = borda): vertical ${decimal(medianVertical, 100)}, horizontal ${decimal(medianHorizontal, 100)}",
        "Quadros perto do meio na vertical: ${percent(centerShare)}",
        "Depois da correção do descanso: vertical ${decimal(medianVerticalUsed, 100)}; perto do meio ${percent(centerShareUsed)}",
        "Quadros por segundo: ${decimal(fps, 10)}",
        "Abertura do olho: ${levels(openness)}",
        "Piscar (eyeBlink): ${levels(eyeBlink)}",
        "Olho lido como fechado: ${percent(closedShare)} do tempo. Mais fechado = média de 1 s seguido.",
        "Conta desde o último Zerar, só nas frases, no sim ou não e na pausa. Não é gravada: some ao fechar o app.",
    )
}

private fun levels(lid: LidLevels?): String =
    "meio ${decimal(lid?.center, 100)}, baixo ${decimal(lid?.down, 100)}, mais fechado ${decimal(lid?.mostClosed, 100)}"

private fun percent(share: Float?): String = share?.let { "${(it * 100).roundToInt()}%" } ?: "–"

/** Com vírgula e 1 ou 2 casas ([scale] 10 ou 100), igual em qualquer idioma do celular. */
private fun decimal(value: Float?, scale: Int): String {
    if (value == null) return "–"
    val n = (value * scale).roundToInt()
    return "${n / scale},${(n % scale).toString().padStart(if (scale == 100) 2 else 1, '0')}"
}
