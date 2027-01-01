package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone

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

/** O app fixado na tela, para ninguém sair dele sem querer. [onChange] pede para fixar ou soltar; quem decide é o Android. */
class ScreenPin(val pinned: Boolean, val onChange: (Boolean) -> Unit)

/** Ritmo: tela do cuidador, só por toque. Cada mudança vale na hora. */
@Composable
internal fun PaceContent(
    settings: AppSettings,
    version: String,
    pin: ScreenPin?,
    copy: PhraseFile?,
    voice: VoiceSetup?,
    measurement: TestMeasurement?,
    onCredits: (() -> Unit)?,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
) {
    val update = { changed: AppSettings -> onAction(UiAction.UpdateSettings(changed)) }
    Column(
        modifier = modifier.verticalScrollWithBar().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Title("Ritmo")
        BarButton("Editar frases", { onAction(UiAction.OpenPhraseEditor) }, Modifier.fillMaxWidth().height(64.dp), Tone.REGION)
        if (voice != null) VoiceSection(voice, Modifier.fillMaxWidth().height(64.dp))
        Text("Para quem cuida: escolha por quanto tempo a pessoa precisa olhar para escolher.", style = MaterialTheme.typography.bodyLarge)
        val button = Modifier.fillMaxWidth().height(64.dp)
        PACE_PRESETS.forEach { preset ->
            val chosen = preset.dwellMillis == settings.dwellMillis
            BarButton(
                text = "${preset.name}: ${dwellLabel(preset.dwellMillis)}" + if (chosen) " (escolhido)" else "",
                onClick = { update(settings.copy(dwellMillis = preset.dwellMillis)) },
                modifier = button.semantics { selected = chosen },
                tone = if (chosen) Tone.YES else Tone.QUIET,
            )
        }
        Stepper(
            title = "Tempo olhando para escolher",
            value = dwellLabel(settings.dwellMillis),
            less = "Diminuir o tempo",
            more = "Aumentar o tempo",
            onStep = { update(settings.copy(dwellMillis = stepDwell(settings.dwellMillis, it))) },
        )
        Stepper(
            title = "Velocidade da voz",
            value = rateLabel(settings.speechRate),
            less = "Voz mais devagar",
            more = "Voz mais rápida",
            onStep = { update(settings.copy(speechRate = stepVoice(settings.speechRate, it, AppSettings.SPEECH_RATE))) },
        )
        Stepper(
            title = "Tom da voz",
            value = pitchLabel(settings.speechPitch),
            less = "Voz mais grave",
            more = "Voz mais aguda",
            onStep = { update(settings.copy(speechPitch = stepVoice(settings.speechPitch, it, AppSettings.SPEECH_PITCH))) },
        )
        val normalVoice = settings.speechRate == 1f && settings.speechPitch == 1f
        BarButton(
            text = if (normalVoice) "Voz normal (escolhido)" else "Voltar à voz normal",
            onClick = { if (!normalVoice) update(settings.copy(speechRate = 1f, speechPitch = 1f)) },
            modifier = button.semantics { selected = normalVoice },
            tone = if (normalVoice) Tone.YES else Tone.QUIET,
        )
        Title("Direções do olhar")
        DIRECTION_OPTIONS.forEach { (label, mode) ->
            val chosen = mode == settings.directionMode
            BarButton(
                text = label + if (chosen) " (escolhido)" else "",
                onClick = { if (!chosen) update(settings.copy(directionMode = mode)) },
                modifier = button.semantics { selected = chosen },
                tone = if (chosen) Tone.YES else Tone.QUIET,
            )
        }
        Line(VERTICAL_WARNING, if (settings.isVertical) Tone.WARNING else null)
        Line(VERTICAL_NO_KEYBOARD)
        Title("Sim e não")
        // Nos lados, o olhar não alcança no modo só vertical.
        YES_NO_OPTIONS.filter { !settings.isVertical || it.mapping == YesNoMapping.UP_YES }.forEach { option ->
            val chosen = option.isChosen(settings.panelYesNo)
            BarButton(
                text = option.label + if (chosen) " (escolhido)" else "",
                onClick = { if (!chosen) update(settings.copy(yesNo = option.mapping)) },
                modifier = button.semantics { selected = chosen },
                tone = if (chosen) Tone.YES else Tone.QUIET,
            )
        }
        Text(yesNoLabel(settings.panelYesNo), style = MaterialTheme.typography.bodyLarge)
        if (pin != null) Pinning(pin, button)
        if (copy != null) PhraseFileSection(copy, settings, button)
        ForgetWords(button) { onAction(UiAction.ForgetWords) }
        BarButton("Calibrar o olhar de novo", { onAction(UiAction.StartCalibration) }, button, Tone.REGION)
        Text("Versão instalada: $version", style = MaterialTheme.typography.bodyLarge)
        if (onCredits != null) BarButton("Créditos e licenças", onCredits, button)
        if (measurement != null) {
            Title("Medição de teste")
            measurement.lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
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
            Text("Trocar zera a medição. Não fica gravado: volta ao padrão ao reabrir o app.", style = MaterialTheme.typography.bodyLarge)
            measurement.failures.forEach { (label, fail) -> BarButton(label, fail, button, Tone.WARNING) }
        }
    }
}

@Composable
private fun Pinning(pin: ScreenPin, button: Modifier) {
    Title("App na tela")
    Text(
        if (pin.pinned) "O app está fixado." else "Fixado, ninguém sai do comunicador sem querer. O Android pede para confirmar. Para usar o telefone, solte antes.",
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    BarButton(if (pin.pinned) "Soltar o app" else "Fixar o app na tela", { pin.onChange(!pin.pinned) }, button)
    if (pin.pinned) {
        Text(
            "Para usar o telefone, solte o app antes; o celular pode pedir a senha. Se este botão não responder: segure Voltar e Recentes juntos ou, sem botões, deslize de baixo para cima e segure.",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** Só com confirmação: quem cuida pode tocar sem querer, e o que o teclado aprendeu não volta. */
@Composable
private fun ForgetWords(button: Modifier, onForget: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(Forget.CLOSED) }
    Title("Teclado")
    when (step) {
        Forget.CLOSED -> BarButton("Esquecer palavras aprendidas", { step = Forget.ASKING }, button)
        Forget.ASKING -> {
            Text(
                "Esquecer as palavras que o teclado aprendeu com esta pessoa? As frases e os ajustes ficam.",
                style = MaterialTheme.typography.bodyLarge,
            )
            BarButton("Sim, esquecer", { step = Forget.DONE; onForget() }, button, Tone.WARNING)
            BarButton("Não esquecer", { step = Forget.CLOSED }, button)
        }
        Forget.DONE -> Text(
            "Pronto: o teclado esqueceu as palavras aprendidas.",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

private enum class Forget { CLOSED, ASKING, DONE }

@Composable
internal fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

@Composable
private fun Stepper(title: String, value: String, less: String, more: String, onStep: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title(title)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BarButton("−", { onStep(-1) }, Modifier.size(72.dp, 64.dp), description = less)
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            BarButton("+", { onStep(1) }, Modifier.size(72.dp, 64.dp), description = more)
        }
    }
}
