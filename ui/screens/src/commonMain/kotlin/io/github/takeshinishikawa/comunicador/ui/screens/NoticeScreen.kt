package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton

/** Aviso obrigatório do app (especificação, seção 4): não encurtar nem reescrever. */
const val NOTICE_TEXT: String =
    "Aplicativo de comunicação. Não é um dispositivo médico nem um sistema de alarme. " +
        "Mantenha sempre um meio de comunicação de reserva."

const val TEST_VERSION_TEXT: String = "Versão de teste."

/** Tela provisória do `:app`: o aviso inteiro e a versão instalada. Sai quando a Activity usar [ComunicadorScreen]. */
@Composable
fun NoticeScreen(version: String) {
    Notice(version, Modifier.fillMaxSize().safeDrawingPadding(), onClose = null)
}

/** Aviso inteiro. Rola se não couber. @param onClose `null` = sem botão. */
@Composable
internal fun Notice(version: String, modifier: Modifier, onClose: (() -> Unit)?) {
    Column(modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(TEST_VERSION_TEXT, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(NOTICE_TEXT, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(version, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        if (onClose != null) BarButton("Entendi", onClose, Modifier.fillMaxWidth().height(64.dp))
    }
}
