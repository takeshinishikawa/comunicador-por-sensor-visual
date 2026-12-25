package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Base de toda tela do app: tema escuro e fundo ocupando a tela inteira. Provisório: cores e letras próprias vêm no TK-124. */
@Composable
fun ComunicadorTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize(), content = content)
    }
}
