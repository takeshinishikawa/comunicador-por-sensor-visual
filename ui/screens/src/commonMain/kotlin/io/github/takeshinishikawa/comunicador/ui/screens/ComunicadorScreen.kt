package io.github.takeshinishikawa.comunicador.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.ui.designsystem.BarButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.BellButton
import io.github.takeshinishikawa.comunicador.ui.designsystem.FitText
import io.github.takeshinishikawa.comunicador.ui.designsystem.LocalQuiet
import io.github.takeshinishikawa.comunicador.ui.designsystem.StatusLine
import io.github.takeshinishikawa.comunicador.ui.designsystem.StatusStrip
import io.github.takeshinishikawa.comunicador.ui.designsystem.Tone
import io.github.takeshinishikawa.comunicador.ui.designsystem.statusLine
import kotlinx.coroutines.flow.StateFlow

/**
 * O app inteiro: desenha [state] e devolve em [onAction] o que foi tocado. Não decide seleção nem troca de tela.
 * Só guarda se o aviso inteiro, os créditos ou o diagnóstico estão à mostra e o que está sendo digitado no editor de frases. Use dentro de `ComunicadorTheme`.
 *
 * @param versionLabel versão instalada, mostrada no aviso e no Ritmo.
 * @param position o olhar travado por posição, por cima das telas de direção; `null` = não está.
 * @param invite pedido a quem cuida, no lugar das frases e só depois do aviso; `null` = nenhum.
 * @param alert aviso do aparelho, no lugar da faixa de estado; `null` = nenhum.
 * @param pin o app fixado na tela, no Ritmo; `null` = sem a opção.
 * @param copy a cópia das frases em arquivo, no Ritmo; `null` = sem ela.
 * @param voice a voz do celular, no Ritmo; `null` = sem essa parte.
 * @param diagnosis como o app está, com a medição de teste, aberto pelo Ritmo; `null` = sem a opção.
 * @param placement como pôr o celular, ao vivo, no convite de calibrar e na calibração que falhou; só é coletada enquanto está à mostra.
 * @param credits lê os créditos e licenças, abertos pelo Ritmo; `null` = sem a opção.
 */
