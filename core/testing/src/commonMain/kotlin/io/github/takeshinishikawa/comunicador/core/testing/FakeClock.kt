package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.port.Clock

/**
 * Relógio de tempo virtual: só anda quando o teste manda. Não é seguro entre threads (testes são de thread única).
 */
class FakeClock(startNanos: Long = 0L) : Clock {
    var currentNanos: Long = startNanos
        private set

    override fun nowNanos(): Long = currentNanos

    fun advanceNanos(nanos: Long) {
        require(nanos >= 0) { "relógio monotônico não volta" }
        currentNanos += nanos
    }

    fun advanceMillis(millis: Long): Unit = advanceNanos(millis * 1_000_000L)

    /** Põe o relógio em [nanos] (≥ atual). */
    fun setNanos(nanos: Long) {
        require(nanos >= currentNanos) { "relógio monotônico não volta" }
        currentNanos = nanos
    }
}
