package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.gaze.DirectionAccuracyTrial
import io.github.takeshinishikawa.comunicador.gaze.GuidedBeep
import io.github.takeshinishikawa.comunicador.gaze.GuidedOrientationProtocol
import io.github.takeshinishikawa.comunicador.gaze.GuidedOutput
import io.github.takeshinishikawa.comunicador.gaze.GuidedPrompt
import io.github.takeshinishikawa.comunicador.gaze.MovementPlan
import io.github.takeshinishikawa.comunicador.gaze.OrientationResult
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import io.github.takeshinishikawa.comunicador.gaze.TestOrientation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/** fps/latência e modo da câmera no fim de uma orientação (só exibido). */
internal data class PerfSnapshot(val fps: Float, val p50: Float, val p95: Float, val mode: String, val resolution: String)

/** Uma parte terminada, com o que só a tela sabe (desempenho). */
internal data class GuidedEntry(val result: OrientationResult, val perf: PerfSnapshot)

/** Estado do roteiro para a tela (atualizado a cada quadro e a cada tique). */
internal data class GuidedUi(
    val step: GuidedOrientationProtocol.Step = GuidedOrientationProtocol.Step.NOT_STARTED,
    val target: Direction? = null,
    val collecting: Boolean = false,
    val waitingOrientation: Boolean = false,
    val orientation: TestOrientation = TestOrientation.PORTRAIT,
    /** O aparelho está na posição que a parte pede. */
    val rotationOk: Boolean = true,
    val progress: Float = 0f,
    val pauseReason: GuidedOrientationProtocol.PauseReason? = null,
    /** Só no fim: por que acabou com parte por fazer. */
    val endReason: GuidedOrientationProtocol.EndReason? = null,
)

/**
 * Teste guiado retrato × paisagem (L04): liga o [GuidedOrientationProtocol] de `:gaze` à voz e aos bipes
 * ([GuideVoice]). Recebe os quadros da tela ao vivo (mesma câmera e mesmo Landmarker). Só agregados ficam em [results], em RAM.
 * Com [screenLongSideCm] (`NaN` = tela sem medida), roda o teste de movimento (TK-221) em vez dele.
 */
internal class GuidedSession(
    context: Context,
    scope: CoroutineScope,
    initialRotation: Int,
    val screenLongSideCm: Float? = null,
    private val snapshot: () -> PerfSnapshot,
) : GuidedOutput {
    val isMovementTest: Boolean = screenLongSideCm != null
    private val clock = Clock { System.nanoTime() }
    val voice = GuideVoice(context, scope, clock)
    private val prefs = context.getSharedPreferences(GuideVoice.PREFS, Context.MODE_PRIVATE)

    /** Nº desta execução (só um contador fica guardado): ímpar = retrato → paisagem, par = paisagem → retrato. */
    val runNumber: Int = prefs.getInt(KEY_RUNS, 0) + 1
    val order: List<TestOrientation> = if (runNumber % 2 == 1) {
        listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE)
    } else {
        listOf(TestOrientation.LANDSCAPE, TestOrientation.PORTRAIT)
    }
    val protocol = GuidedOrientationProtocol(
        clock, this, seed = System.nanoTime(), initialRotation = initialRotation, order = order,
        movement = screenLongSideCm?.let { MovementPlan(screenLongSideCm = it) },
    )

    var ui by mutableStateOf(GuidedUi())
        private set
    val results = mutableStateListOf<GuidedEntry>()

    fun start() {
        if (!isMovementTest) prefs.edit().putInt(KEY_RUNS, runNumber).apply() // o contador alterna a ordem do guiado
        protocol.start()
        refresh()
    }

    fun onFrame(f: FaceFeatures) {
        protocol.onFrame(f)
        refresh()
    }

    fun onTick() {
        protocol.onTick()
        refresh()
    }

    fun onRotation(rotation: Int) {
        protocol.onRotation(rotation)
        refresh()
    }

    fun pause(reason: GuidedOrientationProtocol.PauseReason = GuidedOrientationProtocol.PauseReason.USER) {
        protocol.pause(reason)
        refresh()
    }

    fun resume() {
        if (protocol.pauseReason == GuidedOrientationProtocol.PauseReason.NO_VOICE) {
            // A voz do sistema pode ter sido ativada agora: procura de novo e segue com a que houver.
            voice.recreateSystem {
                protocol.resume()
                refresh()
            }
            return
        }
        protocol.resume()
        refresh()
    }

    /** Sair na pausa: com uma parte pronta, mostra o resumo; devolve `false` se não há nada a guardar. */
    fun endEarly(): Boolean {
        if (results.isEmpty()) return false
        protocol.endEarly()
        refresh()
        return true
    }

    override fun say(id: Int, prompt: GuidedPrompt) {
        voice.say(if (isMovementTest) movementPromptText(prompt) else promptText(prompt)) { audible ->
            protocol.onSpeechDone(id, audible) // falas antigas são ignoradas pelo roteiro
            refresh()
        }
    }

    override fun stopSpeech() = voice.stopSpeech()

    override fun beep(beep: GuidedBeep) = voice.beep(beep)

    override fun orientationFinished(result: OrientationResult) {
        results += GuidedEntry(result, snapshot())
    }

    fun close() = voice.close()

    private fun refresh() {
        val p = protocol
        ui = GuidedUi(
            step = p.step,
            target = p.displayTarget,
            collecting = p.collecting,
            waitingOrientation = p.waitingForOrientation,
            orientation = p.orientation,
            rotationOk = p.rotationOk,
            progress = p.progress,
            pauseReason = p.pauseReason,
            endReason = p.endReason,
        )
    }

    private companion object {
        const val KEY_RUNS = "runs"
    }
}

