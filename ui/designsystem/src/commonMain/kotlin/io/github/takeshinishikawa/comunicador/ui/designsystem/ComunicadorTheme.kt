package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Cor de [Tone] pronta para o Compose. */
internal fun Long.toColor(): Color = Color(this)

private val Colors = darkColorScheme(
    primary = Tone.REGION.fill.toColor(),
    onPrimary = Tone.REGION.content.toColor(),
    background = Tone.SCREEN.background.toColor(),
    onBackground = Tone.SCREEN.content.toColor(),
    surface = Tone.SCREEN.background.toColor(),
    onSurface = Tone.SCREEN.content.toColor(),
    surfaceVariant = Tone.QUIET.background.toColor(),
    onSurfaceVariant = Tone.QUIET.content.toColor(),
    outline = OUTLINE.toColor(),
)

// Entrelinha em `em`: acompanha a letra quando a fonte do sistema ou o ajuste ao espaço muda o tamanho.
private val Letters = Typography().run {
    fun TextStyle.sized(size: Int, weight: FontWeight) =
        copy(fontSize = size.sp, lineHeight = 1.2.em, fontWeight = weight, letterSpacing = 0.em)
    copy(
        headlineMedium = headlineMedium.sized(28, FontWeight.Bold),
        headlineSmall = headlineSmall.sized(24, FontWeight.Medium),
        titleLarge = titleLarge.sized(22, FontWeight.SemiBold),
        bodyLarge = bodyLarge.sized(18, FontWeight.Normal),
    )
}

/** Base de toda tela do app: tema escuro, letras em sp e fundo ocupando a tela inteira. */
@Composable
fun ComunicadorTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Letters) {
        Surface(modifier = Modifier.fillMaxSize(), content = content)
    }
}
