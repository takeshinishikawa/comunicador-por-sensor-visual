package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.gaze.GridCriteria
import io.github.takeshinishikawa.comunicador.gaze.GridModelResult
import io.github.takeshinishikawa.comunicador.gaze.GridPrompt
import io.github.takeshinishikawa.comunicador.gaze.GridScore
import io.github.takeshinishikawa.comunicador.gaze.GridTarget
import io.github.takeshinishikawa.comunicador.gaze.GridTestOutput
import io.github.takeshinishikawa.comunicador.gaze.GridTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.GridTestResult
import io.github.takeshinishikawa.comunicador.gaze.GuidedBeep
import io.github.takeshinishikawa.comunicador.gaze.ScreenGeometry
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import java.util.Date

/** Estado do teste da grade para a tela. */
internal data class GridUi(
    val step: GridTestProtocol.Step = GridTestProtocol.Step.NOT_STARTED,
    val target: GridTarget? = null,
    val lit: Boolean = false,
    val progress: Float = 0f,
    val pauseReason: GridTestProtocol.PauseReason? = null,
)

/** Resultado do teste da grade com o que só a tela sabe. */
internal data class GridOutcome(val result: GridTestResult, val perf: PerfSnapshot, val date: Date)

/**
 * Teste da grade 3×4 (TK-064): liga o [GridTestProtocol] de `:gaze` à voz e aos bipes ([GuideVoice]) e à área da tela.
 * Recebe os quadros da tela ao vivo (mesma câmera e mesmo Landmarker). Só agregados, em RAM; nada é gravado.
 */
