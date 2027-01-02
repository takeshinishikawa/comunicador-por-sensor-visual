package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.BellState
import kotlinx.coroutines.flow.StateFlow

/**
 * Campainha (implementação em `:safety`; `FakeBell` em `:core:testing`). Toca no canal de alarme, repete até [silence] ou
 * até o teto e funciona em qualquer estado do app.
 *
 * **Thread:** qualquer uma; não bloqueia. **Erro:** nunca lança; o que aconteceu de fato aparece em [state].
 */
interface BellPort {
    val state: StateFlow<BellState>

    /** O som do [test] está no ar. Nunca junto de uma chamada em [state]. */
    val testing: StateFlow<Boolean>

    /**
     * Começa a chamada. Com uma em curso, entre repetições ([BellPhase.SILENT_WAIT][io.github.takeshinishikawa.comunicador.core.model.BellPhase.SILENT_WAIT])
     * soa já, sem mudar o início nem o teto; já soando, não faz nada.
     */
    fun ring()

    /** Encerra a chamada em curso, ou cala o teste. Sem nenhum dos dois, não faz nada. */
    fun silence()

    /**
     * Toca uma vez, por poucos segundos, o som da chamada, no canal dela, para quem cuida conferir que o ouve. Não é chamada: [state] não muda
     * e nada é gravado. [ring] no meio vira chamada na hora. Com uma chamada ou outro teste em curso, não faz nada.
     */
    fun test()
}

/**
 * Guarda o início da chamada em curso, para retomá-la se o app reabrir dentro do teto.
 * *Main-safe*; falha de leitura devolve `null` e falha de gravação não lança. `CancellationException` se propaga.
 */
interface BellSessionStore {
    /** Hora do dia (ms) em que a chamada começou, ou `null` se não há chamada em curso. */
    suspend fun load(): Long?

    /** `null` = não há mais chamada em curso. */
    suspend fun save(startedAtEpochMillis: Long?)
}
