package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/**
 * A voz do celular, no Ritmo: como está e o botão que resolve. Os textos e a tela que se abre são de `:app`.
 *
 * @property action texto do botão; `null` = nada a resolver aqui.
 * @property asked quantas vezes tocaram na faixa da voz: cada uma traz esta parte à vista.
 */
class VoiceSetup(val message: String, val missing: Boolean, val action: String?, val asked: Int, val onFix: () -> Unit)

@Composable
internal fun VoiceSection(voice: VoiceSetup, button: Modifier) {
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(voice.asked) { if (voice.asked > 0) place.bringIntoView(Rect(0f, 0f, 1f, 1f)) }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(place), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title("Voz e campainha")
        Line(voice.message, if (voice.missing) Tone.WARNING else null)
        if (voice.action != null) BarButton(voice.action, voice.onFix, button, Tone.REGION)
    }
}
