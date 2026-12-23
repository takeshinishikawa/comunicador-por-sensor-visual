package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import io.github.takeshinishikawa.comunicador.gaze.OrientationResult
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import io.github.takeshinishikawa.comunicador.gaze.TestOrientation
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.TextBeepEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** fps/latência e modo da câmera no fim de uma orientação (só exibido). */
internal data class PerfSnapshot(val fps: Float, val p50: Float, val p95: Float, val mode: String, val resolution: String)

/** Estado do roteiro para a tela (atualizado a cada quadro e a cada tique). */
internal data class GuidedUi(
    val step: GuidedOrientationProtocol.Step = GuidedOrientationProtocol.Step.NOT_STARTED,
    val target: Direction? = null,
    val collecting: Boolean = false,
    val waitingOrientation: Boolean = false,
    val orientation: TestOrientation = TestOrientation.PORTRAIT,
    val rotation: Int = 0,
    val progress: Float = 0f,
)

/**
 * Teste guiado retrato × paisagem (L04): liga o [GuidedOrientationProtocol] de `:gaze` à voz (cadeia "nunca mudo" de
 * `:voice`: Piper embutido → TTS do sistema → texto + bipe) e aos bipes ([ToneGenerator], sem permissão). Recebe os
 * quadros da tela ao vivo (mesma câmera e mesmo Landmarker). Só agregados ficam em [results], em RAM.
 */
internal class GuidedSession(
    private val context: Context,
    private val scope: CoroutineScope,
    initialRotation: Int,
    private val snapshot: () -> PerfSnapshot,
) : GuidedOutput {
    private val clock = Clock { System.nanoTime() }
    val protocol = GuidedOrientationProtocol(clock, this, seed = System.nanoTime(), initialRotation = initialRotation)

    var ui by mutableStateOf(GuidedUi(rotation = initialRotation))
        private set
    val results = mutableStateListOf<Pair<OrientationResult, PerfSnapshot>>()
    var voiceReady by mutableStateOf(false)
        private set
    var voiceStatus by mutableStateOf("Preparando a voz…")
        private set

    /** Texto do último recurso da cadeia (só aparece se nenhuma voz falou). */
    var fallbackText by mutableStateOf<String?>(null)
        private set

    private val system = SystemTtsEngine(context)
    private val textBeep = TextBeepEngine { fallbackText = it }
    private var embedded: OnnxPiperEngine? = null
    private var chain: SpeechOrchestrator? = null
    private var speechJob: Job? = null
    private val tones = Channel<GuidedBeep>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val toneGenerator: ToneGenerator? = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME) }.getOrNull()
    private var closed = false

    /** Carrega a voz embutida (até 20 s); sem ela, a cadeia segue com a voz do sistema. */
    suspend fun prepare() {
        var loaded: OnnxPiperEngine? = null
        try {
            loaded = withTimeoutOrNull(VOICE_LOAD_TIMEOUT_MILLIS) {
                OnnxPiperEngine.load(context.applicationContext, VOICE_THREADS).also { it.warmUp() }
            }
            voiceStatus = if (loaded != null) "Voz embutida pronta." else "Voz embutida demorou: usando a voz do sistema."
        } catch (e: CancellationException) {
            loaded?.close()
            throw e
        } catch (e: Exception) {
            voiceStatus = "Voz embutida indisponível (${e.javaClass.simpleName}): usando a voz do sistema."
        }
        if (closed) {
            loaded?.close()
            return
        }
        embedded = loaded
        chain = SpeechOrchestrator(listOfNotNull(loaded, system, textBeep), clock)
        voiceReady = true
    }

    /** Toca os bipes em fila, um depois do outro (acerto seguido de fim não se atropelam). */
    suspend fun playTones() {
        for (b in tones) {
            val (tone, millis) = when (b) {
                GuidedBeep.TARGET -> ToneGenerator.TONE_PROP_BEEP to 90L
                GuidedBeep.HIT -> ToneGenerator.TONE_PROP_ACK to 330L
                GuidedBeep.MISS -> ToneGenerator.TONE_PROP_NACK to 450L
                GuidedBeep.END -> ToneGenerator.TONE_PROP_PROMPT to 300L
            }
            runCatching { toneGenerator?.startTone(tone, millis.toInt()) }
            delay(millis + 60L)
        }
    }

    fun start() {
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

    fun pause() {
        protocol.pause()
        refresh()
    }

    fun resume() {
        protocol.resume()
        refresh()
    }

    override fun say(id: Int, prompt: GuidedPrompt) {
        speechJob?.cancel()
        fallbackText = null
        val orchestrator = chain ?: SpeechOrchestrator(listOf(system, textBeep), clock).also { chain = it }
        speechJob = scope.launch {
            orchestrator.speak(promptText(prompt))
            protocol.onSpeechDone(id) // concluída, falhou ou parada: o roteiro decide (falas antigas são ignoradas)
            refresh()
        }
    }

    override fun stopSpeech() {
        chain?.stop()
        speechJob?.cancel()
        speechJob = null
    }

    override fun beep(beep: GuidedBeep) {
        tones.trySend(beep)
    }

    override fun orientationFinished(result: OrientationResult) {
        results += result to snapshot()
    }

    fun close() {
        closed = true
        stopSpeech()
        tones.close()
        embedded?.close()
        embedded = null
        system.close()
        runCatching { toneGenerator?.release() }
    }

    private fun refresh() {
        val p = protocol
        ui = GuidedUi(
            step = p.step,
            target = p.displayTarget,
            collecting = p.collecting,
            waitingOrientation = p.waitingForOrientation,
            orientation = p.orientation,
            rotation = p.rotation,
            progress = p.progress,
        )
    }

    private companion object {
        const val VOICE_LOAD_TIMEOUT_MILLIS = 20_000L
        const val VOICE_THREADS = 2
        const val TONE_VOLUME = 80
    }
}

