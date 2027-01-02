package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/** O dedo já podia estar a caminho do que estava ali antes, e um toque duplo cairia no que apareceu embaixo dele. */
internal const val SETTLE_MILLIS = 700L

/** `false` durante [SETTLE_MILLIS] depois que [shown] toma o lugar de outro. O que já estava ali ao abrir, ou ao girar o celular, vale na hora. */
@Composable
internal fun rememberSettled(shown: Any?): Boolean {
    val opened = remember { BooleanArray(1) }
    var settled by remember(shown) { mutableStateOf(!opened[0]).also { opened[0] = true } }
    LaunchedEffect(shown) {
        delay(SETTLE_MILLIS)
        settled = true
    }
    return settled
}

/** Enquanto não [settled], nenhum toque na tela chega ao que está dentro. O leitor de tela aciona o botão pelo nome, e não por aqui. */
internal fun Modifier.ignoringTouchUntil(settled: Boolean): Modifier = if (settled) {
    this
} else {
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}
