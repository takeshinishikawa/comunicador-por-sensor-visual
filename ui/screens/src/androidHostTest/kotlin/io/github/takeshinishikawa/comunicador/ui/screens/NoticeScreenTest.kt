package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.takeshinishikawa.comunicador.ui.designsystem.ComunicadorTheme
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class NoticeScreenTest : UiHostTest() {
    @Test
    fun showsTheWholeNoticeAndTheVersion() = runComposeUiTest {
        setContent { ComunicadorTheme { NoticeScreen(version = "0.1.7-abc") } }
        onNodeWithText("Versão de teste.").assertIsDisplayed()
        // Texto da especificação escrito por extenso: mudar a constante sem querer reprova aqui.
        onNodeWithText(
            "Aplicativo de comunicação. Não é um dispositivo médico nem um sistema de alarme. " +
                "Mantenha sempre um meio de comunicação de reserva.",
        ).assertIsDisplayed()
        onNodeWithText("0.1.7-abc").assertIsDisplayed()
    }
}
