package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeSample

/** O que o olhar decidiu num quadro. */
internal sealed interface GazeCommand {
    data class Select(val direction: Direction) : GazeCommand
    data object OpenQuickPanel : GazeCommand
    data object RingBell : GazeCommand
}

/**
 * Quem ganha entre toque, campainha e olhar comum (TK-097): **toque > campainha > olhar**. Dono da permanência e do
 * gesto global, e do tempo do olhar.
 *
 * Tempo = `tsNanos` dos quadros:
 * - quadro até [MAX_FRAME_MILLIS] depois do anterior: o intervalo conta para a direção dele;
 * - [Direction.UNKNOWN] (piscada, rosto perdido) ou buraco maior entre quadros: **congela** permanência e gesto; a
 *   piscada curta não perde nada nem ganha nada;
 * - depois disso, até [RECOVERY_MILLIS] de CENTRO também só congelam o **gesto**: o estimador recomeça do centro após um
 *   fechamento mais longo e demora a reconhecer CIMA de novo;
 * - mais de [FREEZE_MILLIS] assim, ou carimbo que volta para trás: zera e volta a exigir o centro.
 */
internal class SelectionArbiter {
    private val dwell = DwellMachine()
    private val gesture = GlobalCommandLayer()
    private var lastNanos = NONE
    private var blindNanos = 0L
    private var recoveryNanos = 0L

    val armed: Boolean get() = dwell.armed
    val direction: Direction? get() = dwell.direction
    val fraction: Float get() = dwell.fraction
    val ringFraction: Float? get() = gesture.ringFraction
    val gestureActive: Boolean get() = gesture.active
    val ringPending: Boolean get() = gesture.pending

    /** Há quanto tempo de olhar conhecido se espera pelo centro para armar. */
    var waitingCenterNanos = 0L
        private set

    /** Toque, perda do olhar ou mudança de contexto: cancela tudo em curso e exige o centro de novo. */
    fun cancel() {
        dwell.disarm()
        gesture.cancel()
        waitingCenterNanos = 0L
    }

    /** A escolha que acabou de sair falou: ver [GlobalCommandLayer.spoke]. */
    fun spoke() = gesture.spoke()

    /** Só a escolha em curso recomeça, do centro; o gesto da campainha segue. */
    fun restartDwell() = dwell.disarm()

    /**
     * @param dwellMillis ver [DwellMachine.onSample].
     * @param blocked fala em curso: só o gesto global vale.
     */
    fun onGaze(sample: GazeSample, blocked: Boolean, times: GestureTimes, dwellMillis: (Direction) -> Long): GazeCommand? {
        val gap = if (lastNanos == NONE) 0L else sample.tsNanos - lastNanos
        lastNanos = sample.tsNanos
        val known = sample.direction != Direction.UNKNOWN
        if (gap < 0L) {
            cancel()
            blindNanos = 0L
            return null
        }
        if (!known || gap > MAX_FRAME_MILLIS * NANOS_PER_MILLI) {
            blindNanos += gap
            if (blindNanos > FREEZE_MILLIS * NANOS_PER_MILLI) cancel()
            if (known) blindNanos = 0L
            recoveryNanos = RECOVERY_MILLIS * NANOS_PER_MILLI
            return null
        }
        blindNanos = 0L
        recoveryNanos = if (sample.direction == Direction.CENTER) (recoveryNanos - gap).coerceAtLeast(0L) else 0L

        // Antes da permanência: neste quadro ela pode escolher CIMA e desarmar, e o gesto precisa saber como começou.
        val event = if (recoveryNanos > 0L) null else gesture.onSample(sample.direction, sample.confidence, gap, dwell.armed, times)
        if (event != null) {
            dwell.disarm()
            return if (event == GlobalCommandLayer.Event.RING) GazeCommand.RingBell else GazeCommand.OpenQuickPanel
        }
        val selected = if (blocked) {
            dwell.onBlockedSample(sample.direction, gap)
            null
        } else {
            dwell.onSample(sample.direction, sample.confidence, gap, dwellMillis)
        }
        waitingCenterNanos = if (dwell.armed || blocked) 0L else waitingCenterNanos + gap
        return selected?.let(GazeCommand::Select)
    }

    companion object {
        const val MAX_FRAME_MILLIS: Long = 200L
        const val FREEZE_MILLIS: Long = 500L
        const val RECOVERY_MILLIS: Long = 250L
        private const val NONE = Long.MIN_VALUE
    }
}
