package io.github.takeshinishikawa.comunicador.voice

import io.github.takeshinishikawa.comunicador.core.port.SpeechResult

/** Motor da cadeia "nunca mudo" (ADR-004), na ordem em que é tentado. [code] é estável (vai para o `SafeLog`). */
enum class EngineKind(val code: Int) {
    /** Voz embutida (Piper via ONNX Runtime). */
    EMBEDDED(1),

    /** `TextToSpeech` do sistema. */
    SYSTEM_TTS(2),

    /** Último recurso: texto em destaque + bipe. */
    TEXT_AND_BEEP(3),
}

/**
 * Um motor de fala da cadeia. Diferente de `SpeechSynthesizer` (a porta de `:core`), avisa **durante** a fala quando a
 * 1ª amostra ficou audível ([speak] chama `onFirstAudio`), o que o watchdog do [SpeechOrchestrator] precisa.
 *
 * **Contrato:** [speak] é *main-safe*, chama `onFirstAudio` no máximo uma vez (de qualquer thread) e devolve
 * `Completed`/`Stopped`/`Failed` sem lançar (exceto `CancellationException`); cancelar a corrotina para o áudio.
 * [stop] é idempotente, não bloqueia e pode ser chamado de qualquer thread.
 * **Privacidade:** o texto nunca é registrado, gravado nem enviado.
 */
interface SpeechEngine {
    val kind: EngineKind

    suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult

    fun stop()
}
