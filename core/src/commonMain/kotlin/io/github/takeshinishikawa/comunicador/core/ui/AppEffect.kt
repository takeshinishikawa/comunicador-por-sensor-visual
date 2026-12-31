package io.github.takeshinishikawa.comunicador.core.ui

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree

/** O que `:app` deve executar fora da tela, uma vez cada, na ordem em que saiu. */
sealed interface AppEffect {
    /** Interrompe a fala atual e fala [text]. @property alertCaregiver toca também o som de chamada. */
    data class Speak(val text: String, val alertCaregiver: Boolean = false) : AppEffect
    data object StopSpeech : AppEffect
    data object RingBell : AppEffect
    data object SilenceBell : AppEffect
    data class Cue(val kind: CueKind) : AppEffect
    data object StartCalibration : AppEffect
    data object CancelCalibration : AppEffect

    /** Refaz só um alvo da calibração ([Direction.CENTER] inclusive). */
    data class RedoTarget(val direction: Direction) : AppEffect {
        init {
            require(direction != Direction.UNKNOWN) { "alvo desconhecido" }
        }
    }
    data class SaveSettings(val settings: AppSettings) : AppEffect
    data class SavePhrases(val tree: PhraseTree) : AppEffect

    /** Aprende as palavras de [text], escrito no teclado e falado até o fim. Sai uma vez por texto: repetir a fala não conta. */
    data class LearnPhrase(val text: String) : AppEffect
    data object ForgetWords : AppEffect
}

/** Aviso sonoro à pessoa (voz ou som curto); o texto e o som são de quem executa. */
enum class CueKind {
    /** O olhar está há tempo demais sem passar pelo centro: conferir o centro, e pedir que a pessoa olhe para o meio. */
    LOOK_AT_CENTER,

    /** Som curto: o olhar escolheu algo que não fala sozinho (abriu um grupo, voltou, mudou de tela). */
    SELECTED,
}
