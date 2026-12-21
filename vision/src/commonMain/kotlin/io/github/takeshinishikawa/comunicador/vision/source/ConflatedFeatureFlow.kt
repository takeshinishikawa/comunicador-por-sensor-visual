package io.github.takeshinishikawa.comunicador.vision.source

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow

/** Canal de saída entregue ao produtor de [conflatedFeatureFlow]. */
internal interface FeatureSink {
    /** Entrega o quadro mais recente; nunca bloqueia (coletor lento perde os antigos). */
    fun emit(features: FaceFeatures)

    /** Falha irrecuperável: encerra o fluxo com [FeatureSourceException]. */
    fun fail(code: EventCode)
}

/**
 * Fluxo frio de [FaceFeatures] com `Channel.CONFLATED` (ADR-010, arquitetura §4): coletar chama [start]; cancelar chama
 * o retorno de [start] (desliga). Nunca há fila crescente — produtor mais rápido que o coletor só substitui o valor.
 */
internal fun conflatedFeatureFlow(start: (FeatureSink) -> (() -> Unit)): Flow<FaceFeatures> = callbackFlow {
    val sink = object : FeatureSink {
        override fun emit(features: FaceFeatures) {
            trySend(features)
        }

        override fun fail(code: EventCode) {
            close(FeatureSourceException(code))
        }
    }
    val stop = start(sink)
    awaitClose { stop() }
}.buffer(Channel.CONFLATED)
