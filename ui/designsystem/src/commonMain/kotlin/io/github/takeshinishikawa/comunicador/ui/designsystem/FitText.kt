package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.layout.BoxWithConstraints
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

/** Altura em px, ou `null` se uma palavra não cabe na largura (e seria partida ao meio). */
internal fun TextMeasurer.heightOf(text: String, style: TextStyle, sizeSp: Float, width: Int): Int? {
    if (width <= 0) return null
    val layout = measure(text, style.copy(fontSize = sizeSp.sp), constraints = Constraints(maxWidth = width))
    return if (layout.multiParagraph.minIntrinsicWidth <= width) layout.size.height else null
}
