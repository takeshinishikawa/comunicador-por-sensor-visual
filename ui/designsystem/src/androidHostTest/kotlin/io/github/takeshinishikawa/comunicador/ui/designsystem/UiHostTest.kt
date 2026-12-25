package io.github.takeshinishikawa.comunicador.ui.designsystem

import android.content.pm.ActivityInfo
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Base dos testes de tela deste módulo: herde e use `runComposeUiTest { setContent { … } }`.
 * Gráficos nativos: sem eles toda letra mede 1 px, e teste de texto cortado passaria sempre.
 * API 35 porque o Android simulado da 36 pede JDK 21, e a CI usa o 17. Cópia igual em `:ui:designsystem` e `:ui:screens`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class UiHostTest {
    /** O teste abre uma ComponentActivity vazia, que o manifesto de uma biblioteca não declara. */
    @Before
    fun registerHostActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = app.packageName
                name = "androidx.activity.ComponentActivity"
            },
        )
    }
}
