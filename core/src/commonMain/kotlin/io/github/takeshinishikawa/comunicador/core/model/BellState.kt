package io.github.takeshinishikawa.comunicador.core.model

enum class BellPhase {
    /** Nunca tocou ou já terminou, inclusive pelo teto de tempo. */
    IDLE,

    /** Som tocando agora. */
    RINGING,

    /** Entre duas repetições: sem som agora, mas a chamada continua até alguém silenciar ou o teto. */
    SILENT_WAIT,

    /** Alguém silenciou. */
    SILENCED,
}

/**
 * Estado da campainha (RF-32/33).
 * @property startedAtEpochMillis hora do dia em que esta chamada começou, para retomar após reabrir o app; `null` só em [BellPhase.IDLE].
 */
data class BellState(val phase: BellPhase = BellPhase.IDLE, val startedAtEpochMillis: Long? = null) {
    /** Chamada em curso: a tela mostra "Silenciar". */
    val isActive: Boolean get() = phase == BellPhase.RINGING || phase == BellPhase.SILENT_WAIT

    init {
        require((phase == BellPhase.IDLE) == (startedAtEpochMillis == null)) { "início e fase não combinam: $phase" }
    }
}