/** Texto falado de cada passo (PT-BR). Curto e sem nada que precise ser lido na tela. */
internal fun promptText(p: GuidedPrompt): String = when (p) {
    GuidedPrompt.Preparation ->
        "Teste guiado. Apoie o celular num suporte, a uns quarenta ou cinquenta centímetros do rosto, um pouco abaixo " +
            "da altura dos olhos. Durante o teste, deixe a cabeça parada e mexa só os olhos. Eu vou falar cada passo: " +
            "não precisa ler nada na tela."
    is GuidedPrompt.AskOrientation -> when (p.orientation) {
        TestOrientation.PORTRAIT -> "Primeira parte: deixe o celular em pé, na vertical, com a câmera em cima."
        TestOrientation.LANDSCAPE -> "Segunda parte: gire o celular para deitado, na horizontal, e apoie de novo no suporte."
    }
    is GuidedPrompt.WrongOrientation -> when (p.expected) {
        TestOrientation.PORTRAIT -> "O celular está deitado. Deixe em pé, na vertical. Se a tela não girar, ative a rotação automática."
        TestOrientation.LANDSCAPE -> "O celular ainda está em pé. Deite na horizontal. Se a tela não girar, ative a rotação automática."
    }
    GuidedPrompt.NoFace -> "Não estou vendo seu rosto. Ajuste o celular para a câmera pegar o rosto inteiro."
    GuidedPrompt.CalibrationIntro ->
        "Agora a calibração. Vou pedir para você olhar para cinco pontos. Olhe para cada um e continue olhando até eu " +
            "pedir o próximo."
    is GuidedPrompt.LookAt -> (if (p.repeat) "Não consegui ver bem seus olhos. De novo: " else "") +
        "olhe para o ponto ${place(p.target)}."
    is GuidedPrompt.RedoSide -> "Esse lado ficou fraco. Vamos repetir: olhe bem para o ponto ${place(p.target)}, só com os olhos."
    GuidedPrompt.CalibrationRestart -> "A calibração não deu certo. Vamos recomeçar."
    GuidedPrompt.TrialIntro ->
        "Agora o teste, com vinte pontos. Olhe para o ponto do centro. A cada bipe, aparece um ponto na borda: olhe " +
            "para ele. Bipe agudo duplo é acerto, bipe grave é erro. Depois, volte ao centro."
    GuidedPrompt.LookCenter -> "Olhe para o ponto do centro."
    is GuidedPrompt.OrientationDone -> when (p.orientation) {
        TestOrientation.PORTRAIT -> "Fim da parte em pé."
        TestOrientation.LANDSCAPE -> "Fim da parte deitada."
    }
    is GuidedPrompt.Interrupted -> "O celular girou no meio da etapa. Volte para " +
        (if (p.expected == TestOrientation.PORTRAIT) "em pé" else "deitado") + " que eu recomeço esta parte."
    GuidedPrompt.Resumed -> "Vamos continuar."
    GuidedPrompt.Finished -> "Teste concluído. Os resultados estão na tela. Pode tirar uma foto."
}

private fun place(d: Direction): String = when (d) {
    Direction.CENTER -> "do centro"
    Direction.UP -> "de cima"
    Direction.DOWN -> "de baixo"
    Direction.LEFT -> "da esquerda"
    Direction.RIGHT -> "da direita"
    Direction.UNKNOWN -> "do centro"
}

/**
 * Tela do teste guiado. Durante calibração e teste: fundo neutro, centro marcado, ponto grande na borda (apagado
 * enquanto a voz fala, aceso durante a coleta), barra de progresso fina no topo e botão grande de pausar. Nenhum texto a
 * ler. [onExit] volta para a tela ao vivo.
 */