/**
 * Texto falado de cada passo (PT-BR). **Curto**: a explicação fica na preparação e nas introduções; cada alvo é uma
 * palavra ou frase curta e o que um bipe já diz não é falado (fim do alvo = bipe de acerto/erro).
 */
internal fun promptText(p: GuidedPrompt): String = when (p) {
    GuidedPrompt.Preparation ->
        "Teste guiado. Celular no suporte, a uns quarenta e cinco centímetros, um pouco abaixo dos olhos. " +
            "Cabeça parada, só os olhos mexem. Não precisa ler a tela."
    is GuidedPrompt.AskOrientation -> (if (p.part <= 1) "Primeira parte: " else "Segunda parte: ") + when (p.orientation) {
        TestOrientation.PORTRAIT -> "celular em pé, câmera em cima."
        TestOrientation.LANDSCAPE -> "celular deitado, na horizontal."
    }
    is GuidedPrompt.WrongOrientation -> when (p.expected) {
        TestOrientation.PORTRAIT -> "Deixe o celular em pé. Se a tela não girar, ligue a rotação automática."
        TestOrientation.LANDSCAPE -> "Deite o celular. Se a tela não girar, ligue a rotação automática."
    }
    GuidedPrompt.NoFace -> "Não vejo seu rosto. Ajuste o celular."
    GuidedPrompt.CalibrationIntro ->
        "Calibração. Olhe para onde eu falar, sempre para fora do celular, bem longe da borda, até a próxima fala."
    is GuidedPrompt.LookAt -> (if (p.repeat) "Não vi seus olhos. De novo: " else "") + lookAt(p.target)
    is GuidedPrompt.TrialCue -> cue(p.target)
    GuidedPrompt.ReturnToCenter -> "Volte ao centro."
    is GuidedPrompt.RedoSide -> "Mais uma vez, bem longe. " + lookAt(p.target)
    GuidedPrompt.CalibrationRestart -> "Não deu certo. Vamos recomeçar."
    GuidedPrompt.CalibrationGaveUp ->
        "A calibração não deu certo. Confira a luz e se o rosto aparece inteiro. Esta parte fica sem medida."
    GuidedPrompt.TrialIntro ->
        "Agora o teste, vinte pedidos. Eu falo o lado e toca um bipe: olhe para lá, para fora do celular. " +
            "No bipe de resposta, volte ao ponto do centro."
    GuidedPrompt.LookCenter -> "Olhe o ponto do centro."
    GuidedPrompt.CenterUnstable -> "Não consegui ver seu olhar parado no centro. Vou encerrar esta parte."
    is GuidedPrompt.OrientationDone -> when (p.orientation) {
        TestOrientation.PORTRAIT -> "Fim da parte em pé."
        TestOrientation.LANDSCAPE -> "Fim da parte deitada."
    }
    is GuidedPrompt.Interrupted -> if (p.flipped) {
        "O celular virou de lado. Deixe parado que eu refaço a calibração."
    } else {
        "O celular girou. Volte para " +
            (if (p.expected == TestOrientation.PORTRAIT) "em pé" else "deitado") + " que eu refaço a calibração."
    }
    GuidedPrompt.Resumed -> "Vamos continuar."
    is GuidedPrompt.Move -> movementPromptText(p)
    GuidedPrompt.HoldStill -> "Fique assim. Olhe o ponto do centro."
    GuidedPrompt.MoveInterrupted -> "O celular girou. Volte como estava antes, que eu repito esta etapa."
    GuidedPrompt.CameraStopped -> "A câmera parou. Vá para a tela inicial do celular, volte e toque em Continuar."
    GuidedPrompt.Finished -> "Teste concluído. Pode fotografar os resultados."
    is GuidedPrompt.EndedEarly -> when (p.reason) {
        GuidedOrientationProtocol.EndReason.WAIT_LIMIT -> "Acabou o tempo de espera. Encerrei o teste."
        GuidedOrientationProtocol.EndReason.LEFT -> "Teste encerrado. Pode fotografar o resultado."
    }
}

