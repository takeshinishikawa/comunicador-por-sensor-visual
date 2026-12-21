package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.EventCode

/**
 * Log seguro (AGENTS.md §1): **só [EventCode] + números**. Não há parâmetro de texto de propósito — texto livre
 * (frases, nomes, mensagens de exceção, dados do rosto) não compila. `SafeLogSignatureTest` (jvmTest) falha se
 * alguém acrescentar um.
 *
 * **Thread:** seguro para qualquer thread, não bloqueia (pode descartar sob carga). **Erro:** nunca lança.
 * Valores ausentes = 0.
 */
interface SafeLog {
    fun event(code: EventCode, v1: Long = 0, v2: Long = 0, v3: Long = 0)
}
