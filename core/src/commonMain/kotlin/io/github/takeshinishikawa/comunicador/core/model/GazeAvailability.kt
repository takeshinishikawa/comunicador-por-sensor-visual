package io.github.takeshinishikawa.comunicador.core.model

/** Se o olhar está comandando. O toque e a campainha seguem valendo em qualquer estado (TK-079). */
sealed interface GazeAvailability {
    /** Câmera e modelo ainda abrindo. */
    data object Starting : GazeAvailability

    data object Available : GazeAvailability

    data class Unavailable(val reason: GazeUnavailableReason) : GazeAvailability
}

enum class GazeUnavailableReason {
    /** Modo seguro: o app falhou várias vezes seguidas e abriu sem a câmera, até alguém pedir (`UiAction.LeaveSafeMode`). Ganha de todos. */
    SAFE_MODE,
    NO_PERMISSION,
    CAMERA_ERROR,

    /** A câmera abriu, mas parou de entregar quadros. */
    NO_FRAMES,
    NO_FACE,
    NOT_CALIBRATED,

    /** O celular ou o rosto saiu do lugar da calibração: o meio poderia ser lido como um lado. */
    OUT_OF_PLACE,

    /** No lugar, mas sem prova de que o centro ainda é o da calibração: basta olhar para o meio da tela. */
    CENTER_CHECK,

    /** Desligado de propósito ([AccessMode.TOUCH_ONLY]). */
    TOUCH_ONLY,
}