@Composable
fun ComunicadorScreen(
    state: AppUiState,
    onAction: (UiAction) -> Unit,
    versionLabel: String,
    invite: Invite? = null,
    diagnosis: DiagnosisSetup? = null,
    position: PositionUi? = null,
    alert: AlertNotice? = null,
    pin: ScreenPin? = null,
    copy: PhraseFile? = null,
    voice: VoiceSetup? = null,
    credits: (suspend () -> List<Credit>)? = null,
    placement: StateFlow<PositionUi?>? = null,
) {
    var noticeOpen by rememberSaveable { mutableStateOf(true) }
    val started = hasStarted(state) || position?.look != null // há um ponto para a pessoa olhar
    LaunchedEffect(started) { if (started) noticeOpen = false }
    var creditsOpen by rememberSaveable { mutableStateOf(false) }
    var diagnosisOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.screen) {
        if (state.screen != AppScreen.PACE) {
            creditsOpen = false
            diagnosisOpen = false
        }
    }
    val voiceAsked = voice?.asked ?: 0
    LaunchedEffect(voiceAsked) {
        if (voiceAsked > 0) { // tocaram na faixa da voz: nada pode cobrir a resposta
            noticeOpen = false
            creditsOpen = false
            diagnosisOpen = false
        }
    }
    val act: (UiAction) -> Unit = { action ->
        noticeOpen = false
        onAction(action)
    }
    // Por cima do formulário o aviso o esconderia, e o Voltar do Android descartaria calado o que foi digitado: ali a faixa não abre.
    val writing = state.editor?.form != null
    val toggleNotice = { noticeOpen = !noticeOpen && !writing }

    // O teclado precisa da altura toda: ali o destaque não aumenta faixa nenhuma, toma o lugar de outra e ganha fundo.
    val typing = state.screen == AppScreen.KEYBOARD && !noticeOpen
    val warning = alert?.takeIf { it.fits(state) }
    // A faixa de estado só diria que está tudo bem.
    val calm = state.gaze == GazeAvailability.Available && state.bellHold == null && warning == null
    val highlighted = state.highlightText != null
    // Aqui, e não na tela do editor: girar o celular a desmonta, e o que foi digitado se perderia.
    val formText = rememberFormText(state.editor?.form)

    CompositionLocalProvider(LocalQuiet provides (state.speaking != null || state.bell.isActive)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
            // O teclado do Android encolhe esta caixa: sem somá-lo de volta, um celular em pé passaria por deitado com ele aberto.
            val keyboard = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
            val landscape = maxWidth > maxHeight + keyboard
            // Deitado, com o teclado do Android aberto: a altura que sobra é da campainha e do formulário; a faixa some, com o aviso do aparelho, até fechar o teclado.
            val cramped = landscape && state.screen == AppScreen.PHRASE_EDITOR && maxHeight < 200.dp
            val content: @Composable (Modifier) -> Unit = { modifier ->
                when {
                    noticeOpen -> Notice(versionLabel, modifier, onClose = toggleNotice)
                    invite != null && state.screen == AppScreen.PHRASES -> InviteContent(invite, placement, landscape, modifier)
                    creditsOpen && credits != null && state.screen == AppScreen.PACE -> CreditsContent(credits, onClose = { creditsOpen = false }, modifier)
                    diagnosisOpen && diagnosis != null && state.screen == AppScreen.PACE -> DiagnosisContent(diagnosis, onClose = { diagnosisOpen = false }, modifier)
                    else -> Content(
                        state, position, placement, versionLabel, pin, copy, voice, diagnosis?.let { { diagnosisOpen = true } }, credits?.let { { creditsOpen = true } },
                        formText, landscape, act, modifier,
                    )
                }
            }
            if (landscape) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!cramped) Row(
                            modifier = Modifier.fillMaxWidth().height(if (!highlighted || typing) 48.dp else 72.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            NoticeStrip(!writing, toggleNotice)
                            if (!typing || !highlighted || !calm) {
                                val share = if (warning != null && !(typing && highlighted)) 1.6f else 1f
                                Status(state, position, warning, act, Modifier.weight(share).fillMaxHeight())
                            }
                            val wide = if (typing && !calm) 0.7f else 1.4f
                            Highlight(state.highlightText, Modifier.weight(wide).fillMaxHeight(), card = typing)
                            PathAndStop(
                                state, act, pathModifier = Modifier.weight(if (typing && calm) 1.4f else 0.6f).fillMaxHeight(),
                                // O mesmo texto duas vezes só o deixaria menor; se é outro, o escrito também está no meio.
                                showDraft = !highlighted || (calm && state.highlightText != state.draft?.text),
                                showPath = warning == null, // na mesma linha, o aviso precisa da largura dele
                            )
                        }
                        content(Modifier.fillMaxWidth().weight(1f))
                    }
                    Column(Modifier.width(112.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Bar(state, act, bell = Modifier.fillMaxWidth().weight(1.6f), other = Modifier.fillMaxWidth().weight(1f), onlyBell = cramped)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NoticeStrip(!writing, toggleNotice)
                        val instead = typing && highlighted && !calm // a faixa de baixo está ocupada; o escrito está no meio
                        if (instead) Highlight(state.highlightText, Modifier.weight(1f).fillMaxHeight(), card = true)
                        PathAndStop(state, act, pathModifier = Modifier.weight(1f).fillMaxHeight(), showDraft = !instead)
                    }
                    // O texto em destaque toma o lugar da faixa quando ela só diria que está tudo bem. A altura do conjunto é a
                    // mesma com e sem faixa: perder o rosto ou começar o gesto não pode mexer os alvos.
                    Column(
                        modifier = Modifier.fillMaxWidth().height(if (highlighted && !typing) 120.dp else 52.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!highlighted || !calm) Status(state, position, warning, act, Modifier.fillMaxWidth().height(52.dp))
                        if (highlighted && (calm || !typing)) Highlight(state.highlightText, Modifier.fillMaxWidth().weight(1f), card = typing)
                    }
                    content(Modifier.fillMaxWidth().weight(1f))
                    Row(Modifier.fillMaxWidth().height(68.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Bar(state, act, bell = Modifier.weight(1.7f).fillMaxHeight(), other = Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
            val look = position?.look
            if (look != null && !noticeOpen) LookTarget(look, Modifier.fillMaxSize().padding(if (landscape) TARGETS_LANDSCAPE else TARGETS_PORTRAIT))
        }
    }
}

/**
 * O que cerca a área dos alvos da calibração: faixas de cima, barra da campainha e a mensagem ([MESSAGE_HEIGHT]). Com o olhar travado o
 * ponto a olhar fica no mesmo lugar, mesmo com texto em destaque: o centro refeito nele vale para todas as telas, e o meio de algumas é mais baixo.
 */
private val TARGETS_PORTRAIT = PaddingValues(top = 116.dp, bottom = 76.dp + MESSAGE_HEIGHT)
private val TARGETS_LANDSCAPE = PaddingValues(top = 56.dp, end = 120.dp, bottom = MESSAGE_HEIGHT)

@Composable
private fun Content(
    state: AppUiState,
    position: PositionUi?,
    placement: StateFlow<PositionUi?>?,
    versionLabel: String,
    pin: ScreenPin?,
    copy: PhraseFile?,
    voice: VoiceSetup?,
    onDiagnosis: (() -> Unit)?,
    onCredits: (() -> Unit)?,
    formText: FormText,
    landscape: Boolean,
    onAction: (UiAction) -> Unit,
    modifier: Modifier,
) {
    when (state.screen) {
        AppScreen.CALIBRATION -> CalibrationContent(state.calibration, state.settings, placement, landscape, onAction, modifier)
        AppScreen.PACE -> PaceContent(state.settings, versionLabel, pin, copy, voice, onDiagnosis, onCredits, onAction, modifier)
        AppScreen.PHRASE_EDITOR -> state.editor?.let { PhraseEditorContent(it, formText, onAction, modifier) }
        AppScreen.PHRASES, AppScreen.KEYBOARD, AppScreen.QUICK_PANEL, AppScreen.PAUSE -> DirectionBoard(
            slots = remember(state.screen, state.regions, state.breadcrumb, state.settings, state.bell) { slotsFor(state) },
            progress = state.progress,
            askCenter = (state.gaze == GazeAvailability.Available && !state.progress.armed && state.bellHold == null) || state.gaze == CENTER_CHECK,
            landscape = landscape,
            onAction = onAction,
            modifier = modifier,
            vertical = state.settings.isVertical,
            draft = state.draft?.text,
            position = position,
        )
    }
}

private val CENTER_CHECK = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)

