package io.github.takeshinishikawa.comunicador.core.ui

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage

/** Tela à mostra. A navegação é só [AppUiState.screen]. */
enum class AppScreen { CALIBRATION, PHRASES, QUICK_PANEL, PAUSE, PACE, KEYBOARD, PHRASE_EDITOR }

/** Região da tela escolhida ao olhar para [direction], com os itens que ela agrupa. @property title vazio = grupo sem nome. */
data class Region(val direction: Direction, val title: String, val items: List<RegionItem>) {
    init {
        requireSide(direction)
    }
}

/** @property id o que volta em [UiAction.SelectItem] quando a pessoa toca no item. */
data class RegionItem(val id: String, val label: String)

/**
 * Permanência do olhar em curso.
 * @property direction região sendo preenchida; `null` = nenhuma.
 * @property fraction 0..1.
 * @property armed `false` = o olhar ainda precisa passar pelo centro antes de valer.
 */
data class SelectionProgress(val direction: Direction? = null, val fraction: Float = 0f, val armed: Boolean = false) {
    init {
        direction?.let(::requireSide)
        requireFraction(fraction)
    }
}

/** Gesto da campainha em curso (olhar para cima sustentado). @property fraction 0..1; em 1 ela toca. */
data class BellHold(val fraction: Float) {
    init {
        requireFraction(fraction)
    }
}

/**
 * Calibração em curso.
 * @property step para onde a pessoa deve olhar agora ([Direction.CENTER] inclusive); `null` = nenhum alvo no momento.
 * @property weakSides lados que saíram fracos e podem ser refeitos um a um ([UiAction.RedoTarget]).
 */
data class CalibrationUi(
    val step: Direction?,
    val message: String,
    val failed: Boolean = false,
    val weakSides: Set<Direction> = emptySet(),
) {
    init {
        require(step != Direction.UNKNOWN) { "alvo desconhecido" }
        weakSides.forEach(::requireSide)
    }
}

/** Texto que a pessoa está escrevendo. @property spoken `true` = já foi falado, mesmo que a voz tenha falhado ou sido parada; a próxima letra ou palavra começa outro. */
data class Draft(val text: String, val spoken: Boolean)

/**
 * Quem cuida editando as frases: uma lista ou, com [form], o formulário de uma frase dela.
 *
 * @property title nome do grupo aberto; vazio = tela inicial.
 * @property canAdd na tela inicial, nunca: ela já está cheia. [isFull] = é por falta de lugar.
 * @property moved nomes dos que ficaram em outro lugar por causa da última mudança.
 * @property saved nome da frase que acabou de ser salva.
 */
data class PhraseEditorUi(
    val storage: PhraseStorage,
    val title: String = "",
    val items: List<PhraseEditorItem> = emptyList(),
    val canAdd: Boolean = false,
    val isFull: Boolean = false,
    val moved: List<String> = emptyList(),
    val saved: String? = null,
    val form: PhraseForm? = null,
)

/** Uma linha da lista, na ordem em que as frases ficam, com as ocultas. O que é `false` a sessão ignora. @property spoken `null` = não fala: grupo ou teclado. */
data class PhraseEditorItem(
    val id: String,
    val label: String,
    val spoken: String?,
    val hidden: Boolean,
    val isGroup: Boolean,
    val canEdit: Boolean,
    val canHide: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
)

/**
 * Formulário aberto, com os textos de partida; o que está sendo digitado fica na tela.
 * @property id `null` = frase nova.
 * @property spoken vazio = a voz fala o que aparece na tela.
 * @property moves nomes dos que mudam de lugar ao salvar.
 */
data class PhraseForm(val id: String?, val label: String = "", val spoken: String = "", val moves: List<String> = emptyList())

/**
 * O que as telas mostram ([PositionUi] vem à parte). Imutável e sem Compose; quem produz é `:interaction`, as telas só desenham.
 *
 * @property bellHold `null` = sem gesto da campainha.
 * @property speaking frase sendo falada agora; enquanto não é `null`, a tela oferece "Parar".
 * @property highlightText texto grande para o cuidador ler quando a voz falha.
 * @property breadcrumb nomes dos itens abertos, da raiz ao atual. Vazio na raiz **e** num pedaço de lista dividida, que não tem nome.
 * @property calibration só em [AppScreen.CALIBRATION].
 * @property draft só em [AppScreen.KEYBOARD].
 * @property editor só em [AppScreen.PHRASE_EDITOR].
 */
data class AppUiState(
    val screen: AppScreen,
    val regions: List<Region> = emptyList(),
    val progress: SelectionProgress = SelectionProgress(),
    val bell: BellState = BellState(),
    val bellHold: BellHold? = null,
    val gaze: GazeAvailability = GazeAvailability.Starting,
    val speaking: String? = null,
    val highlightText: String? = null,
    val breadcrumb: List<String> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val calibration: CalibrationUi? = null,
    val draft: Draft? = null,
    val editor: PhraseEditorUi? = null,
)

internal fun requireSide(direction: Direction) =
    require(direction != Direction.CENTER && direction != Direction.UNKNOWN) { "$direction não é um lado" }

private fun requireFraction(fraction: Float) = require(fraction in 0f..1f) { "fração fora de 0..1" }
