package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp

/**
 * Texto inteiro na maior letra que cabe no espaço dado por [modifier] (que precisa limitar largura e altura), sem partir
 * palavra. Se não couber nem na menor letra, rola.
 */
@Composable
fun FitText(
    text: String,
    tone: Tone,
    modifier: Modifier = Modifier,
    maxSp: Int = 22,
    floorDp: Int = TEXT_FLOOR_DP,
    textAlign: TextAlign = TextAlign.Center,
) {
    val align = if (textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart
    BoxWithConstraints(modifier, contentAlignment = align) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleLarge
        val fontScale = LocalDensity.current.fontScale
        val sizes = remember(maxSp, floorDp, fontScale) { fitSizes(maxSp, fontScale, floorDp) }
        val fitting = remember(text, sizes, constraints, measurer, style) {
            sizes.firstOrNull { size ->
                val height = measurer.heightOf(text, style, size, constraints.maxWidth)
                height != null && height <= constraints.maxHeight
            }
        }
        Text(
            text = text,
            color = tone.content.toColor(),
            style = style.copy(fontSize = (fitting ?: sizes.last()).sp, textAlign = textAlign),
            modifier = if (fitting == null && constraints.hasBoundedHeight) {
                Modifier.verticalScroll(rememberScrollState())
            } else {
                Modifier
            },
        )
    }
}

/**
 * Uma palavra ou nome curto num lado estreito: inteiro na maior letra que cabe; se só coubesse miúdo, a palavra longa parte com
 * hífen ([breakLongWords]). Se nada couber, rola, como [FitText].
 */
@Composable
internal fun FitWord(text: String, tone: Tone, modifier: Modifier = Modifier, maxSp: Int = 28) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleLarge
        val fontScale = LocalDensity.current.fontScale
        val shown = remember(text, fontScale, constraints, measurer, style) {
            fun fits(candidate: String, size: Float) =
                measurer.heightOf(candidate, style, size, constraints.maxWidth)?.let { it <= constraints.maxHeight } == true
            val broken = breakLongWords(text, LONGEST_PIECE)
            val easy = fitSizes(maxSp, fontScale, EASY_DP).any { fits(text, it) }
            if (easy || fitSizes(maxSp, fontScale).none { fits(broken, it) }) text else broken
        }
        FitText(shown, tone, Modifier.fillMaxSize(), maxSp = maxSp)
    }
}

/** O fim de [text] na maior letra em que ele cabe inteiro, ou o que couber na menor ([tailThatFits]). Não rola nem é tocável. */
@Composable
fun TailText(text: String, tone: Tone, modifier: Modifier = Modifier, maxSp: Int = 24) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleLarge
        val fontScale = LocalDensity.current.fontScale
        val (shown, size) = remember(text, fontScale, constraints, measurer, style) {
            fun fits(candidate: String, size: Float) =
                measurer.heightOf(candidate, style, size, constraints.maxWidth)?.let { it <= constraints.maxHeight } == true
            val sizes = fitSizes(maxSp, fontScale, EASY_DP)
            val size = sizes.firstOrNull { fits(text, it) } ?: sizes.last()
            tailThatFits(text) { fits(it, size) } to size
        }
        Text(shown, color = tone.content.toColor(), style = style.copy(fontSize = size.sp, textAlign = TextAlign.Center))
    }
}

/** Abaixo disto a letra ainda se lê, mas de perto. */
private const val EASY_DP = 16
private const val LONGEST_PIECE = 11

/** Altura em px, ou `null` se uma palavra não cabe na largura (e seria partida ao meio). */
internal fun TextMeasurer.heightOf(text: String, style: TextStyle, sizeSp: Float, width: Int): Int? {
    if (width <= 0) return null
    val layout = measure(text, style.copy(fontSize = sizeSp.sp), constraints = Constraints(maxWidth = width))
    return if (layout.multiParagraph.minIntrinsicWidth <= width) layout.size.height else null
}
