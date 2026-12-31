package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem

/**
 * Região de um dos lados da tela. Com vários itens mostra cada um como alvo de toque próprio; o resto do cartão escolhe o
 * grupo ([onSelect]). Sem itens, ou com um só que já dá nome à região, o cartão inteiro é um alvo.
 *
 * Palavra longa ganha hífen quando os itens só cabem assim.
 *
 * @param title vazio com vários itens = grupo sem nome: só a seta, e o espaço vai para os itens.
 * @param wide cartão baixo e largo: o título fica ao lado dos itens, não acima.
 * @param dense teclado: sem título (os itens já dizem o que é), letras com [MIN_KEY] e, no cartão estreito, a seta em cima do nome.
 */
@Composable
fun RegionCard(
    direction: Direction,
    title: String,
    items: List<RegionItem>,
    fraction: Float,
    tone: Tone,
    onSelect: () -> Unit,
    onItem: (String) -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    dense: Boolean = false,
) {
    val only = items.singleOrNull()?.takeIf { title.isBlank() || title == it.label }
    val single = if (items.isEmpty()) title else only?.label
    GazeTarget(
        fraction = fraction,
        tone = tone,
        onClick = if (only == null) onSelect else ({ onItem(only.id) }),
        modifier = modifier,
        description = when {
            single != null -> "${directionName(direction)}: $single"
            title.isBlank() -> "${directionName(direction)}: grupo com ${items.size} opções"
            else -> "${directionName(direction)}: $title, grupo com ${items.size} opções"
        },
    ) {
        val header = if (dense) "" else title
        when {
            single != null && dense && !wide -> Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(GAP),
            ) {
                DirectionArrow(direction, tone, Modifier.size(16.dp))
                FitWord(single, tone, Modifier.fillMaxWidth().weight(1f))
            }
            single != null -> Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(GAP),
            ) {
                DirectionArrow(direction, tone, Modifier.size(16.dp))
                val text = Modifier.weight(1f).fillMaxHeight()
                if (dense) FitWord(single, tone, text) else FitText(single, tone, text, maxSp = 30)
            }
            wide -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                Header(direction, header, tone, Modifier.width(if (header.isBlank()) 20.dp else 104.dp).fillMaxHeight())
                ItemGrid(items, tone, onItem, dense, Modifier.weight(1f).fillMaxHeight())
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(GAP)) {
                Header(direction, header, tone, Modifier.fillMaxWidth().height(if (header.isBlank()) 20.dp else 32.dp))
                ItemGrid(items, tone, onItem, dense, Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun Header(direction: Direction, title: String, tone: Tone, modifier: Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        DirectionArrow(direction, tone, Modifier.size(14.dp))
        if (title.isNotBlank()) FitText(title, tone, Modifier.weight(1f, fill = false).fillMaxHeight(), maxSp = 18)
    }
}

/** Todos os itens com a mesma letra, a maior que cabe; ver [fitGrid]. */
@Composable
private fun ItemGrid(items: List<RegionItem>, tone: Tone, onItem: (String) -> Unit, dense: Boolean, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleLarge
        val density = LocalDensity.current
        val minCell = if (dense && items.all { it.label.length == 1 }) MIN_KEY else MIN_TOUCH
        val (labels, fit) = remember(items, dense, constraints, density, measurer, style) {
            fun fitting(labels: List<String>) = with(density) {
                fitGrid(
                    labels = labels,
                    width = constraints.maxWidth,
                    height = constraints.maxHeight,
                    gap = GAP.roundToPx(),
                    padding = ITEM_PADDING.roundToPx(),
                    minCell = minCell.roundToPx(),
                    sizes = fitSizes(maxSp = 24, fontScale = fontScale),
                    columns = if (dense) items.size else MAX_COLUMNS,
                    measure = { label, size, width -> measurer.heightOf(label, style, size, width) },
                )
            }
            val whole = items.map { it.label }
            val first = fitting(whole)
            val broken = if (first.fits) whole else whole.map { breakLongWords(it, LONGEST_PIECE) }
            val second = if (broken == whole) first else fitting(broken)
            if (dense || second.fits) broken to second else whole to first
        }
        val column = if (fit.fits) Modifier.fillMaxSize() else Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
        Column(column, verticalArrangement = Arrangement.spacedBy(GAP)) {
            items.zip(labels).chunked(fit.columns).forEach { row ->
                val rowModifier = if (fit.fits) Modifier.weight(1f) else Modifier
                Row(rowModifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                    row.forEach { (item, label) ->
                        val shape = RoundedCornerShape(10.dp)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .then(if (fit.fits) Modifier.fillMaxHeight() else Modifier.heightIn(min = minCell))
                                .clip(shape)
                                .border(1.dp, OUTLINE.toColor(), shape)
                                .clickable(role = Role.Button) { onItem(item.id) }
                                .padding(ITEM_PADDING),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = tone.content.toColor(),
                                style = style.copy(fontSize = fit.sizeSp.sp, textAlign = TextAlign.Center),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val GAP = 4.dp
private val ITEM_PADDING = 3.dp
