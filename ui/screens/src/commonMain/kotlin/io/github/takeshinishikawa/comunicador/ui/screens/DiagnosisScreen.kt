package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

/** "do app": num app de saúde, "Diagnóstico" sozinho pareceria falar da pessoa. */
internal const val DIAGNOSIS: String = "Diagnóstico do app"

/**
 * Como o app está, para quem cuida mandar a quem o ajuda.
 *
 * @property report as linhas do relatório, ao vivo; só é chamado com a tela à mostra. Vazio = ainda lendo.
 * @property onCopy recebe exatamente o que a tela mostra; `false` = o Android recusou.
 * @property measurement fica depois do relatório e não é copiada; `null` = sem ela.
 */
class DiagnosisSetup(val report: @Composable () -> List<String>, val onCopy: (String) -> Boolean, val measurement: TestMeasurement? = null)

/**
 * Teste no aparelho: os números, já em texto, e o interruptor da correção do descanso, para comparar com e sem ela.
 *
 * @param onRestCorrection trocar zera a medição.
 * @param failures botões que derrubam o app de propósito, com o que cada um faz; vazio no app publicado.
 */
class TestMeasurement(
    val lines: List<String>,
    val restCorrection: Boolean,
    val onRestCorrection: (Boolean) -> Unit,
    val failures: List<Pair<String, () -> Unit>> = emptyList(),
    val onReset: () -> Unit,
)

/** Diagnóstico, a partir do Ritmo e no lugar dele. Nada aqui se lê sozinho, a não ser a resposta de quem copiou: os números mudam sem parar. */
@Composable
internal fun DiagnosisContent(setup: DiagnosisSetup, onClose: () -> Unit, modifier: Modifier) {
    val report = setup.report()
    var copied by remember { mutableStateOf<Boolean?>(null) }
    val button = Modifier.fillMaxWidth().height(64.dp)
    Column(modifier.semantics { paneTitle = DIAGNOSIS }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BarButton("Voltar ao Ritmo", onClose, Modifier.width(112.dp).fillMaxHeight())
            FitText(DIAGNOSIS, Tone.SCREEN, Modifier.weight(1f).fillMaxHeight().semantics { heading() }, maxSp = 22)
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScrollWithBar().padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (report.isEmpty()) {
                Words("Lendo o celular.")
            } else {
                Words("Para pedir ajuda, copie o relatório e cole numa mensagem. O app não envia nada.")
                BarButton("Copiar relatório", { copied = setup.onCopy(report.joinToString("\n")) }, button, Tone.REGION)
                copied?.let { if (it) Line("Copiado. Cole numa mensagem para quem ajuda você.", Tone.YES) else Line("Não consegui copiar. Tire uma foto desta tela.", Tone.WARNING) }
                report.forEach { Words(it) }
            }
            setup.measurement?.let { Measurement(it, button) }
        }
    }
}

@Composable
private fun Measurement(measurement: TestMeasurement, button: Modifier) {
    Title("Medição de teste")
    Words("Não vai no relatório copiado.")
    measurement.lines.forEach { Words(it) }
    BarButton("Zerar a medição", measurement.onReset, button)
    listOf(true to "ligada", false to "desligada").forEach { (on, label) ->
        val chosen = on == measurement.restCorrection
        BarButton(
            text = "Correção do descanso: $label" + if (chosen) " (escolhido)" else "",
            onClick = { if (!chosen) measurement.onRestCorrection(on) },
            modifier = button.semantics { selected = chosen },
            tone = if (chosen) Tone.YES else Tone.QUIET,
        )
    }
    Words("Trocar zera a medição. Não fica gravado: volta ao padrão ao reabrir o app.")
    measurement.failures.forEach { (label, fail) -> BarButton(label, fail, button, Tone.WARNING) }
}

@Composable
private fun Words(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)
