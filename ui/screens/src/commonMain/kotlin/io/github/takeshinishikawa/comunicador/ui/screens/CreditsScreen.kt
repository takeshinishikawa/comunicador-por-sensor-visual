package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** Um componente de terceiro. [license] é o nome curto; [text], a licença inteira com os avisos dela. */
class Credit(val name: String, val license: String, val copyright: String, val use: String, val text: String)

/** O endereço fica como texto: o app não abre o navegador. A quebra é aqui porque a linha inteira não cabe num celular em pé. */
internal const val CREDITS_INTRO: String = "Este app é gratuito, de código aberto, e usa o trabalho de outros projetos. Toque em um para ler a licença. Código e lista completa:\n" +
    "github.com/takeshinishikawa/\ncomunicador-por-sensor-visual"
internal const val CREDITS_MISSING: String = "Não consegui abrir a lista. Ela também está no endereço do projeto:\ngithub.com/takeshinishikawa/\ncomunicador-por-sensor-visual"

/** Créditos e licenças, a partir do Ritmo: a lista e, ao tocar, o texto inteiro. Lista vazia de [load] = não deu para ler. */
@Composable
internal fun CreditsContent(load: suspend () -> List<Credit>, onClose: () -> Unit, modifier: Modifier) {
    val credits by produceState<List<Credit>?>(null) { value = load() }
    var open by remember { mutableStateOf<Credit?>(null) }
    val place = rememberScrollState() // voltar do texto devolve a lista onde estava
    Column(modifier.semantics { paneTitle = "Créditos e licenças" }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val credit = open
        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BarButton(
                text = if (credit == null) "Voltar ao Ritmo" else "Voltar à lista",
                onClick = { if (credit == null) onClose() else open = null },
                modifier = Modifier.width(112.dp).fillMaxHeight(),
            )
            FitText(credit?.name ?: "Créditos e licenças", Tone.SCREEN, Modifier.weight(1f).fillMaxHeight().semantics { heading() }, maxSp = 22)
        }
        if (credit == null) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScrollWithBar(place).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val all = credits ?: return@Column
                Text(if (all.isEmpty()) CREDITS_MISSING else CREDITS_INTRO, style = MaterialTheme.typography.bodyLarge)
                all.forEach { CreditItem(it) { open = it } }
            }
        } else {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScrollWithBar().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(credit.license, style = MaterialTheme.typography.bodyLarge)
                Text(credit.copyright, style = MaterialTheme.typography.bodyLarge)
                Text(credit.use, style = MaterialTheme.typography.bodyLarge)
                // Um texto por parágrafo: o leitor de tela anda de um em um, em vez de ler a licença inteira de uma vez.
                remember(credit) { credit.text.split("\n\n") }.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun CreditItem(credit: Credit, onClick: () -> Unit) {
    val content = Color(Tone.QUIET.content)
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(Tone.QUIET.background))
            .clickable(onClickLabel = "Ler a licença", role = Role.Button, onClick = onClick).padding(12.dp),
    ) {
        Text(credit.name, color = content, style = MaterialTheme.typography.titleMedium)
        Text(credit.license, color = content, style = MaterialTheme.typography.bodyLarge)
        Text(credit.copyright, color = content, style = MaterialTheme.typography.bodyLarge)
        Text(credit.use, color = content, style = MaterialTheme.typography.bodyLarge)
    }
}
