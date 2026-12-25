package io.github.takeshinishikawa.comunicador

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.takeshinishikawa.comunicador.ui.designsystem.ComunicadorTheme
import io.github.takeshinishikawa.comunicador.ui.screens.NoticeScreen

/** Única Activity do app. Por enquanto mostra só o aviso; a ligação dos módulos entra no TK-085. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ComunicadorTheme { NoticeScreen(version = BuildConfig.VERSION_NAME) } }
    }
}
