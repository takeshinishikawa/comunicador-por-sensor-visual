package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource
import io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs
import io.github.takeshinishikawa.comunicador.vision.perf.PipelineWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date
import kotlin.random.Random

/**
 * Configuração do benchmark (TK-039). O MediaPipe Tasks (Android) **não expõe o número de threads**: "CPU 2 threads" e
 * "CPU 4 threads" da tarefa não são aplicáveis; no lugar, as 5 cobrem delegado (GPU × CPU), blendshapes (com × sem) e
 * resolução (640×480 × 480×360), todas a 30 fps alvo.
 */
internal data class BenchStep(val id: String, val label: String, val config: PipelineConfig)

internal val BENCH_STEPS: List<BenchStep> = CameraFeatureSource.DEFAULT_CONFIG.let { base ->
    listOf(
        BenchStep("cpu-640-blend", "CPU 640×480 com blendshapes (padrão)", base),
        BenchStep("gpu-640-blend", "GPU 640×480 com blendshapes", base.copy(delegate = InferenceDelegate.GPU)),
        BenchStep("cpu-640-sem", "CPU 640×480 sem blendshapes", base.copy(blendshapesEnabled = false)),
        BenchStep("cpu-480-blend", "CPU 480×360 com blendshapes", base.copy(width = 480, height = 360)),
        BenchStep(
            "cpu-480-sem", "CPU 480×360 sem blendshapes (mais barata)",
            base.copy(width = 480, height = 360, blendshapesEnabled = false),
        ),
    )
}

private const val WARMUP_MILLIS = 5_000L
private const val PAUSE_MILLIS = 10_000L
private const val FIRST_RESULT_TIMEOUT_MILLIS = 15_000L
private const val PSS_SAMPLE_MILLIS = 5_000L
private val MEASURE_OPTIONS = listOf(10_000L, 20_000L, 30_000L)

/** Resultado de uma configuração (só agregados). */
internal data class BenchResult(
    val order: Int,
    val step: BenchStep,
    val firstResultMillis: Long,
    val window: PipelineWindow,
    val droppedBusy: Long,
    val droppedRate: Long,
    val errors: Long,
    val receivedWidth: Int,
    val receivedHeight: Int,
    val effectiveDelegate: InferenceDelegate,
    val pssMaxMb: Float,
    val batteryStartC: Float,
    val batteryEndC: Float,
    val thermalEnd: Int,
    val headroomEnd: Float,
    /** Vazio = medição válida; senão o motivo (sem resultados, interrompido...). */
    val note: String,
)

private sealed interface BenchState {
    data object Setup : BenchState
    data class Running(val index: Int, val total: Int, val step: BenchStep, val phase: String, val endsAtMillis: Long) : BenchState
    data class Done(val results: List<BenchResult>, val seed: Long, val measureMillis: Long, val date: Date, val aborted: String?) : BenchState
}

/**
 * Benchmark de configurações (TK-039): ordem aleatória (semente na tela e no CSV), para cada uma liga a câmera,
 * espera o 1º resultado, aquece [WARMUP_MILLIS], mede N s (fps, p50/p95 por etapa, PSS máximo, descartes) e desliga a
 * câmera por [PAUSE_MILLIS] antes da próxima (esfria e separa as medidas). Usa a câmera e o Landmarker da tela ao vivo.
 * Resultado em tela (fotografe) e CSV pela folha de compartilhamento. Nada da câmera é gravado.
 */
