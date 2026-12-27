package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.gaze.EightWay
import io.github.takeshinishikawa.comunicador.gaze.EightWayRuns
import io.github.takeshinishikawa.comunicador.gaze.EightWayScore
import io.github.takeshinishikawa.comunicador.gaze.FaceOval
import io.github.takeshinishikawa.comunicador.gaze.GridTarget
import io.github.takeshinishikawa.comunicador.gaze.GuidedBeep
import io.github.takeshinishikawa.comunicador.gaze.LookPrompt
import io.github.takeshinishikawa.comunicador.gaze.LookResult
import io.github.takeshinishikawa.comunicador.gaze.LookSummary
import io.github.takeshinishikawa.comunicador.gaze.LookTestOutput
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.LookTestResult
import io.github.takeshinishikawa.comunicador.gaze.PhoneSide
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry
import io.github.takeshinishikawa.comunicador.gaze.Verdict
import io.github.takeshinishikawa.comunicador.gaze.clockwiseDegrees
import io.github.takeshinishikawa.comunicador.lab.recording.LookRecordingInfo
import io.github.takeshinishikawa.comunicador.lab.recording.LookTestRecorder
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource
import io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs
import io.github.takeshinishikawa.comunicador.vision.lab.LabFacePoints
import io.github.takeshinishikawa.comunicador.vision.lab.LabFacePointsApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** O guia do celular na mão; muda a cada quadro, e por isso só o desenho o lê. [arrow] = para onde anda o **celular**. */
internal data class LookGuideUi(val mold: FaceOval, val outline: FaceOval?, val arrow: PhoneSide?, val fits: Boolean)

/** Estado do teste do olhar para a tela; só muda de um alvo ou etapa para o outro, nunca por quadro. */
internal data class LookUi(
    val step: LookTestProtocol.Step = LookTestProtocol.Step.NOT_STARTED,
    val target: GridTarget? = null,
    val arrow: EightWay? = null,
    val lit: Boolean = false,
    val progress: Float = 0f,
    val pauseReason: LookTestProtocol.PauseReason? = null,
    /** O que o Continuar refaz. */
    val restartStage: LookTestProtocol.Stage = LookTestProtocol.Stage.CALIBRATION,
)

/** Resultado do teste do olhar com o que só a tela sabe; [eightWay] já somado com a execução anterior. */
internal data class LookOutcome(val result: LookTestResult, val eightWay: EightWayScore?, val perf: PerfSnapshot)

/**
 * Teste do olhar (TK-228): liga o [LookTestProtocol] de `:gaze` à voz e aos bipes ([GuideVoice]) e à área da tela. Recebe os
 * quadros da tela ao vivo (mesma câmera e mesmo Landmarker). [runs] sobrevive à sessão. Os agregados ficam em RAM; só
 * [startRecording] liga os pontos do rosto da câmera, e só até o fim, a saída ou o fechamento da tela (TK-230, [LookRecordings]).
 */