/** Calibração: centro = o ponto no meio da tela; os lados, além da borda (explicado na introdução). */
private fun lookAt(d: Direction): String = when (d) {
    Direction.UP -> "Olhe para cima."
    Direction.DOWN -> "Olhe para baixo."
    Direction.LEFT -> "Olhe para a esquerda."
    Direction.RIGHT -> "Olhe para a direita."
    Direction.CENTER, Direction.UNKNOWN -> "Olhe o ponto do centro."
}

/** Teste: só o lado (a introdução explica; o bipe marca o início do tempo). */
private fun cue(d: Direction): String = when (d) {
    Direction.UP -> "Cima."
    Direction.DOWN -> "Baixo."
    Direction.LEFT -> "Esquerda."
    Direction.RIGHT -> "Direita."
    Direction.CENTER, Direction.UNKNOWN -> "Centro."
}

/**
 * Tela do teste guiado. Durante calibração e teste: fundo neutro, ponto no centro e, para os lados (além da borda),
 * seta grande na borda do lado pedido (apagada enquanto a voz fala, acesa durante a coleta), barra de progresso fina no topo e botão grande de pausar. Nenhum texto a
 * ler. [onExit] volta para a tela ao vivo.
 */
@Composable
internal fun GuidedTestScreen(session: GuidedSession, deviceLine: String, onExit: () -> Unit) {
    LaunchedEffect(session) { session.voice.prepare() }
    LaunchedEffect(session) { session.voice.playTones() }
    LaunchedEffect(session) {
        while (true) {
            session.onTick()
            delay(TICK_MILLIS)
        }
    }
    val ui = session.ui
    val running = ui.step != GuidedOrientationProtocol.Step.NOT_STARTED && ui.step != GuidedOrientationProtocol.Step.FINISHED
    val leavePause = { if (!session.endEarly()) onExit() }
    BackHandler {
        when {
            ui.step == GuidedOrientationProtocol.Step.PAUSED -> leavePause()
            running -> session.pause()
            else -> onExit()
        }
    }
    // Só para o toque fora dos botões parar aqui: sem ele, chegaria aos botões da tela ao vivo, que continua por baixo.
    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
        when {
            ui.step == GuidedOrientationProtocol.Step.NOT_STARTED -> StartPanel(session, onExit)
            ui.step == GuidedOrientationProtocol.Step.FINISHED ->
                if (session.isMovementTest) MovementSummary(session, deviceLine, onExit) else GuidedSummary(session, deviceLine, onExit)
            ui.step == GuidedOrientationProtocol.Step.PAUSED ->
                PausePanel(
                    noVoice = ui.pauseReason == GuidedOrientationProtocol.PauseReason.NO_VOICE,
                    hint = pauseHint(ui.pauseReason, hasResult = session.results.isNotEmpty()),
                    onResume = { session.resume() },
                    onExit = leavePause,
                )
            ui.waitingOrientation -> OrientationPanel(ui, session.voice.fallbackText, onPause = { session.pause() })
            else -> GuidedStage(ui, session.voice.fallbackText, onPause = { session.pause() })
        }
    }
}

