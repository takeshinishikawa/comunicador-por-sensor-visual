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

/** O botão que testa a campainha. @property label o que ele faz ou, durante e depois do teste, o que se vê dele: o lugar e o tamanho não mudam. */
class BellTestButton(val label: String, val onPress: () -> Unit)

/**
 * A voz do celular e o teste da campainha, no alto da seção Voz e campainha: como está a voz e o botão que a resolve. Os textos e a tela que se abre são de `:app`.
 *
 * @property problem o que há com a voz, em poucas palavras, no botão da seção; `null` = nada a resolver.
 * @property action texto do botão; `null` = nada a resolver aqui.
 * @property asked quantas vezes tocaram na faixa da voz: cada uma abre a seção e traz esta parte à vista.
 * @property bell `null` = sem o teste.
 */
class VoiceSetup(
    val message: String,
    val problem: String?,
    val action: String?,
    val asked: Int,
    val bell: BellTestButton? = null,
    val onFix: () -> Unit,
)

@Composable
internal fun VoiceSection(voice: VoiceSetup, button: Modifier) {
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(voice.asked) { if (voice.asked > 0) place.bringIntoView(Rect(0f, 0f, 1f, 1f)) }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(place), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Line(voice.message, if (voice.problem != null) Tone.WARNING else null)
        if (voice.action != null) BarButton(voice.action, voice.onFix, button, Tone.REGION)
        if (voice.bell != null) BarButton(voice.bell.label, voice.bell.onPress, button, Tone.REGION)
    }
}
