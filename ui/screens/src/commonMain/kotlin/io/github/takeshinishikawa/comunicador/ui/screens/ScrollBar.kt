package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.OUTLINE

/** Rola na vertical e, quando há mais do que cabe, mostra uma barra à direita: sem ela ninguém sabe que há mais embaixo. */
@Composable
internal fun Modifier.verticalScrollWithBar(scroll: ScrollState = rememberScrollState()): Modifier {
    return drawWithContent {
        drawContent()
        val hidden = scroll.maxValue
        if (hidden in 1 until Int.MAX_VALUE) { // MAX_VALUE = ainda não medido
            val whole = size.height + hidden
            val width = 4.dp.toPx()
            drawRect(
                color = Color(OUTLINE),
                topLeft = Offset(size.width - width, size.height * scroll.value / whole),
                size = Size(width, size.height * size.height / whole),
            )
        }
    }.verticalScroll(scroll)
}
