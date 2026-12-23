package io.github.takeshinishikawa.comunicador.lab.f0

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier

/**
 * Spike de voz (TK-051), com ícone próprio no launcher ("Lab F0 · Voz") para não mexer na navegação da tela ao vivo.
 * A câmera só é pedida se o interruptor "câmera ligada" for usado.
 */
class VoiceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    VoiceScreen(lifecycleOwner = this)
                }
            }
        }
    }
}