internal class LookSession(
    private val context: Context,
    scope: CoroutineScope,
    initialRotation: Int,
    private val runs: EightWayRuns,
    private val source: CameraFeatureSource,
    private val specs: DeviceSpecs,
    private val snapshot: () -> PerfSnapshot,
) : LookTestOutput {
    private val clock = Clock { System.nanoTime() }
    val voice = GuideVoice(context, scope, clock)
    private val recorder = LookTestRecorder(clock, this, seed = System.nanoTime(), initialRotation = initialRotation)

    var ui by mutableStateOf(LookUi())
        private set

    /** `null` fora do guia: nenhuma outra etapa redesenha por quadro. */
    var guide by mutableStateOf<LookGuideUi?>(null)
        private set
    var outcome by mutableStateOf<LookOutcome?>(null)
        private set

    /** O arquivo desta execução; `null` = não gravou (ou ainda não acabou). */
    var save by mutableStateOf<LookSave?>(null)
        private set

    /** Há uma execução guardada: as 8 direções desta somam com ela. */
    var hasPrevious by mutableStateOf(runs.hasPrevious)
        private set

    /** Tamanho da área onde os alvos são desenhados. */
    fun onStageSize(widthPx: Int, heightPx: Int) {
        // Densidade lida aqui, não ao criar a sessão: ela pode ter sido aberta com o celular deitado.
        val metrics = context.resources.displayMetrics
        if (widthPx > 0 && heightPx > 0) recorder.setScreen(ScreenGeometry(widthPx, heightPx, metrics.xdpi, metrics.ydpi))
    }

    /** Canto dessa área dentro de [view]: com o tamanho da tela inteira, diz onde fica a câmera. Só vai para a gravação. */
    fun onStagePlace(view: View, offset: Offset) {
        val display = displayMetrics(view) ?: return
        val corner = IntArray(2).also { view.getLocationOnScreen(it) }
        recorder.setPlace(corner[0] + offset.x.roundToInt(), corner[1] + offset.y.roundToInt(), display.widthPixels, display.heightPixels)
    }

    fun start() {
        recorder.start()
        refresh()
    }

    /** O mesmo teste, guardando num arquivo os pontos do rosto e tudo o que entrou no roteiro. */
    @OptIn(LabFacePointsApi::class)
    fun startRecording() {
        recorder.startRecording(LabFacePoints.MESH_INDICES) {
            val perf = snapshot()
            LookRecordingInfo(BuildConfig.VERSION_NAME, "${specs.manufacturer} ${specs.model}", perf.mode, perf.resolution)
        }
        // Toque duplo nos dois botões: se o teste já tinha começado sem gravar, os pontos continuam desligados.
        if (recorder.isRecording) {
            source.facePointsListener = { p ->
                recorder.onPoints(p.tsNanos, p.facePresent, p.imageWidth, p.imageHeight, p.rotationDegrees, p.points, p.matrix)
            }
        }
        refresh()
    }

    @OptIn(LabFacePointsApi::class)
    private fun stopPoints() {
        source.facePointsListener = null
    }

    fun onFrame(f: FaceFeatures) {
        recorder.onFrame(f)
        refresh()
    }

    fun onTick() {
        recorder.onTick()
        refresh()
    }

    fun onRotation(rotation: Int) {
        recorder.onRotation(rotation)
        refresh()
    }

    /** O dedo encostou; o toque só conta quando solta ([onTouch]). */
    fun onTouchDown() = recorder.onTouchDown()

    /** Toque na tela: o roteiro decide se pausa. */
    fun onTouch() {
        recorder.onTouch()
        refresh()
    }

    fun pause(reason: LookTestProtocol.PauseReason = LookTestProtocol.PauseReason.USER) {
        recorder.pause(reason)
        refresh()
    }

    fun resume() {
        if (recorder.pauseReason == LookTestProtocol.PauseReason.NO_VOICE) {
            voice.recreateSystem {
                recorder.resume()
                refresh()
            }
            return
        }
        recorder.resume()
        refresh()
    }

    /** Sair na pausa: com os 24 alvos parados prontos, mostra o resultado; devolve `false` se não há nada a guardar. */
    fun endEarly(): Boolean {
        if (!recorder.hasStill) return false
        recorder.endEarly()
        refresh()
        return true
    }

    fun clearRuns() {
        runs.clear()
        hasPrevious = false
    }

    override fun say(id: Int, prompt: LookPrompt) = voice.say(prompt.text) { audible ->
        recorder.onSpeechDone(id, audible) // falas antigas são ignoradas
        refresh()
    }

    override fun stopSpeech() = voice.stopSpeech()

    override fun beep(beep: GuidedBeep) = voice.beep(beep)

    fun close() {
        stopPoints()
        voice.close()
    }

    private fun refresh() {
        val p = recorder
        if (outcome == null) p.result?.let { r ->
            stopPoints()
            save = p.recording?.let { LookRecordings.save(context, it) }
            val screen = r.screen
            val own = r.eightWay
            outcome = LookOutcome(r, if (screen != null && own != null) runs.add(screen, own) else own, snapshot())
        }
        guide = p.guide?.let { LookGuideUi(FaceOval.mold(it.target), FaceOval.outline(it), p.phoneArrow, it.fits) }
        ui = LookUi(
            step = p.step,
            target = p.displayTarget,
            arrow = p.displayArrow,
            lit = p.collecting,
            progress = p.progress,
            pauseReason = p.pauseReason,
            restartStage = p.restartStage,
        )
    }
}

/**
 * Tela do teste do olhar. Durante o teste: fundo neutro, um alvo por vez (ou o molde, com o celular na mão), barra fina de progresso e
 * nenhum texto a ler; **tocar
 * em qualquer lugar pausa** (um botão cobriria um alvo), menos com a mão no celular. [onExit] volta para a tela ao vivo.
 */
