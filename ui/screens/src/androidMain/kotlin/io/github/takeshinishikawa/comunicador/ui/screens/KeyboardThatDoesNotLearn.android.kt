package io.github.takeshinishikawa.comunicador.ui.screens

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

@Composable
internal actual fun KeyboardThatDoesNotLearn(content: @Composable () -> Unit) = InterceptPlatformTextInput(NO_LEARNING, content)

/** `KeyboardOptions` não tem esta opção: ela entra no pedido que o campo faz ao Android. */
private val NO_LEARNING = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod(
        object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                request.createInputConnection(outAttributes).also {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
        },
    )
}
