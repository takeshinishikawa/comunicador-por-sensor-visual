package io.github.takeshinishikawa.comunicador

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test

/** Abre a Activity de verdade, com o manifesto mesclado. API 35: a 36 simulada pede JDK 21, e a CI usa o 17. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTest {
    @Test
    fun opensOnTheNotice() = runAndroidComposeUiTest<MainActivity> {
        onNodeWithText("Versão de teste.").assertIsDisplayed()
        onNodeWithText(BuildConfig.VERSION_NAME).assertIsDisplayed()
    }
}