@Composable
internal fun GuidedTestScreen(session: GuidedSession, deviceLine: String, onExit: () -> Unit) {
    LaunchedEffect(session) { session.prepare() }
    LaunchedEffect(session) { session.playTones() }
    LaunchedEffect(session) {
        while (true) {
            session.onTick()
            delay(TICK_MILLIS)
        }
    }
    val ui = session.ui
    val running = ui.step != GuidedOrientationProtocol.Step.NOT_STARTED && ui.step != GuidedOrientationProtocol.Step.FINISHED
    BackHandler {
        if (running && ui.step != GuidedOrientationProtocol.Step.PAUSED) session.pause() else onExit()
    }
    when {
        ui.step == GuidedOrientationProtocol.Step.NOT_STARTED -> StartPanel(session, onExit)
        ui.step == GuidedOrientationProtocol.Step.FINISHED -> GuidedSummary(session.results, deviceLine, onExit)
        ui.step == GuidedOrientationProtocol.Step.PAUSED -> PausePanel(onResume = { session.resume() }, onExit = onExit)
        ui.waitingOrientation -> OrientationPanel(ui, onPause = { session.pause() })
        else -> GuidedStage(ui, session.fallbackText, onPause = { session.pause() })
    }
}

@Composable
private fun StartPanel(session: GuidedSession, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Label("Teste guiado retrato × paisagem", size = 22, bold = true)
            Label(
                "Tudo é falado: depois de tocar em Começar, você não precisa ler nada. Aumente o volume. " +
                    "Tenha um suporte para o celular: o teste pede em pé (retrato) e depois deitado (paisagem). " +
                    "Deixe a rotação automática da tela ligada.",
            )
            Label("Leva uns 6 a 8 minutos. No fim, fotografe a tela de resultados. Nada é gravado.")
            Label(session.voiceStatus, color = Color(0xFF80D8FF))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = session.voiceReady,
                    onClick = { session.start() },
                    modifier = Modifier.height(64.dp).width(200.dp),
                ) { Text(if (session.voiceReady) "Começar" else "Preparando…", fontSize = 20.sp) }
                Spacer(Modifier.width(16.dp))
                OutlinedButton(onClick = onExit, modifier = Modifier.height(64.dp)) { Text("Sair") }
            }
        }
    }
}

@Composable
private fun PausePanel(onResume: () -> Unit, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.align(Alignment.Center).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Label("Pausado", size = 26, bold = true)
            Label("Continuar recomeça o passo atual (alvo ou ponto).")
            Button(onClick = onResume, modifier = Modifier.height(72.dp).width(240.dp)) { Text("Continuar", fontSize = 22.sp) }
            OutlinedButton(onClick = onExit, modifier = Modifier.height(56.dp)) { Text("Sair do teste") }
        }
    }
}

@Composable
private fun OrientationPanel(ui: GuidedUi, onPause: () -> Unit) {
    val wantPortrait = ui.orientation == TestOrientation.PORTRAIT
    val ok = ui.orientation.matches(ui.rotation)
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
        }
        PauseButton(Modifier.align(Alignment.BottomStart), onPause)
    }
}

@Composable
private fun GuidedStage(ui: GuidedUi, fallbackText: String?, onPause: () -> Unit) {
    Box(Modifier.fillMaxSize().background(STAGE)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // Indicador mínimo: barra fina, sem texto.
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth(ui.progress.coerceIn(0f, 1f)).height(3.dp).background(Color(0xFF4A4D52)))
            CenterMark(Modifier.align(Alignment.Center))
            val target = ui.target
            if (target != null && target != Direction.UNKNOWN) {
                val halfW = maxWidth / 2 - EDGE_MARGIN - DOT / 2
                val halfH = maxHeight / 2 - EDGE_MARGIN - DOT / 2
                val (dx, dy) = when (target) {
                    Direction.UP -> 0.dp to -halfH
                    Direction.DOWN -> 0.dp to halfH
                    Direction.LEFT -> -halfW to 0.dp
                    Direction.RIGHT -> halfW to 0.dp
                    else -> 0.dp to 0.dp
                }
                BigDot(Modifier.align(Alignment.Center).offset(dx, dy), lit = ui.collecting)
            }
            fallbackText?.let {
                Text(it, color = Color(0xFFBBBBBB), fontSize = 14.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
            PauseButton(Modifier.align(Alignment.BottomStart), onPause)
        }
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
private fun CenterMark(modifier: Modifier) {
    Box(modifier.size(28.dp)) {
        Box(Modifier.align(Alignment.Center).size(28.dp, 2.dp).background(Color(0xFF8A8D91)))
        Box(Modifier.align(Alignment.Center).size(2.dp, 28.dp).background(Color(0xFF8A8D91)))
    }
}

@Composable
private fun BigDot(modifier: Modifier, lit: Boolean) {
    Box(modifier.size(DOT).background(if (lit) Color.White else Color(0xFF6B6E72), CircleShape)) {
        Box(Modifier.align(Alignment.Center).size(DOT / 3).background(if (lit) Color(0xFFE53935) else Color(0xFF45484C), CircleShape))
    }
}

/** Resultados de retrato e paisagem lado a lado, para fotografar. */
@Composable
private fun GuidedSummary(results: List<Pair<OrientationResult, PerfSnapshot>>, deviceLine: String, onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp).verticalScroll(rememberScrollState())) {
            Label("Teste guiado — resultado (fotografe esta tela)", size = 15, bold = true)
            Row(Modifier.fillMaxWidth()) {
                for (o in listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE)) {
                    val entry = results.firstOrNull { it.first.orientation == o }
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        if (entry == null) {
                            Label(if (o == TestOrientation.PORTRAIT) "RETRATO: não concluído" else "PAISAGEM: não concluído", bold = true)
                        } else {
                            OrientationColumn(entry.first, entry.second)
                        }
                    }
                }
            }
            Mono(deviceLine)
            Mono(
                "Acerto = direção calibrada estável 0,3 s igual ao alvo em até 3 s. Erro = direção errada estável antes. " +
                    "Descartado = sem centro estável em 3 tentativas (fora do total). Nada foi gravado.",
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onExit) { Text("Voltar") }
        }
    }
}

