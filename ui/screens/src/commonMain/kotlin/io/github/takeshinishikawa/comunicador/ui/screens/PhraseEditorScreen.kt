package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseText
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorItem
import io.github.takeshinishikawa.comunicador.core.ui.PhraseEditorUi
import io.github.takeshinishikawa.comunicador.core.ui.PhraseForm
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.OUTLINE
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** O que está digitado no formulário. */
internal class FormText(val label: MutableState<String>, val spoken: MutableState<String>)

/** Recomeça dos textos de [form] a cada formulário aberto. */
@Composable
internal fun rememberFormText(form: PhraseForm?): FormText {
    val which = form?.let { it.id ?: "" }
    return FormText(
        rememberSaveable(which) { mutableStateOf(form?.label.orEmpty()) },
        rememberSaveable(which) { mutableStateOf(form?.spoken.orEmpty()) },
    )
}

/** Editor de frases: tela do cuidador, só por toque. O que pode ser feito em cada linha vem pronto em [editor]. */
@Composable
internal fun PhraseEditorContent(editor: PhraseEditorUi, text: FormText, onAction: (UiAction) -> Unit, modifier: Modifier) {
    val form = editor.form
    BoxWithConstraints(modifier) {
        val quarter = maxHeight / 4 // com os dois avisos, a lista ainda fica com perto da metade
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            key(editor.title, form?.id, form == null) { // outra lista ou formulário começa do alto
                Column(Modifier.fillMaxWidth().weight(1f).verticalScrollWithBar().padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        editor.storage == PhraseStorage.READING -> {
                            Title("Editar frases")
                            Note("Lendo as frases guardadas no celular. Espere um pouco.")
                        }
                        editor.storage == PhraseStorage.UNREADABLE -> {
                            Title("Editar frases")
                            Note("Não consegui ler as frases guardadas no celular. Por isso não dá para editar agora. Feche o app e abra de novo.", Tone.WARNING)
                        }
                        form != null -> KeyboardThatDoesNotLearn { Form(form, text, onAction) }
                        else -> PhraseList(editor, onAction)
                    }
                }
            }
            // Fora do que rola, para quem tocou lá embaixo ver; e embaixo, para a lista não sair de baixo do dedo.
            if (form == null) {
                if (editor.storage == PhraseStorage.UNSAVED) {
                    Warning("O celular não conseguiu guardar a mudança. Ela vale só até fechar o app. Veja se falta espaço no celular.", quarter)
                }
                if (editor.moved.isNotEmpty()) Warning("Mudaram de lugar: ${editor.moved.joinToString()}. Mostre à pessoa.", quarter)
            }
        }
    }
}

@Composable
private fun PhraseList(editor: PhraseEditorUi, onAction: (UiAction) -> Unit) {
    Title(editor.title.ifEmpty { "Editar frases" })
    editor.saved?.let { Note("Pronto: \"$it\" está na lista.", Tone.YES) }
    when {
        editor.canAdd -> BarButton("Nova frase", { onAction(UiAction.NewPhrase) }, FULL, Tone.REGION)
        editor.isFull -> Note("Esta lista está cheia: cabem ${PhraseNode.MAX_CHILDREN}, contando as ocultas. Para trocar uma frase, toque em Editar nela.")
        else -> Note("Para criar uma frase, abra um grupo. Aqui fica a tela inicial, que já está cheia.")
    }
    editor.items.forEach { item -> key(item.id) { Item(item, onAction) } }
}

