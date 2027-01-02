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

    /** Ligar o olhar de novo, depois de o app falhar várias vezes. */
    data object LeaveSafeMode : UiAction

    /** Apaga o que o teclado aprendeu; quem chama já confirmou. Frases e ajustes ficam. */
    data object ForgetWords : UiAction

    /** Só vale na tela Ajustes: o editor nunca abre pelo olhar nem no meio da conversa. */
    data object OpenPhraseEditor : UiAction

    /** Pedidos do editor de frases. O que não cabe mais (toque repetido ou atrasado, item que não existe) é ignorado. */
    sealed interface PhraseEdit : UiAction
    data class OpenPhraseGroup(val id: String) : PhraseEdit
    data object NewPhrase : PhraseEdit
    data class EditPhrase(val id: String) : PhraseEdit

    /** Salva o formulário aberto de [id] (`null` = frase nova), se `PhraseText.isValid`. */
    data class SavePhrase(val id: String?, val label: String, val spoken: String) : PhraseEdit
    data class HidePhrase(val id: String, val hidden: Boolean) : PhraseEdit

    /** Troca com o vizinho de cima ou de baixo na lista. */
    data class MovePhrase(val id: String, val up: Boolean) : PhraseEdit

    /** Refaz só um alvo da calibração ([Direction.CENTER] inclusive). */
    data class RedoTarget(val direction: Direction) : UiAction {
        init {
            require(direction != Direction.UNKNOWN) { "alvo desconhecido" }
        }
    }
}
