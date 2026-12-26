package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.BellButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.StatusLine
import io.github.takeshinishikawa.comunicador.ui.designsystem.StatusStrip
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import io.github.takeshinishikawa.comunicador.ui.designsystem.statusLine

/**
 * O app inteiro: desenha [state] e devolve em [onAction] o que foi tocado. Não decide seleção nem troca de tela.
 * Única coisa que guarda: se o aviso inteiro está à mostra. Use dentro de `ComunicadorTheme`.
 *
 * @param versionLabel versão instalada, mostrada no aviso e no Ritmo.
 * @param invite pedido a quem cuida, no lugar das frases e só depois do aviso; `null` = nenhum.
 * @param measurement medição de teste, no fim do Ritmo; `null` = sem ela.
 */
@Composable
fun ComunicadorScreen(
    state: AppUiState,
    onAction: (UiAction) -> Unit,
    versionLabel: String,
    invite: Invite? = null,
    measurement: TestMeasurement? = null,
) {
    var noticeOpen by rememberSaveable { mutableStateOf(true) }
    val started = hasStarted(state)
    LaunchedEffect(started) { if (started) noticeOpen = false }
    val act: (UiAction) -> Unit = { action ->
        noticeOpen = false
        onAction(action)
    }
    val toggleNotice = { noticeOpen = !noticeOpen }

    // O teclado precisa da altura toda e já mostra o texto na faixa de cima: ali o destaque não aumenta faixa nenhuma.
    val typing = state.screen == AppScreen.KEYBOARD && !noticeOpen
    // A faixa de estado só diria que está tudo bem.
    val calm = state.gaze == GazeAvailability.Available && state.bellHold == null

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
        val landscape = maxWidth > maxHeight
        val content: @Composable (Modifier) -> Unit = { modifier ->
            when {
                noticeOpen -> Notice(versionLabel, modifier, onClose = toggleNotice)
                invite != null && state.screen == AppScreen.PHRASES -> InviteContent(invite, modifier)
                else -> Content(state, versionLabel, measurement, landscape, act, modifier)
            }
        }
        if (landscape) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(if (state.highlightText == null || typing) 48.dp else 72.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        NoticeStrip(toggleNotice)
                        Status(state, act, Modifier.weight(1f).fillMaxHeight())
                        if (!typing) Highlight(state.highlightText, Modifier.weight(1.4f).fillMaxHeight())
                        PathAndStop(state, act, pathModifier = Modifier.weight(if (typing && calm) 1.4f else 0.6f).fillMaxHeight())
                    }
                    content(Modifier.fillMaxWidth().weight(1f))
                }
                Column(Modifier.width(112.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Bar(state, act, bell = Modifier.fillMaxWidth().weight(1.6f), other = Modifier.fillMaxWidth().weight(1f))
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NoticeStrip(toggleNotice)
                    PathAndStop(state, act, pathModifier = Modifier.weight(1f).fillMaxHeight())
                }
                // O texto em destaque toma o lugar da faixa quando ela só diria que está tudo bem. A altura do conjunto é a
                // mesma com e sem faixa: perder o rosto ou começar o gesto não pode mexer os alvos.
                val highlighted = state.highlightText != null
                Column(
                    modifier = Modifier.fillMaxWidth().height(if (highlighted && !typing) 120.dp else 52.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!highlighted || !calm) Status(state, act, Modifier.fillMaxWidth().height(52.dp))
                    if (highlighted && (calm || !typing)) Highlight(state.highlightText, Modifier.fillMaxWidth().weight(1f))
                }
                content(Modifier.fillMaxWidth().weight(1f))
                Row(Modifier.fillMaxWidth().height(68.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Bar(state, act, bell = Modifier.weight(1.7f).fillMaxHeight(), other = Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun Content(
    state: AppUiState,
    versionLabel: String,
    measurement: TestMeasurement?,
    landscape: Boolean,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
) {
    when (state.screen) {
        AppScreen.CALIBRATION -> CalibrationContent(state.calibration, onAction, modifier)
        AppScreen.PACE -> PaceContent(state.settings, versionLabel, measurement, onAction, modifier)
        AppScreen.PHRASES, AppScreen.KEYBOARD, AppScreen.QUICK_PANEL, AppScreen.PAUSE -> DirectionBoard(
            slots = remember(state.screen, state.regions, state.breadcrumb, state.settings, state.bell) { slotsFor(state) },
            progress = state.progress,
            askCenter = state.gaze == GazeAvailability.Available && !state.progress.armed && state.bellHold == null,
            landscape = landscape,
            onAction = onAction,
            modifier = modifier,
            draft = state.draft?.text,
        )
    }
}

/** Faixa curta, sempre à mostra; o toque abre e fecha o aviso inteiro. */
@Composable
private fun NoticeStrip(onClick: () -> Unit) {
    BarButton("Versão de teste", onClick, Modifier.width(100.dp).fillMaxHeight(), description = "Versão de teste. Ler o aviso")
}

/** "Falta calibrar" vira botão de calibrar, menos na própria calibração e na Pausa, onde só valem Retomar e Campainha. */
@Composable
private fun Status(state: AppUiState, onAction: (UiAction) -> Unit, modifier: Modifier) {
    val uncalibrated = state.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)
    val line = when {
        uncalibrated && state.bellHold == null && state.screen == AppScreen.CALIBRATION ->
            StatusLine("Calibrando o olhar.", Tone.QUIET, gazeOn = false)
        uncalibrated && state.bellHold == null && state.screen == AppScreen.PAUSE ->
            StatusLine("Olhar desligado: falta calibrar. Toque em Retomar para voltar.", Tone.WARNING, gazeOn = false)
        else -> statusLine(state.gaze, holdingBell = state.bellHold != null, bellActive = state.bell.isActive)
    }
    val canCalibrate = uncalibrated && state.screen != AppScreen.CALIBRATION && state.screen != AppScreen.PAUSE
    StatusStrip(
        line = line,
        fraction = state.bellHold?.fraction ?: 0f,
        onClick = if (canCalibrate) ({ onAction(UiAction.StartCalibration) }) else null,
        modifier = modifier,
    )
}

/** Letra grande para quem cuida ler, principalmente quando a voz falha. */
@Composable
private fun Highlight(text: String?, modifier: Modifier) {
    if (text == null) return
    FitText(
        text = text,
        tone = Tone.SCREEN,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        maxSp = 44,
        floorDp = 22,
    )
}

/** Caminho aberto, ou o texto escrito no teclado, e, durante a fala, "Parar". */
@Composable
private fun PathAndStop(state: AppUiState, onAction: (UiAction) -> Unit, pathModifier: Modifier) {
    if (state.screen == AppScreen.PHRASES && state.breadcrumb.isNotEmpty()) {
        val path = state.breadcrumb.joinToString(" › ")
        FitText(path, Tone.SCREEN, pathModifier.semantics(mergeDescendants = true) { contentDescription = "Você está em: $path" }, maxSp = 18)
        if (needsBackButton(state)) BarButton("Voltar", { onAction(UiAction.Back) }, Modifier.width(80.dp).fillMaxHeight())
    }
    if (state.screen == AppScreen.KEYBOARD) {
        // Inteiro, para quem conversa ler; em paisagem é também o lugar do texto em destaque.
        val text = state.highlightText ?: state.draft?.text.orEmpty()
        if (text.isEmpty()) {
            Spacer(pathModifier)
        } else {
            FitText(text, Tone.SCREEN, pathModifier.semantics(mergeDescendants = true) { contentDescription = "Texto escrito: $text" }, maxSp = 24)
        }
    }
    val speaking = state.speaking
    if (speaking != null) {
        BarButton("Parar", { onAction(UiAction.StopSpeech) }, Modifier.width(88.dp).fillMaxHeight(), Tone.WARNING, "Parar de falar: $speaking")
    }
}

/** Campainha em toda tela, mais os botões da tela; o tamanho de cada um vem de quem monta (linha ou coluna). */
@Composable
private fun Bar(state: AppUiState, onAction: (UiAction) -> Unit, bell: Modifier, other: Modifier) {
    BellButton(
        active = state.bell.isActive,
        holdFraction = state.bellHold?.fraction ?: 0f,
        onRing = { onAction(UiAction.RingBell) },
        onSilence = { onAction(UiAction.SilenceBell) },
        modifier = bell,
    )
    barActions(state.screen).forEach { (label, action) -> BarButton(label, { onAction(action) }, other) }
}
