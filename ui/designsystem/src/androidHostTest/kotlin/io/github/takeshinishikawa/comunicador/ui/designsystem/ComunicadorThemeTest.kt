package io.github.takeshinishikawa.comunicador.ui.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ComunicadorThemeTest : UiHostTest() {
    @Test
    fun themeIsDarkAndShowsTheContent() = runComposeUiTest {
        var background = Color.Unspecified
        setContent {
            ComunicadorTheme {
                background = MaterialTheme.colorScheme.background
                Text("conteúdo")
            }
        }
        onNodeWithText("conteúdo").assertIsDisplayed()
        assertTrue(background.luminance() < 0.1f, "fundo claro: $background")
    }
}