internal class GridSession(
    private val context: Context,
    scope: CoroutineScope,
    initialRotation: Int,
    private val snapshot: () -> PerfSnapshot,
) : GridTestOutput {
    private val clock = Clock { System.nanoTime() }
    val voice = GuideVoice(context, scope, clock)
    private val protocol = GridTestProtocol(clock, this, seed = System.nanoTime(), initialRotation = initialRotation)

    var ui by mutableStateOf(GridUi())
        private set
    var outcome by mutableStateOf<GridOutcome?>(null)
        private set

    /** Tamanho da área onde os pontos são desenhados (a grade cobre exatamente essa área). */
    fun onStageSize(widthPx: Int, heightPx: Int) {
        // Densidade lida aqui, não ao criar a sessão: ela pode ter sido aberta com o celular deitado.
        val metrics = context.resources.displayMetrics
        if (widthPx > 0 && heightPx > 0) protocol.screen = ScreenGeometry(widthPx, heightPx, metrics.xdpi, metrics.ydpi)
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

    fun pause(reason: GridTestProtocol.PauseReason = GridTestProtocol.PauseReason.USER) {
        protocol.pause(reason)
        refresh()
    }

    fun resume() {
        if (protocol.pauseReason == GridTestProtocol.PauseReason.NO_VOICE) {
            voice.recreateSystem {
                protocol.resume()
                refresh()
            }
            return
        }
        protocol.resume()
        refresh()
    }

    /** Sair na pausa: com os 24 alvos prontos, mostra o resultado; devolve `false` se não há nada a guardar. */
    fun endEarly(): Boolean {
        if (!protocol.hasTrial) return false
        protocol.endEarly()
        refresh()
        return true
    }

    override fun say(id: Int, prompt: GridPrompt) = voice.say(gridPromptText(prompt)) { audible ->
        protocol.onSpeechDone(id, audible) // falas antigas são ignoradas
        refresh()
    }

    override fun stopSpeech() = voice.stopSpeech()

    override fun beep(beep: GuidedBeep) = voice.beep(beep)

    fun close() = voice.close()

    private fun refresh() {
        val p = protocol
        if (outcome == null) p.result?.let { outcome = GridOutcome(it, snapshot(), Date()) }
        ui = GridUi(
            step = p.step,
            target = p.displayTarget,
            lit = p.collecting,
            progress = p.progress,
            pauseReason = p.pauseReason,
        )
    }
}

/** Texto falado (PT-BR). Curto: uma regra só, dita uma vez; de um ponto para o outro só há bipe. */
internal fun gridPromptText(p: GridPrompt): String = when (p) {
    GridPrompt.PREPARATION ->
        "Teste da grade. Celular em pé, no suporte, a uns quarenta centímetros. Cabeça parada. " +
            "A cada bipe acende um ponto: olhe para ele até o próximo."
    GridPrompt.WRONG_ORIENTATION -> "Deixe o celular em pé."
    GridPrompt.NO_FACE -> "Não vejo seu rosto. Ajuste o celular."
    GridPrompt.RETRY_POINT -> "Não vi seus olhos. De novo."
    GridPrompt.CALIBRATION_RESTART -> "Não deu certo. Vamos recomeçar."
    GridPrompt.CALIBRATION_GAVE_UP -> "Não consegui calibrar. Confira a luz e se o rosto aparece inteiro."
    GridPrompt.TRIAL_INTRO -> "Pisque à vontade. Agora o teste: siga os pontos."
    GridPrompt.SIGNAL_LOST -> "Perdi seus olhos várias vezes. Encerrei o teste."
    GridPrompt.DRIFT_MOVE -> "Agora mexa a cabeça, olhe em volta e volte a ficar confortável."
    GridPrompt.DRIFT_LOOK -> "Siga os pontos de novo."
    GridPrompt.INTERRUPTED -> "O celular girou. Volte para em pé."
    GridPrompt.FINISHED -> "Pronto. Pode fotografar os resultados."
}

/**
 * Tela do teste da grade. Durante o teste: fundo neutro, um ponto por vez, barra fina de progresso; **tocar em qualquer
 * lugar pausa** (um botão cobriria uma célula). Nenhum texto a ler. [onExit] volta para a tela ao vivo.
 */
@Composable
internal fun GridTestScreen(session: GridSession, specs: DeviceSpecs, onExit: () -> Unit) {
    LaunchedEffect(session) { session.voice.prepare() }
    LaunchedEffect(session) { session.voice.playTones() }
    LaunchedEffect(session) {
        while (true) {
            session.onTick()
            delay(50L)
        }
    }
    val ui = session.ui
    val running = ui.step != GridTestProtocol.Step.NOT_STARTED && ui.step != GridTestProtocol.Step.PAUSED &&
        ui.step != GridTestProtocol.Step.FINISHED
    val leavePause = { if (!session.endEarly()) onExit() }
    BackHandler {
        when {
            running -> session.pause()
            ui.step == GridTestProtocol.Step.PAUSED -> leavePause()
            else -> onExit()
        }
    }
    // O detector de toque também impede que o toque chegue aos botões da tela ao vivo, por baixo.
    Box(
        Modifier.fillMaxSize().background(STAGE)
            .pointerInput(running) { detectTapGestures { if (running) session.pause() } }
            .safeDrawingPadding(),
    ) {
        Box(Modifier.fillMaxSize().onSizeChanged { session.onStageSize(it.width, it.height) }) {
            when (ui.step) {
                GridTestProtocol.Step.NOT_STARTED -> GridStartPanel(session, onExit)
                GridTestProtocol.Step.PAUSED -> PausePanel(
                    noVoice = ui.pauseReason == GridTestProtocol.PauseReason.NO_VOICE,
                    hint = if (ui.pauseReason == GridTestProtocol.PauseReason.NO_FRAMES) {
                        "A câmera parou de enviar imagens. Continuar tenta de novo; se repetir, feche e abra o app."
                    } else {
                        "Continuar recomeça a fase: a cabeça pode ter saído do lugar."
                    },
                    onResume = { session.resume() },
                    onExit = leavePause,
                )
                GridTestProtocol.Step.FINISHED -> session.outcome?.let { GridSummary(it, session.voice.rate, specs, onExit) }
                else -> GridStage(ui)
            }
        }
    }
}

@Composable
private fun GridStage(ui: GridUi) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.TopStart).fillMaxWidth(ui.progress.coerceIn(0f, 1f)).height(3.dp).background(Color(0xFF4A4D52)))
        val t = ui.target
        if (t != null) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(t.xFrac * size.width, t.yFrac * size.height)
                // Miolo pequeno: quanto menor o ponto de fixação, menor o erro de para onde a pessoa olhou.
                drawCircle(if (ui.lit) Color.White else Color(0xFF6B6E72), radius = 18.dp.toPx(), center = center)
                drawCircle(if (ui.lit) Color(0xFFE53935) else Color(0xFF45484C), radius = 5.dp.toPx(), center = center)
            }
        }
    }
}

@Composable
private fun GridStartPanel(session: GridSession, onExit: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color.Black).padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label("Teste da grade 3×4", size = 22, bold = true)
        Label(
            "Tudo é falado: depois de Começar, só olhe o ponto que acender. Aumente o volume e ponha o celular em pé num " +
                "suporte. Leva cerca de 1 minuto e meio. Tocar na tela pausa.",
        )
        Label("No fim, fotografe a tela de resultados. Nada é gravado.")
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

private val CRITERIA = GridCriteria()
private val OK = Color(0xFF7CFC00)
private val BAD = Color(0xFFFF8A80)

