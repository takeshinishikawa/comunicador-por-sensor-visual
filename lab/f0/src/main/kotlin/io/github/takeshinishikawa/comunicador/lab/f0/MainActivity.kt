package io.github.takeshinishikawa.comunicador.lab.f0

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Bancada da Fase 0 (TK-028, recortado): pede a câmera e abre a tela ao vivo. Menu de experimentos e exportador CSV
 * ficam para um próximo lote.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CameraPermissionGate { LiveScreen(lifecycleOwner = this) }
                }
            }
        }
    }

    private fun hasCamera(): Boolean =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private enum class PermissionState { UNKNOWN, GRANTED, DENIED, DENIED_FOREVER }

    @Composable
    private fun CameraPermissionGate(content: @Composable () -> Unit) {
        var state by remember { mutableStateOf(if (hasCamera()) PermissionState.GRANTED else PermissionState.UNKNOWN) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            state = when {
                granted -> PermissionState.GRANTED
                // Sem explicação a mostrar depois de negar = "não perguntar de novo": só pelas configurações.
                !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) -> PermissionState.DENIED_FOREVER
                else -> PermissionState.DENIED
            }
        }
        LaunchedEffect(Unit) {
            if (state == PermissionState.UNKNOWN) launcher.launch(Manifest.permission.CAMERA)
        }
        // Volta das configurações com a permissão dada.
        DisposableEffect(Unit) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && state != PermissionState.GRANTED && hasCamera()) {
                    state = PermissionState.GRANTED
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }

        when (state) {
            PermissionState.GRANTED -> content()
            PermissionState.UNKNOWN -> Message(
                text = "Este laboratório usa a câmera frontal para medir o olhar. " +
                    "As imagens ficam só na memória do celular: nada é gravado nem enviado.",
            )
            PermissionState.DENIED -> Message(
                text = "Sem a câmera, o laboratório não consegue medir o olhar. " +
                    "As imagens ficam só na memória do celular: nada é gravado nem enviado.",
                button = "Permitir câmera",
                onClick = { launcher.launch(Manifest.permission.CAMERA) },
            )
            PermissionState.DENIED_FOREVER -> Message(
                text = "A câmera foi negada. Para usar o laboratório, abra as configurações do app, " +
                    "toque em Permissões e permita a Câmera.",
                button = "Abrir configurações",
                onClick = {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                    )
                },
            )
        }
    }
}

@Composable
private fun Message(text: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = text, fontSize = 18.sp)
        if (button != null) Button(onClick = onClick) { Text(button) }
    }
}
