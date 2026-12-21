package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.EventCode

/**
 * Log seguro (AGENTS.md §1): **só [EventCode] + números**. Não há parâmetro de texto de propósito — texto livre
 * (frases, nomes, mensagens de exceção, dados do rosto) não compila. `SafeLogSignatureTest` (jvmTest) falha se
 * alguém acrescentar um.
 *
 * **Thread:** seguro para qualquer thread, não bloqueia (pode descartar sob carga). **Erro:** nunca lança.
 * Valores ausentes = 0.
 *
 * **Métricas fracionárias** (só há `Long`): escale para inteiro, com a unidade no nome do valor documentado no
 * [EventCode]. Convenção:
 * - tempo: `ms` inteiros para latências de UI/voz; `µs` inteiros para etapas do pipeline por quadro (< 1 ms importa);
 *   nunca `ns` de relógio absoluto (só durações);
 * - taxas: `fps × 100` (ex.: 29,97 fps → `2997`);
 * - razões/proporções em 0…1: `× 10 000` (pontos-base; ex.: 0,1234 → `1234`);
 * - temperatura/estado térmico: o código inteiro da plataforma, sem conversão;
 * - arredonde para o inteiro mais próximo; valor não disponível = 0 (por isso escalas não usam 0 como valor válido
 *   quando a ausência importa: documente no [EventCode]).
 */
interface SafeLog {
    fun event(code: EventCode, v1: Long = 0, v2: Long = 0, v3: Long = 0)
}
