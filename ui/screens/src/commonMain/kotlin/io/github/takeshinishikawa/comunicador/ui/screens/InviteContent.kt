package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * O que falta para o olhar funcionar, dito a quem cuida. @property action texto do botão que resolve.
 * @property details uma frase curta por linha. @property showsPlacement mostra como pôr o celular, ao vivo ([LivePlacement]).
 */
class Invite(
    val message: String,
    val action: String,
    val onAccept: () -> Unit,
    val onDismiss: () -> Unit,
    val dismiss: String = "Agora não, usar o toque",
    val details: List<String> = emptyList(),
    val showsPlacement: Boolean = false,
)

/**
 * Os botões ficam fora da rolagem, sempre à vista; a barra com a campainha continua embaixo ou ao lado. Um convite que toma o lugar de outro
 * (a voz chegou, e falta calibrar) só aceita toque depois de [SETTLE_MILLIS]: o dedo já podia estar a caminho do anterior. A posição ao vivo
 * muda sem passar por essa regra e sem mover nada.
 */
@Composable
internal fun InviteContent(invite: Invite, placement: StateFlow<PositionUi?>?, landscape: Boolean, modifier: Modifier) {
    val first = remember { invite.message }
    var settled by remember(invite.message) { mutableStateOf(invite.message == first) }
    LaunchedEffect(invite.message) {
        delay(SETTLE_MILLIS)
        settled = true
    }
    val buttons = @Composable {
        val button = Modifier.fillMaxWidth().height(64.dp)
        BarButton(invite.action, { if (settled) invite.onAccept() }, button, Tone.REGION)
        BarButton(invite.dismiss, { if (settled) invite.onDismiss() }, button)
    }
    val live = placement?.takeIf { invite.showsPlacement }
    val gap = Arrangement.spacedBy(12.dp)
    if (live == null) {
        Column(modifier.padding(8.dp), verticalArrangement = gap) {
            InviteText(invite, MaterialTheme.typography.headlineSmall, Modifier.fillMaxWidth().weight(1f))
            buttons()
        }
    } else if (landscape) {
        Row(modifier.padding(8.dp), horizontalArrangement = gap) {
            Column(Modifier.weight(0.52f).fillMaxHeight(), verticalArrangement = gap) {
                LivePlacement(live, beside = true, Modifier.fillMaxWidth().weight(1f))
                buttons()
            }
            InviteText(invite, MaterialTheme.typography.titleMedium, Modifier.weight(0.48f).fillMaxHeight())
        }
    } else {
        Column(modifier.padding(8.dp), verticalArrangement = gap) {
            LivePlacement(live, beside = true, Modifier.fillMaxWidth().height(PLACEMENT_HEIGHT))
            InviteText(invite, MaterialTheme.typography.titleMedium, Modifier.fillMaxWidth().weight(1f))
            buttons()
        }
    }
}

@Composable
private fun InviteText(invite: Invite, title: TextStyle, modifier: Modifier) {
    Column(modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Text(invite.message, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = title)
        invite.details.forEach { Text(it, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge) }
    }
}

private const val SETTLE_MILLIS = 700L