@Composable
internal fun BenchmarkScreen(control: BenchCameraControl, specs: DeviceSpecs, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<BenchState>(BenchState.Setup) }
    var measureMillis by remember { mutableStateOf(20_000L) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Relógio da contagem regressiva (só tela).
    var nowMillis by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state is BenchState.Running) {
        while (state is BenchState.Running) {
            nowMillis = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    val thermal = remember { ThermalWatcher(context) }
    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            thermal.close()
        }
    }

    fun start() {
        val seed = System.currentTimeMillis()
        val measure = measureMillis
        job = scope.launch {
            val results = mutableListOf<BenchResult>()
            var aborted: String? = null
            val order = BENCH_STEPS.shuffled(Random(seed))
            try {
                for ((i, step) in order.withIndex()) {
                    val r = runStep(context, control, thermal, i + 1, step, measure) { phase, endsAt ->
                        state = BenchState.Running(i + 1, order.size, step, phase, endsAt)
                    }
                    results += r
                    if (r.note.startsWith(INTERRUPTED)) {
                        aborted = "Interrompido na configuração ${i + 1} (giro, troca de app ou tela apagada): refaça."
                        break
                    }
                    if (i < order.size - 1) {
                        state = BenchState.Running(i + 1, order.size, step, "pausa (câmera desligada)", SystemClock.elapsedRealtime() + PAUSE_MILLIS)
                        delay(PAUSE_MILLIS)
                    }
                }
            } finally {
                control.use(null)
            }
            state = BenchState.Done(results, seed, measure, Date(), aborted)
        }
    }

    // Voltar (gesto) cancela e sai, sem fechar o app.
    BackHandler {
        job?.cancel()
        onExit()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xF0000000))) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (val s = state) {
                BenchState.Setup -> {
                    BenchText("Benchmark de configurações (TK-039)", bold = true)
                    BenchText(
                        "Celular no suporte, rosto na frente da câmera a 40–50 cm, mesma luz do uso. Anote se está no " +
                            "carregador. Não mexa no celular até o fim: girar ou sair do app invalida a medição.",
                    )
                    BenchText(
                        "Ordem aleatória das ${BENCH_STEPS.size} configurações; cada uma: abre a câmera, aquece " +
                            "${WARMUP_MILLIS / 1000} s, mede N s e desliga a câmera por ${PAUSE_MILLIS / 1000} s.",
                    )
                    BENCH_STEPS.forEach { Mono("• ${it.label}", color = Color(0xFFBBBBBB)) }
                    Mono(
                        "CPU 2 × 4 threads: não aplicável (o MediaPipe Tasks não expõe o nº de threads).",
                        color = Color(0xFFFFD54F),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BenchText("Medir")
                        MEASURE_OPTIONS.forEach { m ->
                            Spacer(Modifier.width(8.dp))
                            if (m == measureMillis) {
                                Button(onClick = {}) { Text("${m / 1000} s") }
                            } else {
                                OutlinedButton(onClick = { measureMillis = m }) { Text("${m / 1000} s") }
                            }
                        }
                    }
                    val totalS = BENCH_STEPS.size * (WARMUP_MILLIS + measureMillis + 3_000L) / 1000 +
                        (BENCH_STEPS.size - 1) * PAUSE_MILLIS / 1000
                    BenchText("Duração estimada: ~${totalS / 60} min ${totalS % 60} s")
                    Row {
                        Button(onClick = { start() }) { Text("Começar") }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = onExit) { Text("Voltar") }
                    }
                }
                is BenchState.Running -> {
                    val left = (s.endsAtMillis - nowMillis).coerceAtLeast(0) / 1000
                    BenchText("Benchmark — configuração ${s.index}/${s.total}", bold = true)
                    BenchText(s.step.label)
                    BenchText("${s.phase}${if (s.endsAtMillis > 0) " (~$left s)" else ""}")
                    BenchText("Não mexa no celular.")
                    OutlinedButton(onClick = { job?.cancel(); state = BenchState.Setup }) { Text("Cancelar") }
                }
                is BenchState.Done -> BenchResults(s, specs, context, onAgain = { state = BenchState.Setup }, onExit = onExit)
            }
        }
    }
}

private const val INTERRUPTED = "interrompido"