private fun pauseHint(reason: GuidedOrientationProtocol.PauseReason?, hasResult: Boolean): String {
    val resume = if (reason == GuidedOrientationProtocol.PauseReason.NO_FRAMES) {
        "A câmera parou de enviar imagens. Vá para a tela inicial do celular e volte: isso religa a câmera. Depois toque " +
            "em Continuar; se repetir, saia do teste e reabra o app."
    } else {
        "Continuar recomeça o passo atual (alvo ou ponto)."
    }
    return if (hasResult) "$resume Sair do teste mostra o resultado já feito." else resume
}

@Composable
private fun StartPanel(session: GuidedSession, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (session.isMovementTest) {
                Label("Teste de movimento", size = 22, bold = true)
                MOVEMENT_START_TEXT.forEach { Label(it) }
            } else {
                Label("Teste guiado retrato × paisagem", size = 22, bold = true)
                Label(
                    "Tudo é falado: depois de tocar em Começar, você não precisa ler nada. Aumente o volume. " +
                        "Tenha um suporte para o celular: o teste pede em pé (retrato) e depois deitado (paisagem). " +
                        "Deixe a rotação automática da tela ligada.",
                )
                Label("Leva uns 3 a 4 minutos. No fim, fotografe a tela de resultados. Nada é gravado.")
                Label(
                    "Execução nº ${session.runNumber}: " + session.order.joinToString(" → ") { orientationName(it) } +
                        " (a ordem alterna a cada execução).",
                    color = Color(0xFFBBBBBB),
                )
            }
            Label(session.voice.status, color = Color(0xFF80D8FF))
            GuideRatePicker(session.voice)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = session.voice.ready,
                    onClick = { session.start() },
                    modifier = Modifier.height(64.dp).width(200.dp),
                ) { Text(if (session.voice.ready) "Começar" else "Preparando…", fontSize = 20.sp) }
                Spacer(Modifier.width(16.dp))
                OutlinedButton(onClick = onExit, modifier = Modifier.height(64.dp)) { Text("Sair") }
            }
        }
    }
}

@Composable
private fun OrientationPanel(ui: GuidedUi, fallbackText: String?, onPause: () -> Unit) {
    val wantPortrait = ui.orientation == TestOrientation.PORTRAIT
    val ok = ui.rotationOk
    Box(Modifier.fillMaxSize().background(STAGE)) {
        Column(
            Modifier.align(Alignment.Center).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(if (wantPortrait) 80.dp else 140.dp, if (wantPortrait) 140.dp else 80.dp)
                    .border(4.dp, if (ok) Color(0xFF7CFC00) else Color.White, RoundedCornerShape(12.dp)),
            )
            Label(if (wantPortrait) "Celular EM PÉ (retrato)" else "Celular DEITADO (paisagem)", size = 22, bold = true)
            Label(if (ok) "Posição certa. Olhe para a tela." else "Gire o celular. Se a tela não girar, ligue a rotação automática.")
            fallbackText?.let { Label(it, color = Color(0xFFBBBBBB)) } // fora da coleta: pode ler
        }
        PauseButton(Modifier.align(Alignment.BottomStart), onPause)
    }
}