/** Faixa curta, sempre à mostra; o toque abre e fecha o aviso inteiro, menos com o formulário do editor aberto. */
@Composable
private fun NoticeStrip(enabled: Boolean, onClick: () -> Unit) {
    val place = Modifier.width(100.dp).fillMaxHeight().semantics { if (!enabled) disabled() }
    BarButton("Versão de teste", onClick, place, description = "Versão de teste. Ler o aviso")
}

/**
 * O modo seguro vira botão de ligar o olhar, e "Falta calibrar", e o acerto de posição que não deu, viram botão de calibrar; menos na própria calibração, na Pausa, onde só valem Retomar e
 * Campainha, e no editor de frases, onde um toque sem querer jogaria fora o que foi digitado.
 */
@Composable
private fun Status(state: AppUiState, position: PositionUi?, alert: AlertNotice?, onAction: (UiAction) -> Unit, modifier: Modifier) {
    if (alert != null) return AlertStrip(alert, modifier)
    val uncalibrated = state.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED)
    val outOfPlace = state.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE) || state.gaze == CENTER_CHECK
    val touchable = state.screen != AppScreen.CALIBRATION && state.screen != AppScreen.PAUSE && state.screen != AppScreen.PHRASE_EDITOR
    val safeMode = state.gaze == GazeAvailability.Unavailable(GazeUnavailableReason.SAFE_MODE)
    val recalibrate = outOfPlace && position?.offersCalibration == true && touchable
    val line = when {
        (uncalibrated || outOfPlace) && state.bellHold == null && state.screen == AppScreen.CALIBRATION ->
            StatusLine("Calibrando o olhar.", Tone.QUIET, gazeOn = false)
        uncalibrated && state.bellHold == null && state.screen == AppScreen.PAUSE ->
            StatusLine("Olhar desligado: falta calibrar. Toque em Retomar para voltar.", Tone.WARNING, gazeOn = false)
        uncalibrated && state.bellHold == null && state.screen == AppScreen.PHRASE_EDITOR ->
            StatusLine("Olhar desligado: falta calibrar. O botão está no Ritmo.", Tone.WARNING, gazeOn = false)
        safeMode && state.bellHold == null && !touchable ->
            StatusLine("Olhar desligado: o app falhou várias vezes. Volte às frases para ligar de novo.", Tone.WARNING, gazeOn = false)
        recalibrate -> StatusLine("Olhar parado. Toque aqui para calibrar de novo ou use só o toque.", Tone.WARNING, gazeOn = false)
        else -> statusLine(state.gaze, holdingBell = state.bellHold != null, bellActive = state.bell.isActive)
    }
    StatusStrip(
        line = line,
        fraction = state.bellHold?.fraction ?: 0f,
        onClick = when {
            safeMode && touchable -> ({ onAction(UiAction.LeaveSafeMode) })
            recalibrate || (uncalibrated && touchable) -> ({ onAction(UiAction.StartCalibration) })
            else -> null
        },
        modifier = modifier,
    )
}