@Composable
internal fun LookTestScreen(session: LookSession, specs: DeviceSpecs, onExit: () -> Unit) {
    val view = LocalView.current
    LaunchedEffect(session) { session.voice.prepare() }
    LaunchedEffect(session) { session.voice.playTones() }
    LaunchedEffect(session) {
        while (true) {
            session.onTick()
            delay(50L)
        }
    }
    val ui = session.ui
    val running = ui.step != LookTestProtocol.Step.NOT_STARTED && ui.step != LookTestProtocol.Step.PAUSED &&
        ui.step != LookTestProtocol.Step.FINISHED
    val leavePause = { if (!session.endEarly()) onExit() }
    BackHandler {
        when {
            running -> session.pause()
            ui.step == LookTestProtocol.Step.PAUSED -> leavePause()
            else -> onExit()
        }
    }
    // O detector de toque também impede que o toque chegue aos botões da tela ao vivo, por baixo.
    Box(
        Modifier.fillMaxSize().background(STAGE)
            .pointerInput(running) {
                // Pausar já ao encostar faria o gesto de Voltar (que começa na borda) pausar e sair de uma vez.
                detectTapGestures(onPress = { if (running) session.onTouchDown() }, onTap = { if (running) session.onTouch() })
            }
            .safeDrawingPadding(),
    ) {
        Box(
            Modifier.fillMaxSize().onSizeChanged { session.onStageSize(it.width, it.height) }
                .onGloballyPositioned { session.onStagePlace(view, it.positionInRoot()) },
        ) {
            when (ui.step) {
                LookTestProtocol.Step.NOT_STARTED -> LookStartPanel(session, onExit)
                LookTestProtocol.Step.PAUSED -> PausePanel(
                    noVoice = ui.pauseReason == LookTestProtocol.PauseReason.NO_VOICE,
                    hint = if (ui.pauseReason == LookTestProtocol.PauseReason.NO_FRAMES) {
                        "A câmera parou de enviar imagens. Continuar tenta de novo; se repetir, feche e abra o app."
                    } else {
                        restartHint(ui.restartStage)
                    },
                    onResume = { session.resume() },
                    onExit = leavePause,
                )
                LookTestProtocol.Step.FINISHED -> session.outcome?.let { LookSummaryPanel(it, session.save, session.voice.rate, specs, onExit) }
                else -> LookStage(ui) { session.guide }
            }
        }
    }
}

private fun restartHint(stage: LookTestProtocol.Stage): String = when (stage) {
    LookTestProtocol.Stage.CALIBRATION -> "Continuar volta aos 9 pontos: a cabeça pode ter saído do lugar."
    LookTestProtocol.Stage.HAND -> "Continuar refaz só a parte com o celular na mão, desde o começo dela."
    LookTestProtocol.Stage.RETURN -> "Continuar pede de novo para devolver o celular ao suporte."
    LookTestProtocol.Stage.MOVED -> "Celular no suporte, meio palmo à direita. Continuar refaz os 12 pontos; fora do lugar, a voz e o bipe guiam antes."
    LookTestProtocol.Stage.ARROWS -> "Continuar refaz só as setas."
}

@Composable
private fun LookStage(ui: LookUi, guide: () -> LookGuideUi?) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.TopStart).fillMaxWidth(ui.progress.coerceIn(0f, 1f)).height(3.dp).background(Color(0xFF4A4D52)))
        if (ui.step == LookTestProtocol.Step.HAND_ASK) Canvas(Modifier.fillMaxSize()) { drawHowToHold() }
        Canvas(Modifier.fillMaxSize()) { guide()?.let { drawGuide(it) } }
        val t = ui.target
        val arrow = ui.arrow
        if (t != null) {
            Canvas(Modifier.fillMaxSize()) {
                val x = t.xFrac * size.width
                val y = t.yFrac * size.height
                if (arrow == null) {
                    // Miolo pequeno: quanto menor o ponto de fixação, menor o erro de para onde a pessoa olhou.
                    drawCircle(if (ui.lit) Color.White else Color(0xFF6B6E72), radius = 18.dp.toPx(), center = Offset(x, y))
                    drawCircle(if (ui.lit) Color(0xFFE53935) else Color(0xFF45484C), radius = 5.dp.toPx(), center = Offset(x, y))
                } else {
                    // Triângulo grande, visto de canto de olho; inteiro na tela, com a ponta para fora.
                    val r = 44.dp.toPx()
                    val center = Offset(x.coerceIn(r, size.width - r), y.coerceIn(r, size.height - r))
                    drawArrow(center, r, arrow.clockwiseDegrees, if (ui.lit) Color(0xFFFFD54F) else Color(0xFF6B6E72))
                }
            }
        }
    }
}

