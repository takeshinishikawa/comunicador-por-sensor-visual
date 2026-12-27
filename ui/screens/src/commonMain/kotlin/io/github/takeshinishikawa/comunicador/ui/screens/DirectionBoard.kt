package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.OUTLINE
import io.github.takeshinishikawa.comunicador.ui.designsystem.PlaceGuide
import io.github.takeshinishikawa.comunicador.ui.designsystem.RegionCard
import io.github.takeshinishikawa.comunicador.ui.designsystem.TailText
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/**
 * Cada região no lado para onde a pessoa olha, em retrato e em paisagem, e o meio vazio, onde o olhar descansa e rearma.
 * Lado sem região continua ocupando o lugar dele: a direita nunca vira meio.
 *
 * @param askCenter mostra "Olhe para o meio" (o olhar ainda não vale).
 * @param position o olhar está travado: o meio mostra o que fazer, e o ponto a olhar fica por cima, **onde a calibração o mostra**. O centro
 *   refeito ali vale para todas as telas, e o meio de algumas é mais baixo.
 * @param draft o que está escrito, no meio: olhar para ele não escolhe nada. Não nulo = teclado, com a forma dele ([KEYBOARD_PORTRAIT]).
 */
@Composable
internal fun DirectionBoard(
    slots: List<Slot>,
    progress: SelectionProgress,
    askCenter: Boolean,
    landscape: Boolean,
    onAction: (UiAction) -> Unit,
    modifier: Modifier = Modifier,
    draft: String? = null,
    position: PositionUi? = null,
) {
    Box(modifier) {
        Sides(slots, progress, askCenter, landscape, onAction, Modifier.fillMaxSize(), draft, position)
        position?.look?.let { LookTarget(it, Modifier.fillMaxSize().padding(bottom = MESSAGE_HEIGHT)) }
    }
}

@Composable
private fun Sides(
    slots: List<Slot>,
    progress: SelectionProgress,
    askCenter: Boolean,
    landscape: Boolean,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
    draft: String?,
    position: PositionUi?,
) {
    val keyboard = draft != null
    val card: @Composable (Direction, Modifier) -> Unit = { direction, cardModifier ->
        val slot = slots.firstOrNull { it.direction == direction }
        if (slot == null) {
            Spacer(cardModifier)
        } else {
            RegionCard(
                direction = direction,
                title = slot.title,
                items = slot.items,
                fraction = if (progress.direction == direction) progress.fraction else 0f,
                tone = slot.tone,
                onSelect = { onAction(slot.action) },
                onItem = { onAction(UiAction.SelectItem(it)) },
                modifier = cardModifier,
                wide = if (keyboard) landscape || direction.isVertical else landscape && direction.isVertical,
                dense = keyboard,
            )
        }
    }
    if (draft != null) {
        val shape = if (landscape) KEYBOARD_LANDSCAPE else KEYBOARD_PORTRAIT
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            card(Direction.UP, Modifier.fillMaxWidth().weight(shape.up))
            Row(Modifier.fillMaxWidth().weight(shape.row), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                card(Direction.LEFT, Modifier.weight(shape.left).fillMaxHeight())
                Center(askCenter, landscape, Modifier.weight(shape.middle).fillMaxHeight(), position, draft)
                card(Direction.RIGHT, Modifier.weight(shape.right).fillMaxHeight())
            }
            card(Direction.DOWN, Modifier.fillMaxWidth().weight(shape.down))
        }
        return
    }
    val hasUp = slots.any { it.direction == Direction.UP }
    val down = slots.firstOrNull { it.direction == Direction.DOWN }
    // Em paisagem a altura é curta: "Voltar" desce para a coluna do meio e não tira altura dos lados.
    val downInMiddle = landscape && down?.small == true

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasUp) card(Direction.UP, Modifier.fillMaxWidth().weight(1f))
        Row(Modifier.fillMaxWidth().weight(if (landscape) 1.9f else 1.7f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            card(Direction.LEFT, Modifier.weight(1f).fillMaxHeight())
            Column(
                modifier = Modifier.weight(if (landscape) 0.8f else 0.6f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Center(askCenter, landscape, Modifier.fillMaxWidth().weight(1f), position)
                if (downInMiddle) card(Direction.DOWN, Modifier.fillMaxWidth().height(SMALL_HEIGHT))
            }
            card(Direction.RIGHT, Modifier.weight(1f).fillMaxHeight())
        }
        if (down != null && !downInMiddle) {
            val height = if (down.small) Modifier.height(SMALL_HEIGHT) else Modifier.weight(1f)
            card(Direction.DOWN, Modifier.fillMaxWidth().then(height))
        }
    }
}

