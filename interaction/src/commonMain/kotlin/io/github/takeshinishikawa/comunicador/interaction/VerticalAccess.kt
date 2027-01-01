package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress

/**
 * O que muda no modo só vertical (`DirectionMode.TWO_VERTICAL`): sem ESQUERDA nem DIREITA, falta lado para sair do Painel rápido, pausar e
 * retomar. Tudo isso está aqui, para mudar num lugar só se o teste no aparelho pedir; [TalkSession] só pergunta. O tempo é o dos quadros; só a conferência do centro, em que os quadros não chegam à sessão, conta pelo `Clock`.
 *
 * - **Painel rápido:** CIMA e BAIXO dizem Sim e Não, e ele fecha sozinho depois de [PANEL_MILLIS] sem resposta ([panelIsOver]), também
 *   enquanto o app confere o centro ([panelIsOverInDoubt]): quem olha para uma TV passa quase todo o tempo ali, e o painel ficaria aberto.
 * - **Pausar:** o item [PAUSE_ITEM], no fim da tela inicial das frases. Não está na árvore gravada: nem no editor, nem na cópia.
 * - **Retomar:** BAIXO duas vezes, com o meio entre elas ([looked]); CIMA continua sendo só a campainha.
 */
internal class VerticalAccess {
    private var panelNanos = 0L
    private var lastNanos = Long.MIN_VALUE
    private var lastTick = Long.MIN_VALUE
    private var firstLookAt: Long? = null

    /** Já olhou uma vez para retomar, e falta a segunda. */
    val waitsSecondLook: Boolean get() = firstLookAt != null

    /** Outra tela, outro modo: nada do que estava em curso vale. */
    fun reset() {
        answered()
        firstLookAt = null
    }

    /** Uma resposta saiu: o prazo do painel recomeça. */
    fun answered() {
        panelNanos = 0L
    }

    /** Toque, ou o olhar deixou de valer: a primeira olhada para retomar não conta mais. */
    fun gazeCancelled() {
        firstLookAt = null
    }

    fun panelCommands(yesNo: YesNoMapping): Map<Direction, PanelCommand> =
        YesNoMapper.commands(yesNo).filterValues { it == PanelCommand.YES || it == PanelCommand.NO }

    /**
     * Um quadro com o olhar valendo no Painel rápido; `true` = passou o prazo. Olho fechado e buraco entre quadros não contam.
     *
     * @param ringing CIMA sustentado a caminho da campainha: nunca é interrompido, e ele acaba sozinho.
     * @param choosing uma resposta está enchendo: espera por ela, mas não para sempre (o olhar fraco demais enche e nunca escolhe).
     */
    fun panelIsOver(sample: GazeSample, speaking: Boolean, ringing: Boolean, choosing: Boolean, dwellMillis: Long): Boolean {
        val gap = if (lastNanos == Long.MIN_VALUE) 0L else sample.tsNanos - lastNanos
        lastNanos = sample.tsNanos
        if (speaking || sample.direction == Direction.UNKNOWN || gap !in 0..SelectionArbiter.MAX_FRAME_MILLIS * NANOS_PER_MILLI) return false
        panelNanos += gap
        val limit = PANEL_MILLIS + if (choosing) dwellMillis + CHOOSING_EXTRA_MILLIS else 0L
        return !ringing && panelNanos >= limit * NANOS_PER_MILLI
    }

    /** O relógio andou; só o tempo com o centro em conferência ([inDoubt]) entra no prazo. `true` = passou. */
    fun panelIsOverInDoubt(nowNanos: Long, inDoubt: Boolean, speaking: Boolean): Boolean {
        val gap = if (lastTick == Long.MIN_VALUE) 0L else nowNanos - lastTick
        lastTick = nowNanos
        if (!inDoubt || speaking || gap !in 0..MAX_TICK_MILLIS * NANOS_PER_MILLI) return false
        panelNanos += gap
        return panelNanos >= PANEL_MILLIS * NANOS_PER_MILLI
    }

    /** BAIXO foi escolhido na Pausa. `true` = era a segunda vez: retoma. */
    fun looked(atNanos: Long): Boolean {
        val second = waitsSecondLook
        firstLookAt = if (second) null else atNanos
        return second
    }

    /** Um quadro na Pausa. A segunda olhada precisa **começar** em [RESUME_MILLIS]; já começada ([looking]), termina: num ritmo calmo ela é longa. */
    fun onPauseFrame(atNanos: Long, looking: Boolean) {
        val first = firstLookAt ?: return
        if (!looking && atNanos - first > RESUME_MILLIS * NANOS_PER_MILLI) firstLookAt = null
    }

    /** O nome do lado de BAIXO na Pausa: diz o que falta. */
    val resumeLabel: String get() = if (waitsSecondLook) "Retomar: olhe para o meio e para baixo de novo" else "Retomar: olhe para baixo duas vezes"

    /** As duas olhadas numa barra só, que fica pela metade à espera da segunda. */
    fun resumeProgress(progress: SelectionProgress): SelectionProgress {
        if (progress.direction == null && !waitsSecondLook) return progress
        return progress.copy(direction = Direction.DOWN, fraction = progress.fraction / 2 + if (waitsSecondLook) 0.5f else 0f)
    }

    companion object {
        /** Sem resposta por este tempo, o painel volta ao lugar onde a pessoa conversava. Valor de partida, a medir no aparelho. */
        const val PANEL_MILLIS: Long = 15_000L
        private const val CHOOSING_EXTRA_MILLIS = 1_000L
        /** Mais que isto entre dois tiques é app parado, não pessoa olhando para outro lado. */
        private const val MAX_TICK_MILLIS = 1_000L
        const val RESUME_MILLIS: Long = 5_000L

        val RESUME_SIDE: Direction = Direction.DOWN
        val PAUSE_ITEM = PhraseNode(TalkSession.ITEM_PAUSE, "Pausa", "Pausa")
    }
}