/**
 * Letra grande para quem cuida ler, principalmente quando a voz falha. O leitor de tela a lê mesmo em [LocalQuiet]: sem a voz do app, é a da pessoa.
 * @param card no teclado: faixa baixa, com fundo de aviso, porque ali a letra não cresce o bastante para chamar a atenção.
 */
@Composable
private fun Highlight(text: String?, modifier: Modifier, card: Boolean = false) {
    if (text == null) return
    val tone = if (card) Tone.WARNING else Tone.SCREEN
    val place = if (card) modifier.background(Color(tone.background), RoundedCornerShape(12.dp)).padding(horizontal = 6.dp) else modifier
    FitText(
        text = text,
        tone = tone,
        modifier = place.testTag(HIGHLIGHT_TAG).semantics { liveRegion = LiveRegionMode.Assertive },
        maxSp = 44,
        floorDp = if (card) 16 else 22,
    )
}

internal const val HIGHLIGHT_TAG = "destaque"

/** Caminho aberto, ou, com [showDraft], o texto escrito no teclado, e, durante a fala, "Parar". */
@Composable
private fun PathAndStop(state: AppUiState, onAction: (UiAction) -> Unit, pathModifier: Modifier, showDraft: Boolean, showPath: Boolean = true) {
    if (state.screen == AppScreen.PHRASES && state.breadcrumb.isNotEmpty()) {
        val path = state.breadcrumb.joinToString(" › ")
        if (showPath) FitText(path, Tone.SCREEN, pathModifier.semantics(mergeDescendants = true) { contentDescription = "Você está em: $path" }, maxSp = 18)
        if (needsBackButton(state)) BarButton("Voltar", { onAction(UiAction.Back) }, Modifier.width(80.dp).fillMaxHeight())
    }
    if (state.screen == AppScreen.KEYBOARD && showDraft) {
        val text = state.draft?.text.orEmpty() // inteiro, para quem conversa ler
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
private fun Bar(state: AppUiState, onAction: (UiAction) -> Unit, bell: Modifier, other: Modifier, onlyBell: Boolean = false) {
    BellButton(
        active = state.bell.isActive,
        holdFraction = state.bellHold?.fraction ?: 0f,
        onRing = { onAction(UiAction.RingBell) },
        onSilence = { onAction(UiAction.SilenceBell) },
        modifier = bell,
    )
    if (!onlyBell) barActions(state.screen, state.settings.isVertical).forEach { (label, action) -> BarButton(label, { onAction(action) }, other) }
}
