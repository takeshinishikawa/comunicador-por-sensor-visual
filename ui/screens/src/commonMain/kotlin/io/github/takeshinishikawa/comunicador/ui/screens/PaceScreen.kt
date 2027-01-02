package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import io.github.takeshinishikawa.comunicador.ui.designsystem.readAloud

/** O app fixado na tela, para ninguém sair dele sem querer. [onChange] pede para fixar ou soltar; quem decide é o Android. */
class ScreenPin(val pinned: Boolean, val onChange: (Boolean) -> Unit)

/**
 * Ajustes: a tela de quem cuida, só por toque. Cada mudança vale na hora. Na primeira tela, o que mais se usa e as seções; o resto, a um toque.
 * A parte aberta está em [place]; a que toma o lugar de outra só aceita toque na tela depois de [SETTLE_MILLIS].
 */
@Composable
internal fun PaceContent(
    settings: AppSettings,
    place: ScreenPlace,
    version: String,
    pin: ScreenPin?,
    copy: PhraseFile?,
    voice: VoiceSetup?,
    diagnosis: DiagnosisSetup?,
    credits: (suspend () -> List<Credit>)?,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
) {
    val update = { changed: AppSettings -> onAction(UiAction.UpdateSettings(changed)) }
    val close = { place.part = null }
    val button = Modifier.fillMaxWidth().height(64.dp)
    val scroll = rememberScrollState() // voltar de uma parte devolve a primeira tela onde estava
    val area = modifier.ignoringTouchUntil(rememberSettled(place.part))
    when (place.part) {
        null -> FirstScreen(settings, voice?.problem, { place.part = it }, update, onAction, area, scroll)
        SettingsPart.VOICE -> Section(SettingsPart.VOICE, close, area) { VoiceSettings(settings, voice, button, update) }
        SettingsPart.DIRECTIONS -> Section(SettingsPart.DIRECTIONS, close, area) { Directions(settings, update) }
        SettingsPart.COPY -> Section(SettingsPart.COPY, close, area) {
            if (copy != null) PhraseFileSection(copy, settings, button)
            ForgetWords(button) { onAction(UiAction.ForgetWords) }
        }
        SettingsPart.PHONE -> Section(SettingsPart.PHONE, close, area) {
            if (pin != null) Pinning(pin, button)
            Text("Versão instalada: $version", style = MaterialTheme.typography.bodyLarge)
            SideBySide(listOfNotNull(SettingsPart.DIAGNOSIS.takeIf { diagnosis != null }, SettingsPart.CREDITS.takeIf { credits != null })) { next, half ->
                BarButton(next.title, { place.part = next }, half)
            }
        }
        // Só se abrem pelos botões acima, que só existem com eles.
        SettingsPart.DIAGNOSIS -> if (diagnosis != null) DiagnosisContent(diagnosis, close, area)
        SettingsPart.CREDITS -> if (credits != null) CreditsContent(credits, close, area)
    }
}

@Composable
private fun FirstScreen(
    settings: AppSettings,
    voiceProblem: String?,
    onOpen: (SettingsPart) -> Unit,
    update: (AppSettings) -> Unit,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
    scroll: ScrollState,
) {
    Column(
        modifier = modifier.semantics { paneTitle = "Ajustes" }.verticalScrollWithBar(scroll).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Title("Ajustes")
        SideBySide(listOf("Editar frases" to UiAction.OpenPhraseEditor, "Calibrar o olhar de novo" to UiAction.StartCalibration)) { (label, action), half ->
            BarButton(label, { onAction(action) }, half, Tone.REGION)
        }
        Stepper(
            title = "Tempo olhando para escolher",
            value = dwellLabel(settings.dwellMillis),
            less = "Diminuir o tempo",
            more = "Aumentar o tempo",
            onStep = { update(settings.copy(dwellMillis = stepDwell(settings.dwellMillis, it))) },
        )
        SideBySide(PACE_PRESETS, CHOICE_HEIGHT, least = 300.dp) { preset, third ->
            ChoiceButton("${preset.name}: ${dwellLabel(preset.dwellMillis)}", preset.dwellMillis == settings.dwellMillis, third) {
                update(settings.copy(dwellMillis = preset.dwellMillis))
            }
        }
        SettingsPart.SECTIONS.chunked(2).forEach { pair ->
            SideBySide(pair) { part, half ->
                val problem = voiceProblem.takeIf { part == SettingsPart.VOICE }
                BarButton(part.title + if (problem != null) ": $problem" else "", { onOpen(part) }, half, if (problem != null) Tone.WARNING else Tone.QUIET)
            }
        }
    }
}

