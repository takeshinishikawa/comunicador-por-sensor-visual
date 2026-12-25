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
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.OUTLINE
import io.github.takeshinishikawa.comunicador.ui.designsystem.RegionCard
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/**
 * Cada região no lado para onde a pessoa olha, em retrato e em paisagem, e o meio vazio, onde o olhar descansa e rearma.
 * Lado sem região continua ocupando o lugar dele: a direita nunca vira meio.
 *
 * @param askCenter mostra "Olhe para o meio" (o olhar ainda não vale).
 */
@Composable
internal fun DirectionBoard(
    slots: List<Slot>,
    progress: SelectionProgress,
    askCenter: Boolean,
    landscape: Boolean,
    onAction: (UiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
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
                wide = landscape && (direction == Direction.UP || direction == Direction.DOWN),
            )
        }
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
                Center(askCenter, landscape, Modifier.fillMaxWidth().weight(1f))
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

/** Ponto de referência parado no centro. O pedido fica acima dele, para o ponto não mudar de lugar. */
@Composable
private fun Center(ask: Boolean, landscape: Boolean, modifier: Modifier) {
    Box(modifier.testTag(CENTER_TAG), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            drawCircle(Color(OUTLINE), radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
            if (ask) drawCircle(Color(OUTLINE), radius = size.minDimension / 4)
        }
        if (ask) {
            Column(Modifier.fillMaxSize()) {
                FitText("Olhe para o meio", Tone.SCREEN, Modifier.fillMaxWidth().weight(1f), maxSp = if (landscape) 18 else 16)
                Spacer(Modifier.height(24.dp))
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

internal const val CENTER_TAG = "centro"
private val SMALL_HEIGHT = 56.dp
