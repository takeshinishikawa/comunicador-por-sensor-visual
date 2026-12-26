package io.github.takeshinishikawa.comunicador.core.ui

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction

/** O que a pessoa ou o cuidador pediu **por toque**. Vale na hora e cancela a permanência do olhar em curso. */
sealed interface UiAction {
    /** @property id de um [RegionItem]. */
    data class SelectItem(val id: String) : UiAction

    data class SelectRegion(val direction: Direction) : UiAction {
        init {
            requireSide(direction)
        }
    }

    /** Volta um nível. */
    data object Back : UiAction
    data object Yes : UiAction
    data object No : UiAction
    data object OpenQuickPanel : UiAction
    data object Pause : UiAction
    data object Resume : UiAction
    data object RingBell : UiAction
    data object SilenceBell : UiAction
    data object StopSpeech : UiAction
    data object OpenPace : UiAction
    data class UpdateSettings(val settings: AppSettings) : UiAction
    data object StartCalibration : UiAction
    data object CancelCalibration : UiAction
    data object OpenKeyboard : UiAction

    /** Apaga o que o teclado aprendeu; quem chama já confirmou. Frases e ajustes ficam. */
    data object ForgetWords : UiAction

    /** Refaz só um alvo da calibração ([Direction.CENTER] inclusive). */
    data class RedoTarget(val direction: Direction) : UiAction {
        init {
            require(direction != Direction.UNKNOWN) { "alvo desconhecido" }
        }
    }
}
