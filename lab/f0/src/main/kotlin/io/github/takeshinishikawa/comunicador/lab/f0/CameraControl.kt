package io.github.takeshinishikawa.comunicador.lab.f0

import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.vision.PipelineStats
import io.github.takeshinishikawa.comunicador.vision.perf.PipelineWindow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Coletas da tela ao vivo, contadas para quem mede (benchmark): cada coleta que começa ou termina (troca de
 * configuração, giro, segundo plano) muda a [Tick.generation]; os resultados contam dentro da geração. Só números.
 */
internal class CollectionProbe {
    data class Tick(val generation: Int, val frames: Int)

    private val _state = MutableStateFlow(Tick(0, 0))
    val state: StateFlow<Tick> = _state.asStateFlow()

    fun onCollectionStart() = _state.update { Tick(it.generation + 1, 0) }

    fun onCollectionEnd() = _state.update { Tick(it.generation + 1, 0) }

    fun onFrame() = _state.update { it.copy(frames = it.frames + 1) }
}

/** O que o benchmark (TK-039) controla na câmera da tela ao vivo, sem criar outra fonte nem outro Landmarker. */
internal interface BenchCameraControl {
    /** Liga a câmera com [config] (nova coleta) ou desliga (`null`, pausa entre configurações). */
    fun use(config: PipelineConfig?)

    val probe: CollectionProbe

    /** Janela de etapas de `:vision` (com [reset], zera e começa outra). */
    suspend fun window(reset: Boolean): PipelineWindow

    /** Contadores atuais do pipeline (descartes, resolução recebida, delegado efetivo). */
    fun stats(): PipelineStats
}