@Composable
private fun GridSummary(o: GridOutcome, rate: GuideRate, specs: DeviceSpecs, onExit: () -> Unit) {
    val context = LocalContext.current
    val r = o.result
    Column(Modifier.fillMaxSize().background(Color.Black).padding(8.dp).verticalScroll(rememberScrollState())) {
        Label("Teste da grade 3×4 — resultado (fotografe esta tela)", size = 15, bold = true)
        Mono("versão ${BuildConfig.VERSION_NAME}  durou ${r.durationMillis / 1000} s  voz ${rate.label}")
        Mono("fps ${fmt(o.perf.fps, 1)}  p50 ${fmt(o.perf.p50, 1)}  p95 ${fmt(o.perf.p95, 1)} ms  modo ${o.perf.mode}")
        Mono(o.perf.resolution)
        r.screen?.let { s ->
            Mono(
                "área da grade ${fmt(s.widthCm, 1)} × ${fmt(s.heightCm, 1)} cm (confira com régua: se não bater, os cm " +
                    "abaixo estão errados); célula ${fmt(s.widthCm / r.cells.columns, 1)} × ${fmt(s.heightCm / r.cells.rows, 1)} cm",
            )
        }
        if (r.models.isEmpty()) Label("SEM MEDIDA: a calibração falhou ou o teste foi interrompido antes", bold = true, color = BAD)
        r.failedPoint?.let { Mono("calibração falhou no ponto x ${pct(it.xFrac.toDouble())} y ${pct(it.yFrac.toDouble())} da tela (y 0% = em cima)") }
        if (r.signalLost) {
            val missed = r.models.any { m -> m.trial.measured < m.trial.planned || (m.driftUncorrected?.let { it.measured < it.planned } ?: false) }
            Label(
                "SINAL PERDIDO: encerrado antes" + if (missed) "; alvo não medido conta como não acerto" else "",
                bold = true, color = BAD,
            )
        }
        for (m in r.models) ModelLines(m, r)
        Spacer(Modifier.height(6.dp))
        Mono(
            "cabeça no teste: z ${fmt(r.headTrial.headZMedian, 1)} cm yaw ${fmt(r.headTrial.yawMedian, 1)}° pitch " +
                "${fmt(r.headTrial.pitchMedian, 1)}°; depois de mexer: z ${fmt(r.headDrift.headZMedian, 1)} cm yaw " +
                "${fmt(r.headDrift.yawMedian, 1)}° pitch ${fmt(r.headDrift.pitchMedian, 1)}°",
        )
        Mono(
            "alvos sem amostra ${r.trialSkipped}+${r.driftSkipped}  recomeços ${r.calibrationRestarts}  giros ${r.interruptions}  " +
                "pausas ${r.pauses}  quadros rejeitados: sem rosto ${r.rejectedNoFace}, olho fechado ${r.rejectedEyesClosed}, " +
                "baixa confiança ${r.rejectedLowConfidence}",
        )
        Mono("${specs.manufacturer} ${specs.model}  API ${specs.sdkInt}  SoC ${specs.socModel ?: "?"}")
        Mono(
            "Acerto = mediana de 0,8 s dentro da célula certa (com borda = aceitando até meia célula fora da área). Quadros = fração dos quadros na célula, sem filtro (o tremor que a " +
                "seleção por permanência enfrenta). Erro contra o centro do alvo. Critérios da F0: acerto ≥ 90%; 2 linhas de " +
                "cima ≤ 1,5 cm; deriva corrigida ≤ meia célula. Uma sessão não decide. Nada foi gravado.",
        )
        Spacer(Modifier.height(8.dp))
        Row {
            Button(onClick = onExit) { Text("Voltar") }
            Spacer(Modifier.width(8.dp))
            if (r.models.isNotEmpty()) {
                OutlinedButton(onClick = {
                    val name = "grade_${safeName("${specs.manufacturer}_${specs.model}")}_${fileStamp(o.date)}.csv"
                    shareCsvText(context, name, gridCsv(o, rate, specs))
                }) { Text("Exportar CSV") }
            }
        }
    }
}

private fun variantName(v: SignalVariant): String = if (v == SignalVariant.BLENDSHAPES) "BLEND" else "SÓ ÍRIS"

private fun score(s: GridScore): String = "${s.hits}/${s.planned} ${fmt(s.meanErrorCm, 1)} cm"