@Composable
private fun Item(item: PhraseEditorItem, onAction: (UiAction) -> Unit) {
    val color = Color(Tone.REGION.content)
    Column(
        modifier = Modifier.fillMaxWidth().background(Color(Tone.REGION.background), SHAPE).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(item.label + if (item.hidden) " (oculta)" else "", color = color, style = MaterialTheme.typography.titleLarge)
        item.spoken?.takeIf { it != item.label }?.let { Text("A voz fala: $it", color = color, style = MaterialTheme.typography.bodyLarge) }
        if (!item.isGroup && !item.canEdit) Text("Fica sempre assim.", color = color, style = MaterialTheme.typography.bodyLarge)
        val hasWords = item.isGroup || item.canEdit || item.canHide || item.hidden
        val hasArrows = item.canMoveUp || item.canMoveDown
        val arrowsBelow = hasWords && hasArrows && LocalDensity.current.fontScale >= LARGE_FONT
        if (hasWords || hasArrows) ButtonRow {
            val wide = Modifier.weight(1f).fillMaxHeight()
            if (item.isGroup) BarButton("Abrir", { onAction(UiAction.OpenPhraseGroup(item.id)) }, wide, description = "Abrir ${item.label}")
            if (item.canEdit) BarButton("Editar", { onAction(UiAction.EditPhrase(item.id)) }, wide, description = "Editar ${item.label}")
            if (item.hidden) {
                BarButton("Mostrar", { onAction(UiAction.HidePhrase(item.id, false)) }, wide, description = "Mostrar ${item.label}")
            } else if (item.canHide) {
                BarButton("Ocultar", { onAction(UiAction.HidePhrase(item.id, true)) }, wide, description = "Ocultar ${item.label}")
            }
            if (!arrowsBelow) Arrows(item, onAction, Modifier.width(52.dp).fillMaxHeight())
        }
        if (arrowsBelow) ButtonRow { Arrows(item, onAction, Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun ButtonRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)

@Composable
private fun Arrows(item: PhraseEditorItem, onAction: (UiAction) -> Unit, modifier: Modifier) {
    if (item.canMoveUp) BarButton("↑", { onAction(UiAction.MovePhrase(item.id, up = true)) }, modifier, description = "Subir ${item.label}")
    if (item.canMoveDown) BarButton("↓", { onAction(UiAction.MovePhrase(item.id, up = false)) }, modifier, description = "Descer ${item.label}")
}

@Composable
private fun Form(form: PhraseForm, text: FormText, onAction: (UiAction) -> Unit) {
    val label = text.label.value
    val spoken = text.spoken.value
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() } // o teclado do Android já abre: um toque a menos
    Title(if (form.id == null) "Nova frase" else "Editar a frase")
    Field(LABEL_FIELD, text.label, ImeAction.Next, Modifier.focusRequester(first))
    Field(SPOKEN_FIELD, text.spoken, ImeAction.Done)
    Text("Se ficar vazio, a voz fala o que aparece na tela.", style = MaterialTheme.typography.bodyLarge)
    if (form.moves.isNotEmpty()) Note("Mudam de lugar: ${form.moves.joinToString()}. Mostre à pessoa.", Tone.WARNING)
    val problem = problemWith(label, spoken)
    if (problem != null) Note(problem)
    BarButton(
        text = "Salvar",
        onClick = { if (problem == null) onAction(UiAction.SavePhrase(form.id, label, spoken)) },
        modifier = FULL.semantics { if (problem != null) disabled() },
        tone = if (problem == null) Tone.YES else Tone.QUIET,
    )
}

/** Por que ainda não dá para salvar; `null` = dá. */
internal fun problemWith(label: String, spoken: String): String? {
    val shown = PhraseText.clean(label).length
    val said = PhraseText.clean(spoken).length
    return when {
        shown == 0 -> "Escreva o que aparece na tela."
        shown > PhraseText.MAX_LABEL -> "O texto da tela está com $shown letras. Cabem até ${PhraseText.MAX_LABEL}."
        said > PhraseText.MAX_SPOKEN -> "O texto da voz está com $said letras. Cabem até ${PhraseText.MAX_SPOKEN}."
        !PhraseText.isValid(label, spoken) -> "A voz precisa de letras ou números para falar."
        else -> null
    }
}

@Composable
private fun Field(name: String, text: MutableState<String>, action: ImeAction, modifier: Modifier = Modifier) {
    val color = Color(Tone.QUIET.content)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, style = MaterialTheme.typography.titleLarge)
        BasicTextField(
            value = text.value,
            onValueChange = { text.value = it },
            modifier = modifier.fillMaxWidth().semantics { contentDescription = name },
            textStyle = MaterialTheme.typography.titleLarge.copy(color = color),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = action),
            cursorBrush = SolidColor(color),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().background(Color(Tone.QUIET.background), SHAPE).border(1.dp, Color(OUTLINE), SHAPE).padding(12.dp)) { inner() }
            },
        )
    }
}

/** A faixa cresce com a letra até [highest]; daí em diante a letra diminui para caber, e a lista não some com a fonte grande. */
@Composable
private fun Warning(text: String, highest: Dp) {
    val place = Modifier.fillMaxWidth().heightIn(WARNING_HEIGHT, maxOf(WARNING_HEIGHT, highest)).background(Color(Tone.WARNING.background), SHAPE).padding(horizontal = 8.dp, vertical = 4.dp)
    FitText(text, Tone.WARNING, place.semantics { liveRegion = LiveRegionMode.Polite }, maxSp = 18, stepSp = 1)
}

@Composable
private fun Note(text: String, tone: Tone = Tone.QUIET) {
    Text(
        text = text,
        color = Color(tone.content),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().background(Color(tone.background), SHAPE).padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

internal const val LABEL_FIELD = "O que aparece na tela"
internal const val SPOKEN_FIELD = "O que a voz fala"
private val WARNING_HEIGHT = 64.dp

/** Fonte do sistema a partir da qual "Editar" e "Ocultar" não crescem com as setas ao lado. */
private const val LARGE_FONT = 1.3f
private val SHAPE = RoundedCornerShape(12.dp)
private val FULL = Modifier.fillMaxWidth().height(64.dp)
