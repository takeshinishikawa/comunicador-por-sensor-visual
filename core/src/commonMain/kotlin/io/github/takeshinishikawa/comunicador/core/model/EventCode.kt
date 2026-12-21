package io.github.takeshinishikawa.comunicador.core.model

/**
 * Códigos de evento para `SafeLog` (AGENTS.md §1): o log só leva o código e números, nunca texto livre.
 * [code] é estável: nunca renumerar nem reaproveitar um código removido.
 */
enum class EventCode(val code: Int) {
    APP_STARTED(1),

    CAMERA_OPENED(10),
    CAMERA_CLOSED(11),
    CAMERA_ERROR(12),

    LANDMARKER_CREATED(20),
    LANDMARKER_RECREATED(21),
    LANDMARKER_ERROR(22),
    LANDMARKER_GPU_FALLBACK(23),

    FACE_LOST(30),
    FACE_FOUND(31),

    PIPELINE_STEP_DOWN(40),
    PIPELINE_STEP_UP(41),
    THERMAL_STATUS(42),

    SPEECH_STARTED(50),
    SPEECH_COMPLETED(51),
    SPEECH_FAILED(52),

    SWITCH_LONG_BLINK(60),
    ;

    companion object {
        /** Código numérico → [EventCode], ou `null` se desconhecido. */
        fun fromCode(code: Int): EventCode? = entries.firstOrNull { it.code == code }
    }
}
