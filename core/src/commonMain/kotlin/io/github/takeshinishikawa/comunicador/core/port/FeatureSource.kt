package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlinx.coroutines.flow.Flow

/**
 * Fonte de [FaceFeatures] por quadro. Implementação real em `:vision` (câmera + Landmarker); em testes,
 * `FakeFeatureSource` de `:core:testing` toca uma série `.ffs`.
 *
 * **Thread:** o fluxo é frio — coletar liga a fonte, cancelar a coleta desliga. Um coletor por vez. A emissão ocorre
 * no contexto da própria fonte (na câmera, `DispatcherProvider.pipeline`); o coletor não deve bloquear. Coletor lento
 * perde quadros antigos (só o mais recente importa, ADR-010); nunca há fila crescente.
 *
 * **Erro:** quadro sem rosto não é erro (emite `FaceFeatures.noFace`). Falha irrecuperável da fonte (câmera ocupada,
 * Landmarker não cria) encerra o fluxo com [FeatureSourceException]. Cancelamento propaga normalmente.
 */
interface FeatureSource {
    val features: Flow<FaceFeatures>
}

/** Falha irrecuperável de uma [FeatureSource]. Sem mensagem de texto: só o [code] (AGENTS.md §1). */
class FeatureSourceException(val code: EventCode) : Exception()