@Composable
private fun GuidedStage(ui: GuidedUi, fallbackText: String?, onPause: () -> Unit) {
    Box(Modifier.fillMaxSize().background(STAGE)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            // Indicador mínimo: barra fina, sem texto.
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth(ui.progress.coerceIn(0f, 1f)).height(3.dp).background(Color(0xFF4A4D52)))
            // Centro = ponto no meio da tela. Os lados ficam ALÉM da borda (a voz pede "para fora do celular"): na tela,
            // só uma seta na borda do lado pedido. Nenhum texto a ler.
            val target = ui.target
            BigDot(Modifier.align(Alignment.Center), lit = ui.collecting && target == Direction.CENTER)
            val edge = when (target) {
                Direction.UP -> Alignment.TopCenter
                Direction.DOWN -> Alignment.BottomCenter
                Direction.LEFT -> Alignment.CenterStart
                Direction.RIGHT -> Alignment.CenterEnd
                else -> null
            }
            if (target != null && edge != null) EdgeArrow(target, Modifier.align(edge).padding(ARROW_MARGIN), lit = ui.collecting)
            // Texto do recurso só fora da coleta (preparação, fim de parte), longe dos alvos. Na coleta, a falta de
            // voz pausa o roteiro.
            if (ui.step == GuidedOrientationProtocol.Step.PREPARATION || ui.step == GuidedOrientationProtocol.Step.ORIENTATION_DONE) {
                fallbackText?.let {
                    Text(it, color = Color(0xFFBBBBBB), fontSize = 14.sp, modifier = Modifier.align(Alignment.TopCenter).padding(12.dp))
                }
            }
            PauseButton(Modifier.align(Alignment.BottomStart), onPause)
        }
    }
}

/** Seta grande apontando para fora da tela, na borda do lado [direction] (apagada enquanto a voz fala). */
@Composable
private fun EdgeArrow(direction: Direction, modifier: Modifier, lit: Boolean) {
    val color = if (lit) Color(0xFFFFD54F) else Color(0xFF6B6E72)
    Canvas(modifier.size(ARROW)) {
        val w = size.width
        val h = size.height
        // Seta para cima (ponta na borda); gira para os outros lados em torno do centro.
        val up = Path().apply {
            moveTo(w / 2f, 0f)
            lineTo(w, h * 0.5f)
            lineTo(w * 0.68f, h * 0.5f)
            lineTo(w * 0.68f, h)
            lineTo(w * 0.32f, h)
            lineTo(w * 0.32f, h * 0.5f)
            lineTo(0f, h * 0.5f)
            close()
        }
        val degrees = when (direction) {
            Direction.RIGHT -> 90f
            Direction.DOWN -> 180f
            Direction.LEFT -> 270f
            else -> 0f
        }
        rotate(degrees) { drawPath(up, color) }
    }
}

@Composable
private fun PauseButton(modifier: Modifier, onPause: () -> Unit) {
    Button(
        onClick = onPause,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E3134), contentColor = Color(0xFF9AA0A6)),
        modifier = modifier.padding(8.dp).width(128.dp).height(72.dp),
    ) { Text("Pausar", fontSize = 18.sp) }
}

@Composable
private fun BigDot(modifier: Modifier, lit: Boolean) {
    Box(modifier.size(DOT).background(if (lit) Color.White else Color(0xFF6B6E72), CircleShape)) {
        Box(Modifier.align(Alignment.Center).size(DOT / 3).background(if (lit) Color(0xFFE53935) else Color(0xFF45484C), CircleShape))
    }
}

