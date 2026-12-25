package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** O que falta para o olhar funcionar, dito a quem cuida. @property action texto do botão que resolve. */
class Invite(val message: String, val action: String, val onAccept: () -> Unit, val onDismiss: () -> Unit)

/** Os botões ficam fora da rolagem, sempre à vista; a barra com a campainha continua embaixo ou ao lado. */
@Composable
internal fun InviteContent(invite: Invite, modifier: Modifier) {
    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(invite.message, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
        }
        val button = Modifier.fillMaxWidth().height(64.dp)
        BarButton(invite.action, invite.onAccept, button, Tone.REGION)
        BarButton("Agora não, usar o toque", invite.onDismiss, button)
    }
}
