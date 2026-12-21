package io.github.takeshinishikawa.comunicador.core.port

/**
 * Relógio **monotônico** (não é hora do dia). Base dos carimbos de [io.github.takeshinishikawa.comunicador.core.model.FaceFeatures.tsNanos].
 *
 * **Thread:** seguro para qualquer thread, não bloqueia. **Erro:** nunca lança; nunca volta para trás.
 * Em testes, `FakeClock` de `:core:testing` (tempo virtual).
 */
fun interface Clock {
    fun nowNanos(): Long
}