/** Resultados de retrato e paisagem lado a lado, para fotografar. */
@Composable
private fun GuidedSummary(session: GuidedSession, deviceLine: String, onExit: () -> Unit) {
    val results = session.results
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp).verticalScroll(rememberScrollState())) {
            Label("Teste guiado — resultado (fotografe esta tela)", size = 15, bold = true)
            session.ui.endReason?.let { Label(endedEarlyLine(it, session.ui.orientation), bold = true, color = Color(0xFFFF8A80)) }
            Mono("versão ${BuildConfig.VERSION_NAME}")
            Mono("execução nº ${session.runNumber}  ordem: " + session.order.joinToString(" → ") { orientationName(it) })
            Mono("voz da guia: ${session.voice.rate.label} (${fmt(session.voice.rate.value, 1)}×)")
            Row(Modifier.fillMaxWidth()) {
                for (o in listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE)) {
                    val entry = results.firstOrNull { it.result.orientation == o }
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        if (entry == null) {
                            Label("${orientationName(o).uppercase()}: não concluído", bold = true)
                        } else {
                            OrientationColumn(entry)
                        }
                    }
                }
            }
            Mono(deviceLine)
            Mono(
                "Acerto = direção calibrada estável 0,3 s igual ao alvo em até 3 s. Erro = direção errada estável antes. " +
                    "Descartado = sem centro estável (nas duas variantes) em 3 tentativas: fora de \"válidos\", conta como " +
                    "não acerto em \"/20\"; 3 descartes seguidos encerram a parte (centro instável). Centro = |h| e |v| " +
                    "calibrados < 0,35 ou a menos de 3 MAD do neutro. Lados além da borda (para fora do celular); centro = ponto " +
                    "no meio da tela. Nada foi gravado.",
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onExit) { Text("Voltar") }
        }
    }
}

private fun endedEarlyLine(reason: GuidedOrientationProtocol.EndReason, waitedFor: TestOrientation): String = when (reason) {
    GuidedOrientationProtocol.EndReason.WAIT_LIMIT ->
        "TERMINOU ANTES: tempo esgotado esperando o celular em ${orientationName(waitedFor)} com o rosto à vista " +
            "(ou a câmera não enviou imagens)"
    GuidedOrientationProtocol.EndReason.LEFT -> "TERMINOU ANTES: saiu na pausa"
}

