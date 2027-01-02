package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import kotlin.math.roundToInt

/** O que se pede a quem cuida, um de cada vez, na abertura. Depois disso a faixa de estado basta: nada cobre as frases. */
enum class InviteKind(
    val step: InviteStep,
    val message: String,
    val action: String,
    val dismiss: String = "Agora não, usar o toque",
    /** Uma frase curta por linha, embaixo da mensagem. */
    val details: List<String> = emptyList(),
) {
    ALLOW_CAMERA(
        InviteStep.CAMERA,
        "Para escolher com o olhar, o app precisa usar a câmera da frente. A imagem serve só para ver para onde você olha: " +
            "não é gravada nem sai do celular.",
        "Permitir a câmera",
    ),
    UNBLOCK_CAMERA(
        InviteStep.CAMERA,
        "O celular está bloqueando a câmera para este app. Nos ajustes do celular, toque em Permissões, depois em Câmera e em Permitir.",
        "Abrir os ajustes do celular",
    ),
    DOWNLOAD_VOICE(
        InviteStep.VOICE,
        "Este celular não tem a voz em português. Sem ela, o comunicador só apita e mostra o texto. Toque em Baixar a voz e, na lista, " +
            "escolha português (Brasil). Precisa de internet só para baixar.",
        "Baixar a voz",
        "Agora não",
    ),
    INSTALL_VOICE(
        InviteStep.VOICE,
        "Este celular não tem a voz em português. Sem ela, o comunicador só apita e mostra o texto. Toque em Abrir a loja e instale o " +
            "app de voz do Google. Depois volte aqui.",
        "Abrir a loja",
        "Agora não",
    ),
    CHECK_VOICE(
        InviteStep.VOICE,
        "A voz do celular não respondeu. Toque em Abrir os ajustes de voz e veja se há um mecanismo escolhido.",
        "Abrir os ajustes de voz",
        "Agora não",
    ),
    CALIBRATE(
        InviteStep.CALIBRATE,
        "Para quem cuida: falta calibrar o olhar.",
        "Calibrar",
        // O texto da fixação espera a revisão de terapeuta ocupacional ou fono.
        details = listOf(
            "Prenda o celular num suporte firme, com cordão de segurança.",
            "Nunca no corpo, no travesseiro nem em cima do rosto.",
            "Distância do rosto: 35 a 50 cm.",
            "Deixe a luz de frente para a pessoa, não atrás dela.",
            "A voz diz para onde olhar e leva menos de meio minuto.",
        ),
    ),
}

/** Na ordem em que se pede: a calibração fala, então a voz vem antes dela. */
enum class InviteStep { CAMERA, VOICE, CALIBRATE }

/** O que dizer, no convite e nos Ajustes, a quem precisa resolver a voz; `null` = nada a resolver. */
val VoiceState.invite: InviteKind?
    get() = when (this) {
        VoiceState.CHECKING, VoiceState.READY -> null
        VoiceState.TO_DOWNLOAD -> InviteKind.DOWNLOAD_VOICE
        VoiceState.TO_INSTALL -> InviteKind.INSTALL_VOICE
        VoiceState.NOT_ANSWERING -> InviteKind.CHECK_VOICE
    }

/** O mesmo em poucas palavras, para o botão da seção nos Ajustes: só falta a voz que um motor respondeu que não tem. */
val VoiceState.problem: String?
    get() = when (this) {
        VoiceState.CHECKING, VoiceState.READY -> null
        VoiceState.TO_DOWNLOAD, VoiceState.TO_INSTALL -> "falta a voz"
        VoiceState.NOT_ANSWERING -> "a voz não respondeu"
    }

/**
 * O convite de agora. O de calibrar espera a conferência da voz, para um não tomar o lugar do outro.
 *
 * @param cameraBlocked o Android não mostra mais o pedido de permissão: só os ajustes resolvem.
 * @param closed o que não se pede mais nesta abertura.
 */
fun inviteFor(state: AppUiState, cameraBlocked: Boolean, voice: VoiceState = VoiceState.READY, closed: Set<InviteStep> = emptySet()): InviteKind? {
    val forVoice = voice.invite?.takeIf { InviteStep.VOICE !in closed }
    return when (state.gaze) {
        GazeAvailability.Unavailable(GazeUnavailableReason.NO_PERMISSION) -> when {
            InviteStep.CAMERA in closed -> forVoice
            cameraBlocked -> InviteKind.UNBLOCK_CAMERA
            else -> InviteKind.ALLOW_CAMERA
        }
        GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED) ->
            forVoice ?: InviteKind.CALIBRATE.takeIf { it.step !in closed && (voice != VoiceState.CHECKING || InviteStep.VOICE in closed) }
        else -> null
    }
}

/** Os passos fechados depois de dispensar [kind]. Sem outro convite já à espera, nenhum mais: ele cobriria as frases no meio do uso. */
fun closedAfter(kind: InviteKind, state: AppUiState, cameraBlocked: Boolean, voice: VoiceState, closed: Set<InviteStep>): Set<InviteStep> {
    // Quem não quer a câmera não vai calibrar.
    val now = closed + kind.step + if (kind.step == InviteStep.CAMERA) setOf(InviteStep.CALIBRATE) else emptySet()
    return if (inviteFor(state, cameraBlocked, voice, now) == null) InviteStep.entries.toSet() else now
}

/** Os números do teste no aparelho, do jeito que a tela Ajustes mostra. */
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
internal fun decimal(value: Float?, scale: Int): String {
    if (value == null) return "–"
    val n = (value * scale).roundToInt()
    return "${n / scale},${(n % scale).toString().padStart(if (scale == 100) 2 else 1, '0')}"
}