@Composable
private fun OrientationColumn(r: OrientationResult, perf: PerfSnapshot) {
    val title = if (r.orientation == TestOrientation.PORTRAIT) "RETRATO" else "PAISAGEM"
    Label("$title (${r.rotationDegrees}°)", size = 15, bold = true)
    Mono("fps ${fmt(perf.fps, 1)}  p50 ${fmt(perf.p50, 1)}  p95 ${fmt(perf.p95, 1)} ms")
    Mono("modo ${perf.mode}  ${perf.resolution}")
    for (v in r.results) {
        val name = if (v.variant == SignalVariant.BLENDSHAPES) "BLEND" else "SÓ ÍRIS"
        Label("$name ${v.hits}/${v.total} = ${if (v.hitRate.isNaN()) "—" else "${(v.hitRate * 100).toInt()}%"}", bold = true)
        Mono(DirectionAccuracyTrial.DIRECTIONS.joinToString(" ") { d -> "${short(d)} ${v.hitsByDirection[d] ?: 0}/${v.totalByDirection[d] ?: 0}" })
        Mono("erros ${v.errors}: " + DirectionAccuracyTrial.DIRECTIONS.joinToString(" ") { d -> "${short(d)} ${v.errorsByDirection[d] ?: 0}" })
        if (v.errors > 0) {
            Mono("lido como: " + DirectionAccuracyTrial.DIRECTIONS.filter { (v.errorsTowards[it] ?: 0) > 0 }.joinToString(" ") { d -> "${short(d)} ${v.errorsTowards[d]}" })
        }
        Mono("tempo médio ${if (v.meanTimeToHitMillis.isNaN()) "—" else "${v.meanTimeToHitMillis.toInt()} ms"}")
    }
    Mono(
        "descartes ${r.discarded}" + (
            if (r.discarded > 0) " (" + DirectionAccuracyTrial.DIRECTIONS.joinToString(" ") { d -> "${short(d)} ${r.discardedByDirection[d] ?: 0}" } + ")" else ""
            ) + "  avisos de centro ${r.centerPrompts}",
    )
    Mono(
        "lados refeitos: " + (if (r.redoneSides.isEmpty()) "nenhum" else r.redoneSides.entries.joinToString(" ") { "${short(it.key)}×${it.value}" }) +
            "  fracos: " + (if (r.weakSides.isEmpty()) "nenhum" else r.weakSides.joinToString(" ") { short(it) }) +
            if (r.calibrationRestarts > 0) "  recomeços ${r.calibrationRestarts}" else "",
    )
    calibrationLines(r.calibration).forEach { Mono(it) }
}

private fun short(d: Direction): String = when (d) {
    Direction.UP -> "CIMA"
    Direction.DOWN -> "BAIXO"
    Direction.LEFT -> "ESQ"
    Direction.RIGHT -> "DIR"
    Direction.CENTER -> "CENTRO"
    Direction.UNKNOWN -> "—"
}

@Composable
private fun Label(text: String, size: Int = 16, bold: Boolean = false, color: Color = Color.White) {
    Text(text = text, color = color, fontSize = size.sp, fontFamily = FontFamily.SansSerif, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

private val STAGE = Color(0xFF202124)
private val DOT: Dp = 56.dp
private val EDGE_MARGIN: Dp = 16.dp
private const val TICK_MILLIS = 50L
