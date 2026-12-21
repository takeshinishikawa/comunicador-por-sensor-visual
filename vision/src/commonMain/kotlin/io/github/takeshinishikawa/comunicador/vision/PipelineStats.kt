package io.github.takeshinishikawa.comunicador.vision

import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate

/**
 * Contadores do pipeline de câmera para o laboratório (só números; nada do quadro). Contagens desde o início da coleta.
 *
 * @property inFlight quadros enviados ao Landmarker sem resultado ainda (0 ou 1).
 * @property droppedBusy quadros fechados na hora porque havia um em voo.
 * @property droppedRate quadros fechados pelo limitador de taxa.
 * @property staleReleases quadros liberados por prazo (resultado nunca veio).
 * @property outOfOrder resultados descartados por chegarem fora de ordem.
 * @property bitmapFallbacks quadros convertidos pelo caminho lento (formato de plano inesperado).
 * @property frameWidth largura do quadro analisado (antes da rotação); [rotationDegrees] rotação do quadro.
 */
data class PipelineStats(
    val inFlight: Int,
    val admitted: Long,
    val droppedBusy: Long,
    val droppedRate: Long,
    val staleReleases: Long,
    val outOfOrder: Long,
    val errors: Long,
    val bitmapFallbacks: Long,
    val frameWidth: Int,
    val frameHeight: Int,
    val rotationDegrees: Int,
    val delegate: InferenceDelegate,
) {
    companion object {
        val EMPTY: PipelineStats = PipelineStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, InferenceDelegate.CPU)
    }
}
