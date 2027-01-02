package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/** `true` = a pessoa está falando ou a campainha está em curso: o leitor de tela não lê nada sozinho. Tocar num item continua lendo. */
val LocalQuiet = compositionLocalOf { false }

/**
 * O leitor de tela lê [text], o texto deste item, sozinho quando ele muda, menos em [LocalQuiet]. O que mudou nesse meio tempo é lido no fim; o
 * que não mudou, não, enquanto o item continua na tela (um item que sai e volta é novo). Use sempre isto, e não `liveRegion`, para a tela nova não falar por cima da pessoa.
 */
@Composable
fun Modifier.readAloud(text: String): Modifier {
    val isLive = remember { Reading() }.isLive(text, LocalQuiet.current)
    return semantics { if (isLive) liveRegion = LiveRegionMode.Polite }
}

/**
 * Se um item pode ser lido sozinho. Não basta voltar a poder no fim da fala: o Compose avisa o leitor de toda propriedade que volta, e cada
 * frase dita faria reler a tela. Por isso o item calado só volta com um texto diferente do último que pôde ser lido.
 */
internal class Reading {
    private var muted = false
    private var heard: String? = null

    fun isLive(text: String, quiet: Boolean): Boolean {
        if (quiet) muted = true else if (text != heard) muted = false
        if (!muted) heard = text
        return !muted
    }
}
