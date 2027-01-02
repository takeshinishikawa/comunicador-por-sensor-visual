package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.Region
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

/** Regiões da tela; vazio = tela sem regiões (calibração, Ajustes e editor de frases). */
internal fun slotsFor(state: AppUiState): List<Slot> = when (state.screen) {
    AppScreen.PHRASES -> phraseSlots(state)
    AppScreen.KEYBOARD -> keyboardSlots(state)
    AppScreen.QUICK_PANEL -> quickPanelSlots(state.settings.yesNo).let { all ->
        // Só com cima e baixo: o que sobra não tem lado, e fica na barra.
        if (state.settings.isVertical) quickPanelSlots(state.settings.panelYesNo).filter { it.direction.isVertical } else all
    }
    AppScreen.PAUSE -> if (state.settings.isVertical) verticalPauseSlots(state.regions) else pauseSlots()
    AppScreen.CALIBRATION, AppScreen.PACE, AppScreen.PHRASE_EDITOR -> emptyList()
}

/** As regiões do estado, mais "Voltar" embaixo quando há nível aberto, nenhuma região volta e nada ocupa esse lado. */
private fun phraseSlots(state: AppUiState): List<Slot> {
    val slots = state.regions.map { region ->
        val back = region.isBack
        Slot(
            direction = region.direction,
            title = if (back) BACK else region.title,
            action = UiAction.SelectRegion(region.direction),
            items = region.items,
            small = back,
        )
    }
    val needsBack = lacksBack(state) && slots.none { it.direction == Direction.DOWN }
    return if (needsBack) slots + Slot(Direction.DOWN, BACK, UiAction.Back, small = true) else slots
}

/** As do teclado, que já traz o próprio "Voltar" e cujos lados não mudam de tamanho entre um nível e outro. */
private fun keyboardSlots(state: AppUiState): List<Slot> = state.regions.map { region ->
    Slot(region.direction, region.title, UiAction.SelectRegion(region.direction), region.items)
}

/** Baixo que só volta: vazio, ou só com o item "Voltar", como a sessão manda. Uma frase sozinha embaixo não é isso. */
private val Region.isBack: Boolean
    get() = direction == Direction.DOWN && (items.isEmpty() || items.singleOrNull()?.label == BACK)

/** Há nível aberto e nenhuma região traz a volta. */
private fun lacksBack(state: AppUiState): Boolean =
    state.breadcrumb.isNotEmpty() && state.regions.none { region -> region.isBack || region.items.any { it.label == BACK } }

/** Lado de baixo ocupado por itens: "Voltar" precisa de botão próprio para não sumir. */
internal fun needsBackButton(state: AppUiState): Boolean =
    state.screen == AppScreen.PHRASES && lacksBack(state) && state.regions.any { it.direction == Direction.DOWN }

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

/** Só Retomar e Campainha. Com ela ativa o cartão não muda: o olhar chama de novo, mas não silencia (isso é o botão da barra). */
internal fun pauseSlots(): List<Slot> = listOf(
    Slot(Direction.UP, "Campainha: olhe para cima e segure", UiAction.RingBell, tone = Tone.BELL),
    Slot(Direction.RIGHT, "Retomar", UiAction.Resume),
)

/** Só com cima e baixo: o que falta fazer para retomar quem diz é a sessão, no nome da região. O toque retoma na hora. */
private fun verticalPauseSlots(regions: List<Region>): List<Slot> =
    pauseSlots().filter { it.direction == Direction.UP } +
        Slot(Direction.DOWN, regions.firstOrNull { it.direction == Direction.DOWN }?.title ?: "Retomar", UiAction.Resume)

/** O modo só vertical: nada na tela fica à esquerda nem à direita, nem pede para olhar para lá. */
internal val AppSettings.isVertical: Boolean get() = directionMode == DirectionMode.TWO_VERTICAL

internal val Direction.isVertical: Boolean get() = this == Direction.UP || this == Direction.DOWN

private fun opposite(direction: Direction): Direction = when (direction) {
    Direction.UP -> Direction.DOWN
    Direction.DOWN -> Direction.UP
    Direction.LEFT -> Direction.RIGHT
    Direction.RIGHT -> Direction.LEFT
    Direction.CENTER, Direction.UNKNOWN -> error("$direction não tem oposto")
}

/** Botões da barra fixa ao lado da campainha, que está em todas as telas. [vertical] = só com cima e baixo, onde o Painel rápido não tem lado para sair nem pausar. */
internal fun barActions(screen: AppScreen, vertical: Boolean = false): List<Pair<String, UiAction>> = when (screen) {
    AppScreen.PHRASES -> listOf("Sim ou não" to UiAction.OpenQuickPanel, "Pausa" to UiAction.Pause, "Ajustes" to UiAction.OpenPace)
    AppScreen.QUICK_PANEL -> listOf("Frases" to UiAction.Back, "Pausa" to UiAction.Pause).filter { vertical } + ("Ajustes" to UiAction.OpenPace)
    AppScreen.KEYBOARD -> listOf("Frases" to UiAction.Back, "Pausa" to UiAction.Pause)
    AppScreen.PAUSE -> emptyList()
    AppScreen.PACE -> listOf("Voltar às frases" to UiAction.Back)
    AppScreen.PHRASE_EDITOR -> listOf("Voltar" to UiAction.Back)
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