/** Uma seção: por onde se volta fica fora do que rola, menos onde cabem poucas linhas (deitado ou com letra grande), para um aviso comprido caber inteiro. */
@Composable
private fun Section(part: SettingsPart, onClose: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.semantics { paneTitle = part.title }) {
        val low = maxHeight < 300.dp * LocalDensity.current.fontScale
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!low) PartHeader(part.title, onClose)
            Column(Modifier.fillMaxWidth().weight(1f).verticalScrollWithBar().padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (low) PartHeader(part.title, onClose)
                content()
            }
        }
    }
}

@Composable
private fun VoiceSettings(settings: AppSettings, voice: VoiceSetup?, button: Modifier, update: (AppSettings) -> Unit) {
    if (voice != null) VoiceSection(voice, button)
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
    val normal = settings.speechRate == 1f && settings.speechPitch == 1f
    ChoiceButton(if (normal) "Voz normal" else "Voltar à voz normal", normal, button) { update(settings.copy(speechRate = 1f, speechPitch = 1f)) }
}

@Composable
private fun Directions(settings: AppSettings, update: (AppSettings) -> Unit) {
    Title("Direções do olhar")
    SideBySide(DIRECTION_OPTIONS, CHOICE_HEIGHT) { (label, mode), half ->
        ChoiceButton(label, mode == settings.directionMode, half) { update(settings.copy(directionMode = mode)) }
    }
    Line(VERTICAL_WARNING, if (settings.isVertical) Tone.WARNING else null)
    Line(VERTICAL_NO_KEYBOARD)
    Title("Sim e não")
    // Nos lados, o olhar não alcança no modo só vertical.
    SideBySide(YES_NO_OPTIONS.filter { !settings.isVertical || it.mapping == YesNoMapping.UP_YES }, CHOICE_HEIGHT) { option, half ->
        ChoiceButton(option.label, option.isChosen(settings.panelYesNo), half) { update(settings.copy(yesNo = option.mapping)) }
    }
    Text(yesNoLabel(settings.panelYesNo), style = MaterialTheme.typography.bodyLarge)
}

/** Botões na mesma linha; um embaixo do outro com letra grande ou em menos de [least], para a letra deles não encolher. */
@Composable
internal fun <T> SideBySide(all: List<T>, height: Dp = 64.dp, least: Dp = 0.dp, button: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (LocalDensity.current.fontScale >= LARGE_FONT || maxWidth < least) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { all.forEach { button(it, Modifier.fillMaxWidth().height(height)) } }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { all.forEach { button(it, Modifier.weight(1f).height(height)) } }
        }
    }
}

/** Uma escolha entre poucas: a que vale é dita em texto, e não só na cor, e tocar nela não muda nada. */
@Composable
internal fun ChoiceButton(label: String, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    BarButton(
        text = label + if (chosen) " (escolhido)" else "",
        onClick = { if (!chosen) onChoose() },
        modifier = modifier.semantics { selected = chosen },
        tone = if (chosen) Tone.YES else Tone.QUIET,
    )
}

/** Três linhas sem encolher a letra: " (escolhido)" ocupa uma. */
private val CHOICE_HEIGHT = 72.dp

@Composable
private fun Pinning(pin: ScreenPin, button: Modifier) {
    Title("App na tela")
    val now = if (pin.pinned) "O app está fixado." else "Fixado, ninguém sai do comunicador sem querer. O Android pede para confirmar. Para usar o telefone, solte antes."
    Text(now, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.readAloud(now))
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
        Forget.DONE -> {
            val done = "Pronto: o teclado esqueceu as palavras aprendidas."
            Text(done, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.readAloud(done))
        }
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
                modifier = Modifier.weight(1f).readAloud(value),
            )
            BarButton("+", { onStep(1) }, Modifier.size(72.dp, 64.dp), description = more)
        }
    }
}