/** Mede uma configuração. [onPhase] recebe a fase e quando ela termina (`elapsedRealtime`, 0 = sem prazo). */
private suspend fun runStep(
    context: Context,
    control: BenchCameraControl,
    thermal: ThermalWatcher,
    order: Int,
    step: BenchStep,
    measureMillis: Long,
    onPhase: (String, Long) -> Unit,
): BenchResult {
    val batteryStart = readBattery(context).temperatureC
    val startGeneration = control.probe.state.value.generation
    val t0 = SystemClock.elapsedRealtime()
    onPhase("abrindo câmera e Landmarker", 0L)
    control.use(step.config)
    val firstTick = withTimeoutOrNull(FIRST_RESULT_TIMEOUT_MILLIS) {
        control.probe.state.first { it.generation > startGeneration && it.frames > 0 }
    }
    if (firstTick == null) {
        return emptyResult(order, step, batteryStart, "sem resultados em ${FIRST_RESULT_TIMEOUT_MILLIS / 1000} s")
    }
    val firstResultMillis = SystemClock.elapsedRealtime() - t0
    val generation = firstTick.generation
    onPhase("aquecendo", SystemClock.elapsedRealtime() + WARMUP_MILLIS)
    delay(WARMUP_MILLIS)
    control.window(reset = true)
    val before = control.stats()
    onPhase("medindo", SystemClock.elapsedRealtime() + measureMillis)
    var pssMax = Float.NaN
    var elapsed = 0L
    while (elapsed < measureMillis) {
        val d = minOf(PSS_SAMPLE_MILLIS, measureMillis - elapsed)
        delay(d)
        elapsed += d
        val pss = withContext(Dispatchers.Default) { readPssMb() }
        if (pssMax.isNaN() || pss > pssMax) pssMax = pss
    }
    val window = control.window(reset = false)
    val after = control.stats()
    val interrupted = control.probe.state.value.generation != generation
    return BenchResult(
        order = order,
        step = step,
        firstResultMillis = firstResultMillis,
        window = window,
        droppedBusy = after.droppedBusy - before.droppedBusy,
        droppedRate = after.droppedRate - before.droppedRate,
        errors = after.errors - before.errors,
        receivedWidth = after.frameWidth,
        receivedHeight = after.frameHeight,
        effectiveDelegate = after.delegate,
        pssMaxMb = pssMax,
        batteryStartC = batteryStart,
        batteryEndC = readBattery(context).temperatureC,
        thermalEnd = thermal.currentStatus(),
        headroomEnd = thermal.headroom(),
        note = when {
            interrupted -> "$INTERRUPTED (giro, troca de app ou tela apagada)"
            step.config.delegate == InferenceDelegate.GPU && after.delegate != InferenceDelegate.GPU ->
                "GPU indisponível: rodou em CPU"
            else -> ""
        },
    )
}

private fun emptyResult(order: Int, step: BenchStep, batteryStart: Float, note: String) = BenchResult(
    order, step, -1, PipelineWindow.EMPTY, 0, 0, 0, 0, 0, step.config.delegate, Float.NaN, batteryStart, Float.NaN,
    -1, Float.NaN, note,
)