/**
 * Proporções do teclado, as mesmas em todos os níveis dele: nada muda de lugar entre uma letra e outra. Contas para a tela de 6"
 * (328 × 488 dp em pé, 560 × 248 deitada, sem os vãos), com treze letras em ESQUERDA e em CIMA e duas linhas de nomes em BAIXO.
 */
private class KeyboardShape(val up: Float, val row: Float, val down: Float, val left: Float, val middle: Float, val right: Float)

private val KEYBOARD_PORTRAIT = KeyboardShape(up = 100f, row = 272f, down = 116f, left = 130f, middle = 88f, right = 110f)
private val KEYBOARD_LANDSCAPE = KeyboardShape(up = 60f, row = 128f, down = 60f, left = 232f, middle = 130f, right = 198f)

private val Direction.isVertical get() = this == Direction.UP || this == Direction.DOWN

/** Ponto de referência parado no centro. O pedido fica acima dele, ou abaixo se há [draft] em cima: o ponto não muda de lugar. */
@Composable
private fun Center(ask: Boolean, landscape: Boolean, modifier: Modifier, position: PositionUi?, draft: String? = null) {
    if (position != null) return OutOfPlace(position, landscape, modifier)
    Box(modifier.testTag(CENTER_TAG), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            drawCircle(Color(OUTLINE), radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
            if (ask) drawCircle(Color(OUTLINE), radius = size.minDimension / 4)
        }
        if (ask || draft != null) {
            val half = Modifier.fillMaxWidth()
            val request = @Composable { place: Modifier ->
                if (ask) FitText("Olhe para o meio", Tone.SCREEN, place, maxSp = if (landscape) 18 else 16) else Spacer(place)
            }
            Column(Modifier.fillMaxSize()) {
                when {
                    draft == null -> request(half.weight(1f))
                    draft.isEmpty() -> Spacer(Modifier.weight(1f))
                    else -> TailText(draft, Tone.SCREEN, half.weight(1f).testTag(DRAFT_TAG))
                }
                Spacer(Modifier.height(24.dp))
                if (draft == null) Spacer(Modifier.weight(1f)) else request(half.weight(1f))
            }
        }
    }
}

/** Com ponto a olhar, só a mensagem, na metade de baixo: o ponto está mais em cima. Sem ele, o guia do celular e a mensagem. */
@Composable
private fun OutOfPlace(position: PositionUi, landscape: Boolean, modifier: Modifier) {
    val message = @Composable { place: Modifier -> FitText(position.message, Tone.SCREEN, place, maxSp = if (landscape) 18 else 16) }
    val shape = modifier.testTag(CENTER_TAG)
    if (position.look != null) {
        Column(shape) {
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(24.dp))
            message(Modifier.fillMaxWidth().weight(1f))
        }
    } else if (landscape) { // a altura é curta
        Row(shape, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PlaceGuide(position.mold, position.outline, position.arrow, Modifier.weight(0.7f).fillMaxHeight())
            message(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(shape, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlaceGuide(position.mold, position.outline, position.arrow, Modifier.fillMaxWidth().weight(0.7f))
            message(Modifier.fillMaxWidth().weight(1f))
        }
    }
}

internal const val CENTER_TAG = "centro"
internal const val DRAFT_TAG = "rascunho"
private val SMALL_HEIGHT = 56.dp