private fun DrawScope.drawArrow(center: Offset, r: Float, clockwiseDegrees: Float, color: Color) {
    val up = Path().apply {
        moveTo(center.x, center.y - r)
        lineTo(center.x + r * 0.87f, center.y + r / 2)
        lineTo(center.x - r * 0.87f, center.y + r / 2)
        close()
    }
    rotate(clockwiseDegrees, pivot = center) { drawPath(up, color) }
}

private val PhoneSide.clockwiseDegrees: Float get() = when (this) {
    PhoneSide.UP -> 0f
    PhoneSide.RIGHT -> 90f
    PhoneSide.DOWN -> 180f
    PhoneSide.LEFT -> 270f
}

/** A direção de [side] na tela. */
private fun PhoneSide.toOffset(distance: Float): Offset = when (this) {
    PhoneSide.UP -> Offset(0f, -distance)
    PhoneSide.RIGHT -> Offset(distance, 0f)
    PhoneSide.DOWN -> Offset(0f, distance)
    PhoneSide.LEFT -> Offset(-distance, 0f)
}

/** Enquanto a voz explica: o celular, uma mão em cada lateral e as 4 direções. */
private fun DrawScope.drawHowToHold() {
    val unit = size.minDimension
    val phone = Size(unit * 0.26f, unit * 0.52f)
    val corner = Offset(center.x - phone.width / 2, center.y - phone.height / 2)
    drawRoundRect(Color.White, corner, phone, CornerRadius(unit * 0.03f), style = Stroke(4.dp.toPx()))
    val hand = Size(unit * 0.09f, unit * 0.24f)
    for (x in listOf(corner.x - hand.width * 0.7f, corner.x + phone.width - hand.width * 0.3f)) {
        drawRoundRect(Color(0xFFFFCC80), Offset(x, center.y - hand.height / 2), hand, CornerRadius(hand.width / 2))
    }
    for (side in PhoneSide.entries) {
        val away = if (side == PhoneSide.UP || side == PhoneSide.DOWN) phone.height / 2 + unit * 0.09f else phone.width / 2 + unit * 0.16f
        drawArrow(center + side.toOffset(away), unit * 0.04f, side.clockwiseDegrees, Color(0xFFFFD54F))
    }
}

/** Molde tracejado, contorno do rosto e seta do celular; tudo verde ao encaixar. Os lugares saem de [FaceOval]. */
private fun DrawScope.drawGuide(g: LookGuideUi) {
    val unit = size.minDimension
    fun oval(o: FaceOval, color: Color, style: Stroke) = Size(o.width * unit, o.height * unit).let {
        drawOval(color, Offset(center.x + o.right * unit - it.width / 2, center.y + o.down * unit - it.height / 2), it, style = style)
    }
    val color = if (g.fits) Color(0xFF66BB6A) else Color.White
    val dash = 14.dp.toPx()
    oval(g.mold, color, Stroke(5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
    g.outline?.let { oval(it, if (g.fits) color else Color(0xFF80D8FF), Stroke(6.dp.toPx())) }
    g.arrow?.let { side ->
        val r = 32.dp.toPx()
        val half = if (side == PhoneSide.UP || side == PhoneSide.DOWN) size.height / 2 else size.width / 2
        drawArrow(center + side.toOffset(half - r * 1.5f), r, side.clockwiseDegrees, Color(0xFFFFD54F))
    }
}

@Composable
private fun LookStartPanel(session: LookSession, onExit: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color.Black).padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label("Teste do olhar", size = 22, bold = true)
        Label("Tudo é por voz, uns 3 minutos e meio. Aumente o volume e ponha o celular em pé num suporte, com um palmo livre à direita dele.")
        Label(
            "No meio, você tira o celular do suporte e o desliza com a mão até onde a voz pedir: quanto mais rápido o bipe, mais perto. " +
                "Sem pressa: ele espera. Nessa parte tocar na tela não pausa; nas outras, pausa. Voltar pausa sempre.",
        )
        Label("No fim, fotografe a tela de resultados.")
        if (session.hasPrevious) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Label("As 8 direções vão somar com a execução anterior.") }
                OutlinedButton(onClick = { session.clearRuns() }) { Text("Zerar soma") }
            }
        }
        Label(session.voice.status, color = Color(0xFF80D8FF))
        GuideRatePicker(session.voice)
        LookRecordingNotice()
        // Dois botões iguais: nenhum é o padrão.
        for ((text, start) in listOf("Começar gravando" to session::startRecording, "Começar sem gravar" to session::start)) {
            Button(enabled = session.voice.ready, onClick = { start() }, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                Text(if (session.voice.ready) text else "Preparando…", fontSize = 20.sp)
            }
        }
        OutlinedButton(onClick = onExit, modifier = Modifier.height(64.dp)) { Text("Sair") }
        LookRecordingList()
    }
}

