package io.github.takeshinishikawa.comunicador.core.model

/**
 * Códigos de evento para `SafeLog` (AGENTS.md §1): o log só leva o código e números, nunca texto livre.
 * [code] é estável: nunca renumerar nem reaproveitar um código removido.
 *
 * Ao criar um código que leva números, documente aqui o significado e a unidade de `v1`…`v3`, seguindo a convenção
 * de métricas fracionárias de `SafeLog` (ms/µs inteiros, `fps × 100`, razões `× 10 000`). Ex.:
 * `PIPELINE_STEP_DOWN(v1 = fps × 100 medido, v2 = latência p95 em µs)`.
 */
enum class EventCode(val code: Int) {
    APP_STARTED(1),

    /** Exceção inesperada contida numa peça do app; as outras seguem. */
    APP_ERROR(2),

    /** Exceção que ninguém tratou, com a tela à vista: o processo encerra e a tela volta sozinha. */
    APP_CRASHED(3),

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

    /** Fala concluída. v1 = ms até a 1ª amostra audível, v2 = ms totais, v3 = motor que falou (`EngineKind.code` de `:voice`). */
    SPEECH_COMPLETED(51),

    /** Nenhum motor da cadeia falou. v1 = último motor tentado (`EngineKind.code`). */
    SPEECH_FAILED(52),

    /** Um motor da cadeia "nunca mudo" falhou e a vez passou ao próximo. v1 = motor (`EngineKind.code`), v2 = 1 falha, 2 watchdog. */
    SPEECH_ENGINE_FALLBACK(53),

    SWITCH_LONG_BLINK(60),

    /** G2P: símbolo de fonema fora do `phoneme_id_map` da voz (descartado). v1 = code point, v2 = posição no texto de fonemas. */
    G2P_UNKNOWN_PHONEME(70),
    ;

    companion object {
        /** Código numérico → [EventCode], ou `null` se desconhecido. */
        fun fromCode(code: Int): EventCode? = entries.firstOrNull { it.code == code }
    }
}