@Composable
private fun ModelLines(m: GridModelResult, r: GridTestResult) {
    val t = m.trial
    Spacer(Modifier.height(6.dp))
    Label(
        "${m.id.points} pontos ${variantName(m.id.variant)}: ${t.hits}/${t.planned} = ${pct(t.hitRate.toDouble())}",
        size = 15, bold = true, color = if (CRITERIA.hitRateOk(t)) OK else BAD,
    )
    Mono(
        t.rows.joinToString("  ") { "L${it.row + 1} ${it.hits}/${it.planned} ${fmt(it.meanErrorCm, 1)}" } +
            "  cm (L1 = em cima)  quadros ${pct(t.framesInCell.toDouble())}  com borda ${t.hitsWithEdge}/${t.planned}",
    )
    Mono(
        "linhas de cima ${fmt(t.topRowsErrorCm(CRITERIA.topRows), 2)} cm" + (if (CRITERIA.topRowsOk(t)) " ok" else " ACIMA") +
            "  pior ${fmt(t.maxErrorCm, 1)}  viés x ${fmt(t.biasXCm, 1)} y ${fmt(t.biasYCm, 1)}  grau ${m.degree}  LOO ${fmt(m.looErrorCm, 1)}",
    )
    val screen = r.screen
    val none = m.driftUncorrected
    if (screen == null || none == null) {
        Mono("deriva: não rodou")
        return
    }
    fun ok(s: GridScore): Boolean = CRITERIA.driftOk(s, screen, r.cells)
    val one = m.driftOneFixation
    val three = m.driftThreeFixations
    Mono(
        "deriva: sem corrigir ${score(none)} | 1 fixação (as 3, uma a uma) " +
            one.joinToString(" / ") { fmt(it.meanErrorCm, 1) } + " cm, ${one.count(::ok)}/${one.size} ok | média das 3 " +
            (if (three == null) "—" else score(three) + if (ok(three)) " ok" else " ACIMA") + " (limite ${fmt(CRITERIA.maxDriftErrorCm(screen, r.cells), 2)} cm)",
    )
}

/** Uma linha por modelo × fase, com as condições e a ficha do aparelho repetidas (juntar CSVs de sessões). Só agregados. */
private fun gridCsv(o: GridOutcome, rate: GuideRate, specs: DeviceSpecs): String = buildString {
    val r = o.result
    val rows = 0 until r.cells.rows
    append(
        csvLine(
            listOf(
                "data", "pontos", "variante", "grau", "loo_cm", "fase", "previstos", "medidos", "acertos", "acerto_pct",
                "acertos_com_borda", "erro_medio_cm", "erro_max_cm", "vies_x_cm", "vies_y_cm", "quadros_na_celula_pct",
            ) + rows.flatMap { listOf("l${it + 1}_previstos", "l${it + 1}_medidos", "l${it + 1}_acertos", "l${it + 1}_erro_cm") } +
                listOf(
                    "erro_linhas_cima_cm", "limite_deriva_cm", "largura_cm", "altura_cm", "cabeca_z_teste_cm", "cabeca_z_deriva_cm",
                    "modo", "resolucao", "fps", "p50_ms", "p95_ms", "duracao_s", "voz_guia", "sinal_perdido", "giros", "pausas",
                ) + deviceCsvHeader(),
        ),
    ).append('\n')
    val screen = r.screen
    for (m in r.models) {
        val phases = listOf("teste" to m.trial, "deriva_sem_correcao" to m.driftUncorrected) +
            m.driftOneFixation.mapIndexed { i, s -> "deriva_1_fixacao_${i + 1}" to s } +
            listOf("deriva_media_3_fixacoes" to m.driftThreeFixations)
        for ((phase, s) in phases) {
            if (s == null) continue
            append(
                csvLine(
                    listOf(
                        fileStamp(o.date), m.id.points, m.id.variant.name, m.degree, m.looErrorCm, phase, s.planned, s.measured,
                        s.hits, s.hitRate * 100f, s.hitsWithEdge, s.meanErrorCm, s.maxErrorCm, s.biasXCm, s.biasYCm, s.framesInCell * 100f,
                    ) + s.rows.flatMap { listOf(it.planned, it.measured, it.hits, it.meanErrorCm) } +
                        listOf(
                            s.topRowsErrorCm(CRITERIA.topRows), screen?.let { CRITERIA.maxDriftErrorCm(it, r.cells) },
                            screen?.widthCm, screen?.heightCm, r.headTrial.headZMedian, r.headDrift.headZMedian,
                            o.perf.mode, o.perf.resolution, o.perf.fps, o.perf.p50, o.perf.p95, r.durationMillis / 1000,
                            rate.label, if (r.signalLost) 1 else 0, r.interruptions, r.pauses,
                        ) + deviceCsvValues(specs),
                ),
            ).append('\n')
        }
    }
}
