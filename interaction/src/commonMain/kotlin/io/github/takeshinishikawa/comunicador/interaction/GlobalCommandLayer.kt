package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction

/** Tempos do gesto "cima sustentado", contados desde que o olhar chegou firme em CIMA. */
internal data class GestureTimes(
    /** Abre o Painel rápido; `null` = esta tela não o abre. */
    val panelMillis: Long?,
    /** A partir daqui a tela mostra o progresso da campainha. */
    val showFromMillis: Long,
    /** Toca a campainha; `null` = ela já está soando. */
    val ringMillis: Long?,
)

/**
 * Gesto global "cima sustentado" (TK-088, arquitetura §3.1): vale em qualquer tela, por cima das escolhas comuns.
 *
 * - O tempo é **contínuo**: qualquer outra direção cancela, sem decaimento.
 * - Conta do primeiro quadro forte e recomeça quando o olhar enfraquece ([GazeStrength]): uma olhada curta não se soma ao
 *   repouso de antes ou de depois.
 * - Só começa com o olhar armado (passou pelo centro), para quem descansa olhando para cima não chamar ninguém; depois de
 *   começar, uma escolha feita por CIMA no caminho não o interrompe.
 * - O olhar que já falou algo ([spoke]) precisa de mais [SPOKE_EXTRA_MILLIS]: quem disse "Sim" e espera a voz acabar não está chamando.
 * - Toca uma vez por gesto. O gesto que pegou a campainha soando também não toca: é preciso sair de CIMA e voltar.
 */
internal class GlobalCommandLayer {
    enum class Event { OPEN_PANEL, RING }

    /** Gesto em curso: o olhar está em CIMA desde que saiu armado do centro. */
    var active = false
        private set
    private var panelDone = false
    private var ringDone = false
    private var lookNanos = 0L // desde que CIMA começou, fraco ou forte
    private var heldNanos = 0L // desde que está forte
    private var extraMillis = 0L
    private var ringNanos = 0L

    /** O olhar segue a caminho da campainha: nada deve interrompê-lo. */
    val pending: Boolean get() = heldNanos > 0L && !ringDone && heldNanos < ringNanos
    private val strength = GazeStrength(minRecent = MIN_STRENGTH)

    /** Progresso até a campainha (0..1); `null` = nada a mostrar. */
    var ringFraction: Float? = null
        private set

    fun cancel() {
        active = false
        panelDone = false
        ringDone = false
        lookNanos = 0L
        heldNanos = 0L
        extraMillis = 0L
        ringFraction = null
    }

    /** A escolha que este mesmo olhar fez no caminho falou algo. */
    fun spoke() {
        if (active) extraMillis = SPOKE_EXTRA_MILLIS
    }

    fun onSample(gaze: Direction, strength: Float, dtNanos: Long, armed: Boolean, times: GestureTimes): Event? {
        if (gaze != Direction.UP || (!active && !armed)) {
            cancel()
            return null
        }
        active = true
        ringFraction = null
        lookNanos += dtNanos
        this.strength.add(strength, dtNanos, minOf(lookNanos, (times.ringMillis?.plus(extraMillis) ?: times.showFromMillis) * NANOS_PER_MILLI))
        heldNanos = if (this.strength.hasFaded || (heldNanos == 0L && strength < MIN_STRENGTH)) 0L else heldNanos + dtNanos
        if (heldNanos == 0L) return null
        val strong = this.strength.isEnough
        val from = times.showFromMillis * NANOS_PER_MILLI
        val ring = times.ringMillis?.let { (it + extraMillis) * NANOS_PER_MILLI }
        ringNanos = ring ?: 0L
        if (ring == null) ringDone = true // silenciar com o olhar ainda em CIMA não toca de novo
        if (ring != null && !ringDone && heldNanos >= from) {
            ringFraction = ((heldNanos - from).toFloat() / (ring - from)).coerceAtMost(1f) * this.strength.ratio
            if (strong && heldNanos >= ring) {
                ringDone = true
                return Event.RING
            }
        }
        if (strong && !panelDone && times.panelMillis != null && heldNanos >= times.panelMillis * NANOS_PER_MILLI) {
            panelDone = true
            return Event.OPEN_PANEL
        }
        return null
    }

    companion object {
        /** A voz começa na permanência e acaba ~1,1 s depois; reagir leva até ~0,9 s: a campainha não pode vir antes disso. */
        const val SPOKE_EXTRA_MILLIS: Long = 1_000L
    }
}