@Composable
private fun BenchResults(s: BenchState.Done, specs: DeviceSpecs, context: Context, onAgain: () -> Unit, onExit: () -> Unit) {
    BenchText("Benchmark — resultado (fotografe ou exporte)", bold = true)
    Mono("${specs.manufacturer} ${specs.model}  SoC ${specs.socManufacturer ?: "?"} ${specs.socModel ?: "?"}  " +
        "RAM ${"%.1f".format(specs.totalRamBytes / 1_073_741_824.0)} GiB  API ${specs.sdkInt}")
    Mono("semente ${s.seed}  medição ${s.measureMillis / 1000} s  aquecimento ${WARMUP_MILLIS / 1000} s  pausa ${PAUSE_MILLIS / 1000} s  versão ${BuildConfig.VERSION_NAME}")
    s.aborted?.let { BenchText(it, color = Color(0xFFFF6B6B)) }
    Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Mono("ord config         deleg  recebido  1º res  fps   inf p50/p95   conv p95  câm p50  PSS máx  bat °C     térm")
        for (r in s.results) {
            val w = r.window
            Mono(
                "%-3d %-14s %-6s %-9s %6s %5s %6s/%-6s %8s %8s %8s %4s→%-4s %s".format(
                    r.order, r.step.id, r.effectiveDelegate.name,
                    if (r.receivedWidth > 0) "${r.receivedWidth}×${r.receivedHeight}" else "—",
                    if (r.firstResultMillis >= 0) "${r.firstResultMillis}ms" else "—",
                    fmt(w.fps, 1), fmt(w.inference.p50Millis, 1), fmt(w.inference.p95Millis, 1),
                    fmt(w.conversion.p95Millis, 1), fmt(w.camera.p50Millis, 1), fmt(r.pssMaxMb, 0),
                    fmt(r.batteryStartC, 1), fmt(r.batteryEndC, 1), thermalLabel(r.thermalEnd),
                ),
                color = if (r.note.isEmpty()) Color.White else Color(0xFFFFD54F),
            )
            if (r.note.isNotEmpty()) Mono("    ${r.note}", color = Color(0xFFFFD54F))
        }
    }
    Mono(
        "inf = inferência; conv = conversão do quadro; câm = sensor→app (base ${s.results.firstOrNull()?.window?.sensorTimeBase ?: "?"}). " +
            "Configurações na ordem em que rodaram. Modo leve não entra: compare em aparelho de entrada real.",
        color = Color(0xFFBBBBBB),
    )
    Row {
        Button(onClick = {
            val name = "benchmark_${safeName("${specs.manufacturer}_${specs.model}")}_${fileStamp(s.date)}.csv"
            shareCsvText(context, name, benchCsv(s, specs))
        }) { Text("Exportar CSV") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onAgain) { Text("De novo") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onExit) { Text("Voltar") }
    }
}

private fun benchCsv(s: BenchState.Done, specs: DeviceSpecs): String = buildString {
    appendLine(
        csvLine(
            listOf(
                "data_hora", "semente", "ordem", "config", "delegado_pedido", "delegado_efetivo", "blendshapes",
                "res_pedida", "res_recebida", "fps_alvo", "aquecimento_s", "medicao_s", "primeiro_resultado_ms", "fps",
                "resultados", "rosto_pct", "camera_p50_ms", "camera_p95_ms", "conversao_p50_ms", "conversao_p95_ms",
                "inferencia_p50_ms", "inferencia_p95_ms", "extracao_p50_ms", "extracao_p95_ms", "descartes_ocupado",
                "descartes_taxa", "erros", "pss_max_mb", "bateria_ini_c", "bateria_fim_c", "termico_fim",
                "headroom_fim", "base_carimbo", "observacao",
            ) + deviceCsvHeader(),
        ),
    )
    val date = fileStamp(s.date)
    for (r in s.results) {
        val c = r.step.config
        val w = r.window
        appendLine(
            csvLine(
                listOf(
                    date, s.seed, r.order, r.step.id, c.delegate.name, r.effectiveDelegate.name, c.blendshapesEnabled,
                    "${c.width}x${c.height}", if (r.receivedWidth > 0) "${r.receivedWidth}x${r.receivedHeight}" else null,
                    c.targetFps, WARMUP_MILLIS / 1000, s.measureMillis / 1000, r.firstResultMillis.takeIf { it >= 0 },
                    w.fps, w.results, w.faceFraction * 100f,
                ) + stageCsv(w.camera) + stageCsv(w.conversion) + stageCsv(w.inference) + stageCsv(w.extraction) +
                    listOf(
                        r.droppedBusy, r.droppedRate, r.errors, r.pssMaxMb, r.batteryStartC, r.batteryEndC,
                        r.thermalEnd, r.headroomEnd, w.sensorTimeBase.name, r.note.ifEmpty { null },
                    ) + deviceCsvValues(specs),
            ),
        )
    }
}

@Composable
private fun BenchText(text: String, bold: Boolean = false, color: Color = Color.White) {
    Text(
        text = text,
        color = color,
        fontSize = 15.sp,
        fontWeight = if (bold) FontWeight.Bold else null,
    )
}
