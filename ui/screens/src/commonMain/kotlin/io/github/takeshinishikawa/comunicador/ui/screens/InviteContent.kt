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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import kotlinx.coroutines.delay

/** O que falta para o olhar funcionar, dito a quem cuida. @property action texto do botão que resolve. */
class Invite(val message: String, val action: String, val onAccept: () -> Unit, val onDismiss: () -> Unit, val dismiss: String = "Agora não, usar o toque")

/**
 * Os botões ficam fora da rolagem, sempre à vista; a barra com a campainha continua embaixo ou ao lado. Um convite que toma o lugar de outro
 * (a voz chegou, e falta calibrar) só aceita toque depois de [SETTLE_MILLIS]: o dedo já podia estar a caminho do anterior.
 */
@Composable
internal fun InviteContent(invite: Invite, modifier: Modifier) {
    val first = remember { invite.message }
    var settled by remember(invite.message) { mutableStateOf(invite.message == first) }
    LaunchedEffect(invite.message) {
        delay(SETTLE_MILLIS)
        settled = true
    }
    Column(modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(invite.message, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
        }
        val button = Modifier.fillMaxWidth().height(64.dp)
        BarButton(invite.action, { if (settled) invite.onAccept() }, button, Tone.REGION)
        BarButton(invite.dismiss, { if (settled) invite.onDismiss() }, button)
    }
}

private const val SETTLE_MILLIS = 700L