@Composable
private fun OrientationColumn(entry: GuidedEntry) {
    val r = entry.result
    val perf = entry.perf
    Label("${orientationName(r.orientation).uppercase()} (${r.rotationDegrees}°) · parte ${r.partIndex + 1}", size = 15, bold = true)
    Mono("fps ${fmt(perf.fps, 1)}  p50 ${fmt(perf.p50, 1)}  p95 ${fmt(perf.p95, 1)} ms")
    Mono("modo ${perf.mode}  ${perf.resolution}")
    Mono("alvo: além da borda")
    val h = r.headPose
    Mono("cabeça (medianas): z ${fmt(h.headZMedian, 1)} cm  yaw ${fmt(h.yawMedian, 1)}°  pitch ${fmt(h.pitchMedian, 1)}°")
    if (r.calibrationFailed) {
        Label("CALIBRAÇÃO FALHOU (${r.calibrationRestarts} recomeços): parte sem medida", bold = true, color = Color(0xFFFF8A80))
    }
    if (r.stoppedForUnstableCenter) {
        Label(
            "CENTRO INSTÁVEL: parte encerrada por 3 alvos seguidos descartados (descartes ${r.discarded}, não rodaram ${r.targetsNotRun})",
            bold = true,
            color = Color(0xFFFF8A80),
        )
    }
    for (v in r.results) {
        val name = if (v.variant == SignalVariant.BLENDSHAPES) "BLEND" else "SÓ ÍRIS"
        Label("$name ${v.hits}/${v.planned} = ${pct(v.hitRateOverPlanned)}", bold = true)
        Mono("válidos ${v.hits}/${v.total} = ${pct(v.hitRate)}")
        Mono(DirectionAccuracyTrial.DIRECTIONS.joinToString(" ") { d -> "${short(d)} ${v.hitsByDirection[d] ?: 0}/${v.totalByDirection[d] ?: 0}" })
        Mono("erros ${v.errors}: " + DirectionAccuracyTrial.DIRECTIONS.joinToString(" ") { d -> "${short(d)} ${v.errorsByDirection[d] ?: 0}" })
        if (v.errors > 0) {
            Mono("lido como: " + DirectionAccuracyTrial.DIRECTIONS.filter { (v.errorsTowards[it] ?: 0) > 0 }.joinToString(" ") { d -> "${short(d)} ${v.errorsTowards[d]}" })
        }
        Mono("tempo médio ${if (v.meanTimeToHitMillis.isNaN()) "—" else "${v.meanTimeToHitMillis.toInt()} ms"}")
        r.centerFractionByVariant[v.variant]?.let { Mono("no centro no descanso: ${pct(it.toDouble())}") }
    }
    Mono(
        "descartes ${r.discarded}" + (
            if (r.discarded > 0) " (" + DirectionAccuracyTrial.DIRECTIONS.joinToString(" ") { d -> "${short(d)} ${r.discardedByDirection[d] ?: 0}" } + ")" else ""
            ) + "  avisos de centro ${r.centerPrompts}" + (if (r.skippedCenterPrompts > 0) " (pulados ${r.skippedCenterPrompts})" else "") +
            (if (r.targetsNotRun > 0) "  não rodaram ${r.targetsNotRun}" else ""),
    )
    // Diagnóstico do centro no descanso (por variante e eixo): fração no centro, mediana de |sinal calibrado| x limiar
    // e quadros sem sinal. Com o piso de ruído, um eixo conta como centro também a menos de 3 MAD do neutro.
    for ((variant, a) in r.centerAxes) {
        val name = if (variant == SignalVariant.BLENDSHAPES) "BLEND" else "SÓ ÍRIS"
        Mono(
            "centro $name: h ${pct(a.horizontalFraction.toDouble())} (|h| ${fmt(a.horizontalMedianAbs, 2)}) " +
                "v ${pct(a.verticalFraction.toDouble())} (|v| ${fmt(a.verticalMedianAbs, 2)}) limiar ${fmt(a.threshold, 2)}" +
                if (a.noSignalFraction > 0f) "  sem sinal/olho fechado ${pct(a.noSignalFraction.toDouble())}" else "",
        )
    }
    Mono("interrupções (giro) ${r.interruptions}  pausas ${r.pauses}" + if (r.noVoicePauses > 0) " (sem voz ${r.noVoicePauses})" else "")
    Mono(
        "lados refeitos: " + (if (r.redoneSides.isEmpty()) "nenhum" else r.redoneSides.entries.joinToString(" ") { "${short(it.key)}×${it.value}" }) +
            if (r.calibrationRestarts > 0) "  recomeços ${r.calibrationRestarts}" else "",
    )
    for ((variant, weak) in r.weakSidesByVariant) {
        val name = if (variant == SignalVariant.BLENDSHAPES) "BLEND" else "SÓ ÍRIS"
        Mono("fracos $name: " + if (weak.isEmpty()) "nenhum" else weak.joinToString(" ") { short(it) })
    }
    r.calibration?.let { cal -> calibrationLines(cal).forEach { Mono(it) } }
}

internal fun pct(x: Double): String = if (x.isNaN()) "—" else "${(x * 100).toInt()}%"

private fun orientationName(o: TestOrientation): String = if (o == TestOrientation.PORTRAIT) "retrato" else "paisagem"

internal fun short(d: Direction): String = when (d) {
    Direction.UP -> "CIMA"
    Direction.DOWN -> "BAIXO"
    Direction.LEFT -> "ESQ"
    Direction.RIGHT -> "DIR"
    Direction.CENTER -> "CENTRO"
    Direction.UNKNOWN -> "—"
}

private val DOT: Dp = 56.dp

private val ARROW: Dp = 96.dp
private val ARROW_MARGIN: Dp = 4.dp
private const val TICK_MILLIS = 50L
