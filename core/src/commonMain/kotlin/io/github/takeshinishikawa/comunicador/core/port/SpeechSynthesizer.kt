package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.EventCode

/**
 * Síntese de voz offline (implementação em `:voice`; `FakeSpeechEngine` em `:core:testing`).
 *
 * **Thread:** `speak` é *main-safe* (a implementação troca para o próprio contexto). Uma fala por vez: um novo
 * `speak` interrompe o atual, que retorna [SpeechResult.Stopped]. [stop] pode ser chamado de qualquer thread e não
 * bloqueia.
 *
 * **Erro:** falhas esperadas (modelo ausente, áudio indisponível) não lançam: retornam [SpeechResult.Failed].
 * Cancelar a corrotina que chamou `speak` para o áudio e propaga `CancellationException`.
 *
 * **Privacidade:** o texto é frase do usuário — nunca registrar, gravar nem enviar (só [EventCode] em `SafeLog`).
 */
interface SpeechSynthesizer {
    /** Fala [text] e suspende até terminar, ser interrompida ou falhar. */
    suspend fun speak(text: String): SpeechResult

    /** Interrompe a fala atual, se houver. Idempotente. */
    fun stop()
}

/** Resultado de [SpeechSynthesizer.speak]. */
sealed interface SpeechResult {
    /** Fala concluída. Tempos medidos desde a chamada: primeiro áudio e fim. */
    data class Completed(val firstAudioMillis: Long, val totalMillis: Long) : SpeechResult

    /** Interrompida por [SpeechSynthesizer.stop] ou por outro `speak`. */
    data object Stopped : SpeechResult

    /** Falha esperada, identificada só por código. */
    data class Failed(val code: EventCode) : SpeechResult
}
