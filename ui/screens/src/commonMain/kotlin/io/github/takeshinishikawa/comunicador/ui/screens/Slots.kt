package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/**
 * O que ocupa um lado da tela.
 * @property action o que o toque na região inteira devolve.
 * @property small faixa baixa ("Voltar"), que cede espaço às outras regiões.
 */
internal data class Slot(
    val direction: Direction,
    val title: String,
    val action: UiAction,
    val items: List<RegionItem> = emptyList(),
    val tone: Tone = Tone.REGION,
    val small: Boolean = false,
)

/** Regiões da tela; vazio = tela sem regiões (calibração e ritmo). */
internal fun slotsFor(state: AppUiState): List<Slot> = when (state.screen) {
    AppScreen.PHRASES -> phraseSlots(state)
    AppScreen.QUICK_PANEL -> quickPanelSlots(state.settings.yesNo)
    AppScreen.PAUSE -> pauseSlots(state.bell.isActive)
    AppScreen.CALIBRATION, AppScreen.PACE -> emptyList()
}

/** As regiões do estado, mais "Voltar" embaixo quando há nível aberto e nada ocupa esse lado. */
private fun phraseSlots(state: AppUiState): List<Slot> {
    val slots = state.regions.map { region ->
        val down = region.direction == Direction.DOWN
        Slot(
            direction = region.direction,
            title = region.title.ifBlank { if (region.items.isEmpty() && down) BACK else region.title },
            action = UiAction.SelectRegion(region.direction),
            items = region.items,
            small = down && region.items.isEmpty(),
        )
    }
    val needsBack = state.breadcrumb.isNotEmpty() && slots.none { it.direction == Direction.DOWN }
    return if (needsBack) slots + Slot(Direction.DOWN, BACK, UiAction.Back, small = true) else slots
}

/** Lado de baixo ocupado por itens: "Voltar" precisa de botão próprio para não sumir. */
internal fun needsBackButton(state: AppUiState): Boolean =
    state.screen == AppScreen.PHRASES && state.breadcrumb.isNotEmpty() &&
        state.regions.any { it.direction == Direction.DOWN && it.items.isNotEmpty() }

/**
 * Sim no lado escolhido pelo cuidador, Não no oposto. Os dois lados que sobram: voltar às frases (esquerda ou baixo) e
 * pausa (direita ou cima).
 */
internal fun quickPanelSlots(yesNo: YesNoMapping): List<Slot> {
    val yes = when (yesNo) {
        YesNoMapping.UP_YES -> Direction.UP
        YesNoMapping.DOWN_YES -> Direction.DOWN
        YesNoMapping.LEFT_YES -> Direction.LEFT
        YesNoMapping.RIGHT_YES -> Direction.RIGHT
    }
    val vertical = yes == Direction.UP || yes == Direction.DOWN
    return listOf(
        Slot(yes, "Sim", UiAction.Yes, tone = Tone.YES),
        Slot(opposite(yes), "Não", UiAction.No, tone = Tone.NO),
        Slot(if (vertical) Direction.LEFT else Direction.DOWN, "Voltar às frases", UiAction.Back),
        Slot(if (vertical) Direction.RIGHT else Direction.UP, "Pausa", UiAction.Pause),
    )
}

/** Só Retomar e Campainha; o resto não aparece. */
internal fun pauseSlots(bellActive: Boolean): List<Slot> = listOf(
    if (bellActive) {
        Slot(Direction.UP, "Silenciar", UiAction.SilenceBell, tone = Tone.BELL)
    } else {
        Slot(Direction.UP, "Campainha: olhe para cima e segure", UiAction.RingBell, tone = Tone.BELL)
    },
    Slot(Direction.RIGHT, "Retomar", UiAction.Resume),
)

private fun opposite(direction: Direction): Direction = when (direction) {
    Direction.UP -> Direction.DOWN
    Direction.DOWN -> Direction.UP
    Direction.LEFT -> Direction.RIGHT
    Direction.RIGHT -> Direction.LEFT
    Direction.CENTER, Direction.UNKNOWN -> error("$direction não tem oposto")
}

/** Botões da barra fixa ao lado da campainha, que está em todas as telas. */
internal fun barActions(screen: AppScreen): List<Pair<String, UiAction>> = when (screen) {
    AppScreen.PHRASES -> listOf("Sim ou não" to UiAction.OpenQuickPanel, "Pausa" to UiAction.Pause, "Ritmo" to UiAction.OpenPace)
    AppScreen.QUICK_PANEL -> listOf("Ritmo" to UiAction.OpenPace)
    AppScreen.PAUSE -> emptyList()
    AppScreen.PACE -> listOf("Voltar às frases" to UiAction.Back)
    AppScreen.CALIBRATION -> listOf("Cancelar" to UiAction.CancelCalibration)
}

/**
 * A pessoa começou a usar: o aviso inteiro sai da frente. Um quarto da permanência separa uma escolha de verdade do
 * tremor do olhar em repouso, que senão fecharia o aviso antes de alguém ler.
 */
internal fun hasStarted(state: AppUiState): Boolean =
    state.calibration?.step != null || state.progress.fraction >= 0.25f || state.bellHold != null ||
        state.speaking != null || state.highlightText != null

private const val BACK = "Voltar"
