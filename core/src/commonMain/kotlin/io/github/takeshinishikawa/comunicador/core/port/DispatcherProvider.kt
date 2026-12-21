package io.github.takeshinishikawa.comunicador.core.port

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Dispatchers injetados (nunca `Dispatchers.*` direto no domínio), para os testes trocarem por um de teste.
 *
 * **Contrato:** [pipeline] executa uma tarefa por vez (ex.: `default.limitedParallelism(1)`, ADR-010), então o estado
 * da máquina de seleção não precisa de trava. [io] é só para disco. Propriedades estáveis (mesma instância sempre);
 * nunca lançam.
 */
interface DispatcherProvider {
    val main: CoroutineDispatcher
    val default: CoroutineDispatcher
    val io: CoroutineDispatcher
    val pipeline: CoroutineDispatcher
}
