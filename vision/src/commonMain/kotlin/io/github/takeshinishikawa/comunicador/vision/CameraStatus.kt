package io.github.takeshinishikawa.comunicador.vision

/**
 * Estado da câmera frontal para a interface (TK-027, revisão): só um rótulo, nada do quadro.
 *
 * - [OFF]: sem coleta. [WAITING]: aguardando a câmera ficar livre (outro app com prioridade). [OPENING]/[OPEN]/[CLOSED]:
 *   ciclo normal.
 * - Erros: [IN_USE] (outro app usa a câmera ou limite de câmeras abertas), [DISABLED] (política do aparelho ou "Não
 *   perturbe"), [UNAVAILABLE] (sem câmera frontal ou falha ao ligar), [ERROR] (erro fatal ou de configuração). O CameraX
 *   tenta reabrir sozinho nos erros recuperáveis.
 */
enum class CameraStatus {
    OFF,
    WAITING,
    OPENING,
    OPEN,
    CLOSED,
    IN_USE,
    DISABLED,
    UNAVAILABLE,
    ERROR,
    ;

    val isError: Boolean get() = this == IN_USE || this == DISABLED || this == UNAVAILABLE || this == ERROR
}