private val GOOD = Color(0xFF7CFC00)
private val BAD = Color(0xFFFF8A80)
private val UNKNOWN = Color(0xFFFFD54F)

private fun verdictColor(v: Verdict): Color = when (v) {
    Verdict.PASSED -> GOOD
    Verdict.FAILED -> BAD
    Verdict.NOT_MEASURED, Verdict.SMALL_MOVEMENT -> UNKNOWN
}

/** Resumo para 1 ou 2 fotos. Os textos vêm de [LookSummary] (testado em `:gaze`). */
@Composable
private fun LookSummaryPanel(o: LookOutcome, save: LookSave?, rate: GuideRate, specs: DeviceSpecs, onExit: () -> Unit) {
    val r = o.result
    Column(Modifier.fillMaxSize().background(Color.Black).padding(8.dp).verticalScroll(rememberScrollState())) {
        Label("Teste do olhar — resultado (fotografe)", size = 15, bold = true)
        Mono("versão ${BuildConfig.VERSION_NAME}  durou ${r.durationMillis / 1000} s  fps ${fmt(o.perf.fps, 1)}  voz ${rate.label}")
        Mono("${specs.manufacturer} ${specs.model}  modo ${o.perf.mode}")
        Mono(o.perf.resolution)
        val look = r.look
        if (look == null) {
            Label("SEM MEDIDA: a calibração falhou ou o teste acabou antes", bold = true, color = BAD)
        } else {
            LookNumbers(look, o.eightWay)
        }
        val incidents = LookSummary.incidents(r)
        if (incidents.isNotEmpty()) {
            Section("Incidentes")
            incidents.forEach { Mono(it, color = BAD) }
        }
        r.screen?.let { Ruler(it) }
        Spacer(Modifier.height(6.dp))
        Mono("Uma execução não decide: faça duas.")
        LookSaveStatus(save)
        Spacer(Modifier.height(8.dp))
        Button(onClick = onExit) { Text("Voltar") }
    }
}

@Composable
private fun LookNumbers(look: LookResult, eightWay: EightWayScore?) {
    for (v in LookSummary.verdicts(look, eightWay)) {
        Label(v.title, size = 14, bold = true, color = verdictColor(v.verdict))
        Mono(v.detail)
    }
    Section("Erro por modelo")
    LookSummary.modelTable(look).forEach { Mono(it) }
    Section("Por eixo")
    LookSummary.axisLines(look).forEach { Mono(it) }
    Section("Cabeça")
    LookSummary.headLines(look).forEach { Mono(it) }
    if (eightWay != null) {
        Section(if (eightWay.runs == 1) "8 direções, 1 execução" else "8 direções, soma de ${eightWay.runs}")
        for (row in LookSummary.compass(eightWay)) {
            Row(Modifier.width(240.dp)) { for (cell in row) Mono(cell, Modifier.weight(1f)) }
        }
        Mono(LookSummary.eightWayNote(eightWay))
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(4.dp))
    Label(title, size = 13, bold = true)
}

/** Quadrado de 4 cm segundo `xdpi`/`ydpi`: se a régua discordar, todos os cm do resumo estão errados na mesma proporção. */
@Composable
private fun Ruler(s: ScreenGeometry) {
    Section("Régua")
    Mono(
        "Este quadrado deve ter 4,0 cm de lado na régua, por fora; se não tiver, anote a medida. Área dos alvos: " +
            "${LookSummary.number(s.widthCm)} × ${LookSummary.number(s.heightCm)} cm",
    )
    val density = LocalDensity.current
    val width = with(density) { (RULER_CM / ScreenGeometry.CM_PER_INCH * s.xdpi).toDp() }
    val height = with(density) { (RULER_CM / ScreenGeometry.CM_PER_INCH * s.ydpi).toDp() }
    Box(Modifier.padding(top = 4.dp).size(width, height).border(2.dp, Color.White))
}

private const val RULER_CM = 4f
