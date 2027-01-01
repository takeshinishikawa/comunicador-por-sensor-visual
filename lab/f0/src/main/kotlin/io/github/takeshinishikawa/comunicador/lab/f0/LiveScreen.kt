package io.github.takeshinishikawa.comunicador.lab.f0

import android.os.SystemClock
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.gaze.AxisCalibration
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibrationCollector
import io.github.takeshinishikawa.comunicador.gaze.DirectionSignals
import io.github.takeshinishikawa.comunicador.gaze.EightWayRuns
import io.github.takeshinishikawa.comunicador.gaze.GuidedOrientationProtocol
import io.github.takeshinishikawa.comunicador.gaze.HorizontalSource
import io.github.takeshinishikawa.comunicador.gaze.LongBlinkTrial
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol
import io.github.takeshinishikawa.comunicador.gaze.PoseCompensationParams
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkEnd
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkTally
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource
import io.github.takeshinishikawa.comunicador.vision.CameraStatus
import io.github.takeshinishikawa.comunicador.vision.device.DeviceProbe

private enum class LabMode { LIVE, CALIBRATING, REVIEW, BLINK_SETUP, BLINK, BLINK_SUMMARY, RAPID_BLINK, GUIDED, LOOK, BENCH, LONG_SETUP, LONG, LATENCY }

/** Leitura de um quadro para a tela: sinais brutos e, por variante, normalizados e direção. */
private data class LiveReading(
    val features: FaceFeatures? = null,
    val rawH: Float = Float.NaN,
    val rawHBlend: Float = Float.NaN,
    val rawVIris: Float = Float.NaN,
    val rawVBlend: Float = Float.NaN,
    val blend: VariantReading = VariantReading(),
    val iris: VariantReading = VariantReading(),
    /** Olho fechado pelo critério do estimador (relativo ao neutro calibrado; fixo sem calibração). */
    val closed: Boolean = false,
)

private data class VariantReading(
    val h: Float = Float.NaN,
    val v: Float = Float.NaN,
    val direction: Direction = Direction.UNKNOWN,
    /** Deslocamento do neutro descontado pela compensação de movimento (escala do sinal normalizado). */
    val shiftH: Float = 0f,
    val shiftV: Float = 0f,
)

private fun CalibratedDirectionEstimator.toReading(direction: Direction) =
    VariantReading(lastNormalizedHorizontal, lastNormalizedVertical, direction, lastPoseShiftHorizontal, lastPoseShiftVertical)

/** Espera antes de começar a colher o centro (o olhar sai do botão e chega ao ponto). */
private const val CALIBRATION_LEAD_IN_NANOS = 1_000_000_000L

/**
 * Tela ao vivo do laboratório: pré-visualização da câmera frontal + painel com fps, latência de inferência p50/p95,
 * rosto sim/não, sinais brutos e calibrados por eixo, direção calibrada das duas variantes e a ficha do aparelho.
 * Tela sempre ligada (`keepScreenOn`, sem permissão). Daqui só as medianas da calibração são gravadas ([CalibrationStore]); a única
 * série gravável é a do teste do olhar, por escolha ([LookRecordings]).
 *
 * Orientação: retrato e paisagem liberados. A rotação vem de [rememberDisplayRotation]; mudar a rotação cancela a
 * coleta e a nova só liga câmera e Landmarker depois que a anterior desligou por completo (garantido por
 * [CameraFeatureSource]); os casos de uso da câmera são recriados com a rotação nova. A Activity não é recriada
 * (`configChanges` no manifesto), então a fonte e o Landmarker nunca ficam duplicados. A calibração é escolhida pela
 * rotação atual.
 *
 * Compensação de movimento (TK-222): interruptor, ligada ao abrir, vale só para a direção mostrada aqui e na latência; os
 * testes guiado e do olhar seguem sem ela. Trocar recria os estimadores, sem religar a câmera.
 *
 * Modo leve (TK-039): interruptor que troca para [CameraFeatureSource.LITE_CONFIG] (320×240, teto 15 fps, CPU).
 */
@Composable
fun LiveScreen(lifecycleOwner: LifecycleOwner) {
    val context = LocalContext.current
    val source = remember { CameraFeatureSource(context, lifecycleOwner) }
    val specs = remember { DeviceProbe.read(context.applicationContext) }
    val store = remember { CalibrationStore(context) }
    var calibrations by remember { mutableStateOf(store.loadAll()) }
    val rotation by rememberDisplayRotation()
    val calibration = calibrations[rotation]
    var lite by remember { mutableStateOf(false) }
    var resolution by remember { mutableStateOf(LabResolution.VGA) }
    var mode by remember { mutableStateOf(LabMode.LIVE) }
    var notice by remember { mutableStateOf<String?>(null) }
    var collector by remember { mutableStateOf<DirectionCalibrationCollector?>(null) }
    // Calibração incompleta (algum lado FRACO) aguardando decisão: recalibrar, usar mesmo assim ou descartar.
    var pending by remember { mutableStateOf<Pair<Int, DirectionCalibration>?>(null) }
    var calibrationStartNanos by remember { mutableStateOf(Long.MIN_VALUE) }
    var blinkTrial by remember { mutableStateOf<LongBlinkTrial?>(null) }
    var blinkResult by remember { mutableStateOf<Pair<LongBlinkTrial.Summary, BlinkTestMeta>?>(null) }
    // Soma das fases naturais por condições iguais (meta de falsos exige 30 min efetivos); só em RAM, some ao fechar.
    var blinkTallies by remember { mutableStateOf(mapOf<String, LongBlinkTrial.FalseRateTally>()) }
    var compensate by remember { mutableStateOf(true) }
    val view = LocalView.current
    val estimatorConfig = remember(compensate, rotation, view) {
        CalibratedDirectionEstimator.Config(
            poseCompensation = compensate,
            poseParams = PoseCompensationParams.forScreen(screenLongSideCm(view), rotation),
        )
    }
    val blendEstimator = remember(calibration, estimatorConfig) {
        CalibratedDirectionEstimator(calibration, SignalVariant.BLENDSHAPES, estimatorConfig)
    }
    val irisEstimator = remember(calibration, estimatorConfig) {
        CalibratedDirectionEstimator(calibration, SignalVariant.IRIS_ONLY, estimatorConfig)
    }
    // A coleta roda num efeito que não recomeça ao calibrar: lê sempre os estimadores da calibração atual.
    val estimators by rememberUpdatedState(blendEstimator to irisEstimator)
    var reading by remember { mutableStateOf(LiveReading()) }
    var failure by remember { mutableStateOf<String?>(null) }
    val perf by source.perf.collectAsState()
    val stats by source.stats.collectAsState()
    val cameraStatus by source.cameraStatus.collectAsState()

    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Teste guiado retrato × paisagem (L04): usa a mesma câmera e o mesmo Landmarker desta tela.
    val scope = rememberCoroutineScope()
    var guided by remember { mutableStateOf<GuidedSession?>(null) }

    // Teste do olhar (TK-228): idem. A soma das 8 direções entre execuções vive só aqui, em RAM, até o Lab fechar.
    var look by remember { mutableStateOf<LookSession?>(null) }
    val eightWayRuns = remember { EightWayRuns() }

    // Piscadas rápidas (TK-243): idem. A soma das contagens longas em condições iguais também vive só aqui, em RAM.
    var rapid by remember { mutableStateOf<RapidBlinkSession?>(null) }
    val rapidTallies = remember { mutableMapOf<String, RapidBlinkTally>() }

    // Benchmark (TK-039): força a configuração da câmera (ou a desliga na pausa) sem criar outra fonte nem outro
    // Landmarker; a coleta abaixo recomeça a cada troca. A sonda conta coletas e resultados para quem mede.
    var benchConfig by remember { mutableStateOf<PipelineConfig?>(null) }
    var cameraOff by remember { mutableStateOf(false) }
    val collectionProbe = remember { CollectionProbe() }
    val benchControl = remember(source) {
        object : BenchCameraControl {
            override fun use(config: PipelineConfig?) {
                // Depois de sair do benchmark (cancelado), o `finally` do medidor não desliga mais a câmera.
                if (mode != LabMode.BENCH) return
                if (config == null) {
                    cameraOff = true
                } else {
                    benchConfig = config
                    cameraOff = false
                }
            }
            override val probe: CollectionProbe get() = collectionProbe
            override suspend fun window(reset: Boolean) = source.pipelineWindow(reset)
            override fun stats() = source.stats.value
        }
    }
    // Sessão longa (TK-041): uma linha por minuto, gravada em lote; marcador detecta fechamento.
    var longRun by remember { mutableStateOf<LongSessionRun?>(null) }
    var longNotice by remember {
        mutableStateOf(LongSessionFiles.recoverAbandoned(context) { longSessionEventLine(it, specs) })
    }
    fun sessionConfigLabel(): String {
        val c = pipelineConfigFor(lite, resolution)
        return "${if (lite) "LEVE " else ""}${c.delegate} ${c.width}x${c.height} ${c.targetFps}fps " +
            if (c.blendshapesEnabled) "blend" else "sem-blend"
    }
    LaunchedEffect(longRun) {
        val run = longRun ?: return@LaunchedEffect
        source.pipelineWindow(reset = true)
        var next = run.startElapsedMillis + 60_000L
        while (true) {
            delay((next - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            // Processo congelado em 2º plano (freezer do Android): ao voltar, uma linha só cobre o buraco (janela_s e
            // hora mostram), em vez de uma rajada de minutos com janela ~0 (fps sem sentido).
            next += 60_000L
            val now = SystemClock.elapsedRealtime()
            if (next <= now) next = now + 60_000L
            val w = source.pipelineWindow(reset = true)
            run.tick(
                w = w,
                stats = source.stats.value,
                foreground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
                orientation = orientationLabel(rotation),
            )
        }
    }
    // Tela destruída ou recriada com a sessão aberta: grava o que há e marca o evento (o marcador não fica aberto).
    DisposableEffect(longRun) {
        val run = longRun
        onDispose { run?.abortNow("interrompida: tela fechada ou recriada sem Encerrar") }
    }

    // Tela de latência (TK-045): carimbos do lado da tela (entrega, estimador, render).
    val latencyProbe = remember { LatencyProbe() }

    fun exitBench() {
        benchConfig = null
        cameraOff = false
        mode = LabMode.LIVE
    }
    fun exitGuided() {
        guided?.close()
        guided = null
        mode = LabMode.LIVE
    }
    fun exitLook() {
        look?.close()
        look = null
        mode = LabMode.LIVE
    }
    fun exitRapid() {
        rapid?.close()
        rapid = null
        mode = LabMode.LIVE
    }
    fun perfSnapshot() = PerfSnapshot(
        fps = perf.measuredFps,
        p50 = perf.inferenceP50Millis,
        p95 = perf.inferenceP95Millis,
        mode = if (lite) "LEVE" else "padrão",
        resolution = resolutionLine(pipelineConfigFor(lite, resolution), stats.frameWidth, stats.frameHeight),
    )
    DisposableEffect(Unit) {
        onDispose {
            guided?.close()
            look?.close()
            rapid?.close()
        }
    }
    // Segundo plano pausa o roteiro (a câmera desliga); girar não pausa: o roteiro decide pela orientação.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                guided?.pause()
                look?.pause()
                rapid?.stop(RapidBlinkEnd.BACKGROUND)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(rotation) {
        guided?.onRotation(rotation)
        look?.onRotation(rotation)
        rapid?.stop(RapidBlinkEnd.ROTATION)
    }

    fun startCalibration() {
        notice = null
        pending = null
        calibrationStartNanos = Long.MIN_VALUE
        collector = DirectionCalibrationCollector()
        mode = LabMode.CALIBRATING
    }

    fun saveCalibration(r: Int, result: DirectionCalibration, note: String) {
        store.save(r, result)
        calibrations = calibrations + (r to result)
        notice = note
    }

    fun onCalibrationFrame(f: FaceFeatures) {
        val c = collector ?: return
        if (calibrationStartNanos == Long.MIN_VALUE) calibrationStartNanos = f.tsNanos
        if (f.tsNanos - calibrationStartNanos < CALIBRATION_LEAD_IN_NANOS) return
        c.onFrame(f)
        when (c.state) {
            DirectionCalibrationCollector.State.DONE -> {
                val result = c.result ?: return
                collector = null
                if (weakSides(result).isEmpty()) {
                    saveCalibration(rotation, result, "Calibração salva para ${orientationLabel(rotation)}.")
                    mode = LabMode.LIVE
                } else {
                    pending = rotation to result
                    mode = LabMode.REVIEW
                }
            }
            DirectionCalibrationCollector.State.FAILED -> {
                notice = "Calibração falhou no alvo ${directionLabel(c.currentTargetOrLast())}: faltaram amostras " +
                    "(rosto fora ou olhos fechados). Tente de novo."
                collector = null
                mode = LabMode.LIVE
            }
            DirectionCalibrationCollector.State.RUNNING -> Unit
        }
    }

    // Teste de piscada (TK-036): ao terminar ou ser interrompido, mostra o resumo do que foi contado.
    fun finishBlink() {
        val t = blinkTrial ?: return
        t.finish()
        val s = t.summary()
        val meta = BlinkTestMeta(
            orientation = orientationLabel(rotation),
            mode = if (lite) "LEVE" else "padrão",
            resolution = resolutionLine(pipelineConfigFor(lite, resolution), stats.frameWidth, stats.frameHeight),
            fps = perf.measuredFps,
            p50 = perf.inferenceP50Millis,
            p95 = perf.inferenceP95Millis,
            device = deviceLine(specs),
            calibrated = calibrations[rotation] != null,
        )
        if (s.naturalEffectiveMillis > 0) {
            val key = meta.tallyKey(s.minHoldMillis)
            blinkTallies = blinkTallies + (key to ((blinkTallies[key] ?: LongBlinkTrial.FalseRateTally()) + s))
        }
        blinkResult = s to meta
        blinkTrial = null
        mode = LabMode.BLINK_SUMMARY
    }

    fun onBlinkFrame(f: FaceFeatures) {
        val t = blinkTrial ?: return
        t.onFrame(f)
        if (t.phase == LongBlinkTrial.Phase.DONE) finishBlink()
    }

    // Coleta só em STARTED: em STOPPED (segundo plano, tela apagada) a coleta é cancelada e a fonte desliga câmera e
    // Landmarker; ao voltar, uma nova coleta liga tudo de novo. Também recomeça ao trocar o modo leve ou a rotação.
    LaunchedEffect(source, lite, resolution, rotation, lifecycleOwner, benchConfig, cameraOff) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (mode == LabMode.CALIBRATING) {
                notice = "Interrompido (rotação, modo leve ou app em segundo plano). Refaça."
                collector = null
                mode = LabMode.LIVE
            }
            if (mode == LabMode.BLINK) finishBlink() // parcial: interrompido por rotação, modo leve ou segundo plano
            failure = null
            reading = LiveReading()
            estimators.first.reset()
            estimators.second.reset()
            if (cameraOff) awaitCancellation() // pausa do benchmark: câmera e Landmarker desligados
            source.config = benchConfig ?: pipelineConfigFor(lite, resolution)
            collectionProbe.onCollectionStart()
            try {
                source.features.collect { f ->
                    collectionProbe.onFrame()
                    longRun?.onFrame(f.tsNanos)
                    val (blendEstimator, irisEstimator) = estimators
                    val collectNanos = SystemClock.elapsedRealtimeNanos()
                    val b = blendEstimator.update(f)
                    val i = irisEstimator.update(f)
                    if (mode == LabMode.LATENCY) {
                        val primary = if (blendEstimator.isCalibrated && f.hasBlendshapes) b.direction else i.direction
                        latencyProbe.onFrame(f.tsNanos, collectNanos, SystemClock.elapsedRealtimeNanos() - collectNanos, primary)
                    }
                    // No benchmark, na latência, no teste do olhar e nas piscadas rápidas o painel fica coberto: sem recompor a cada quadro (menos ruído na
                    // medida; na latência, a recomposição atrasaria a coleta e o desenho do marcador).
                    val covered = mode == LabMode.BENCH || mode == LabMode.LATENCY || mode == LabMode.LOOK || mode == LabMode.RAPID_BLINK
                    if (!covered) reading = LiveReading(
                        features = f,
                        rawH = if (f.facePresent) DirectionSignals.horizontal(f) else Float.NaN,
                        rawHBlend = if (f.facePresent) DirectionSignals.horizontalBlendshapes(f) else Float.NaN,
                        rawVIris = if (f.facePresent) DirectionSignals.verticalIris(f) else Float.NaN,
                        rawVBlend = if (f.facePresent) DirectionSignals.verticalBlendshapes(f) else Float.NaN,
                        blend = blendEstimator.toReading(b.direction),
                        iris = irisEstimator.toReading(i.direction),
                        closed = irisEstimator.lastEyesClosed,
                    )
                    if (mode == LabMode.CALIBRATING) onCalibrationFrame(f)
                    if (mode == LabMode.BLINK) onBlinkFrame(f)
                    if (mode == LabMode.GUIDED) guided?.onFrame(f)
                    if (mode == LabMode.LOOK) look?.onFrame(f)
                    if (mode == LabMode.RAPID_BLINK) rapid?.onFrame(f)
                }
            } catch (e: FeatureSourceException) {
                failure = "Falha: ${e.code.name} (${e.code.code})"
                // As telas dos testes cobrem o painel: sem isto a falha ficaria invisível.
                guided?.pause(GuidedOrientationProtocol.PauseReason.NO_FRAMES)
                look?.pause(LookTestProtocol.PauseReason.NO_FRAMES)
                rapid?.stop(RapidBlinkEnd.NO_FRAMES)
            } finally {
                collectionProbe.onCollectionEnd()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { source.previewView }, modifier = Modifier.fillMaxSize())

        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
            Box(modifier = Modifier.weight(1f)) {
                MeasurementPanel(
                    lite = lite, perf = perf, stats = stats, cameraStatus = cameraStatus, reading = reading,
                    rotation = rotation, calibration = calibration, compensate = compensate, failure = failure, notice = notice,
                    modifier = Modifier.align(Alignment.TopStart).verticalScroll(rememberScrollState()),
                )
                val primary = primaryReading(reading, calibration)
                Text(
                    text = if (calibration == null) "SEM CALIBRAÇÃO" else directionLabel(primary.direction),
                    color = Color.White,
                    fontSize = if (calibration == null) 22.sp else 40.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(Color(0x88000000))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Column(
                modifier = Modifier.background(Color(0xAA000000)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Button(onClick = {
                        notice = null
                        guided?.close()
                        guided = GuidedSession(context, scope, rotation) { perfSnapshot() }
                        mode = LabMode.GUIDED
                    }) { Text("Teste guiado") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        notice = null
                        guided?.close()
                        guided = GuidedSession(context, scope, rotation, screenLongSideCm(view)) { perfSnapshot() }
                        mode = LabMode.GUIDED
                    }) { Text("Teste de movimento") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        notice = null
                        look?.close()
                        look = LookSession(context, scope, rotation, eightWayRuns, source, specs) { perfSnapshot() }
                        mode = LabMode.LOOK
                    }) { Text("Teste do olhar") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { startCalibration() }) { Text(if (calibration == null) "Calibrar" else "Recalibrar") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { // sempre ligado: dá para repetir se falhar e apagar a de versão que não carrega mais
                        notice = if (store.clearAll()) "Calibrações apagadas (todas as rotações)." else "Não foi possível apagar. Tente de novo."
                        calibrations = store.loadAll()
                    }) { Text("Apagar calibrações") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { notice = null; mode = LabMode.BLINK_SETUP }) { Text("Teste de piscada") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { notice = null; mode = LabMode.BENCH }) { Text("Benchmark") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { notice = null; mode = LabMode.LONG_SETUP }) { Text("Sessão longa") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { notice = null; mode = LabMode.LATENCY }) { Text("Latência") }
                }
                Text(
                    text = "Versão ${BuildConfig.VERSION_NAME}",
                    color = Color.White,
                    fontSize = 12.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = lite, onCheckedChange = { lite = it })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Modo leve (simula aparelho de entrada — não substitui teste real)",
                        color = Color.White,
                        fontSize = 13.sp,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = compensate, onCheckedChange = { compensate = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Compensar movimento da cabeça e do celular", color = Color.White, fontSize = 13.sp)
                }
                // Resolução dos testes (TK-042): só no modo padrão e fora de teste (troca recomeça a coleta).
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Resolução", color = Color.White, fontSize = 13.sp)
                    LabResolution.entries.forEach { r ->
                        Spacer(Modifier.width(8.dp))
                        val enabled = !lite && mode == LabMode.LIVE
                        if (r == resolution) {
                            Button(enabled = enabled, onClick = {}) { Text(r.label) }
                        } else {
                            OutlinedButton(enabled = enabled, onClick = { resolution = r }) { Text(r.label) }
                        }
                    }
                    if (lite) Text("  (modo leve: 320×240)", color = Color(0xFFFFD54F), fontSize = 12.sp)
                }
                Mono("${specs.manufacturer} ${specs.model}  API ${specs.sdkInt}")
                Mono("RAM ${"%.1f".format(specs.totalRamBytes / 1_073_741_824.0)} GiB  lowRam ${specs.isLowRamDevice}  núcleos ${specs.cpuCores}  máx ${specs.maxCpuFreqKhz?.let { it / 1000 } ?: "?"} MHz")
                Mono("SoC ${specs.socManufacturer ?: "?"} ${specs.socModel ?: "?"}  faixa provisória ${specs.provisionalTier}")
            }
        }

        if (mode == LabMode.CALIBRATING) {
            val c = collector
            val waiting = calibrationStartNanos == Long.MIN_VALUE ||
                (reading.features?.tsNanos ?: Long.MIN_VALUE) - calibrationStartNanos < CALIBRATION_LEAD_IN_NANOS
            TargetOverlay(target = c?.currentTarget ?: Direction.CENTER, dim = waiting) {
                Column(modifier = Modifier.align(Alignment.TopStart).padding(4.dp)) {
                    Mono("Calibração — ${orientationLabel(rotation)}. Cabeça parada; olhe para o ponto.", color = Color(0xFFBBBBBB))
                    if (c != null) {
                        Mono(
                            "alvo ${c.targetIndex + 1}/${c.targets.size} ${directionLabel(c.currentTarget)}  " +
                                "tentativa ${c.attempt}  ${(c.progress * 100).toInt()}%" +
                                if (reading.features?.facePresent == true) "" else "  SEM ROSTO",
                            color = Color(0xFFBBBBBB),
                        )
                    }
                }
                Button(
                    onClick = { collector = null; mode = LabMode.LIVE; notice = "Calibração cancelada." },
                    modifier = Modifier.align(Alignment.BottomStart),
                ) { Text("Cancelar") }
            }
        }

        if (mode == LabMode.REVIEW) {
            pending?.let { (r, result) ->
                IncompleteCalibrationScreen(
                    rotation = r,
                    weak = weakSides(result),
                    calibration = result,
                    onRecalibrate = { startCalibration() },
                    onUseAnyway = {
                        saveCalibration(r, result, "Calibração INCOMPLETA salva para ${orientationLabel(r)} (lados FRACO não serão reconhecidos).")
                        pending = null
                        mode = LabMode.LIVE
                    },
                    onDiscard = {
                        pending = null
                        notice = "Calibração descartada."
                        mode = LabMode.LIVE
                    },
                )
            }
        }

        if (mode == LabMode.BLINK_SETUP) {
            BlinkSetupScreen(
                calibrated = calibration != null,
                onStart = { config ->
                    blinkTrial = LongBlinkTrial(calibration, seed = System.nanoTime(), config = config)
                    mode = LabMode.BLINK
                },
                onRapid = {
                    rapid?.close()
                    rapid = RapidBlinkSession(context, scope, rapidTallies) {
                        val p = perfSnapshot()
                        "${orientationLabel(rotation)}, modo ${p.mode}, ${p.resolution}"
                    }
                    mode = LabMode.RAPID_BLINK
                },
                onCancel = { mode = LabMode.LIVE },
            )
        }

        if (mode == LabMode.BLINK) {
            blinkTrial?.let { t ->
                BlinkTrialOverlay(
                    trial = t,
                    faceOk = reading.features?.facePresent == true,
                    onSkipNatural = { t.skipNatural() },
                    onFinish = { finishBlink() },
                )
            }
        }

        if (mode == LabMode.BENCH) {
            BenchmarkScreen(benchControl, specs, onExit = { exitBench() })
        }

        if (mode == LabMode.LONG_SETUP) {
            LongSessionSetupScreen(
                configLabel = sessionConfigLabel(),
                notice = longNotice,
                onStart = {
                    longNotice = null
                    longRun = LongSessionRun(context, specs, sessionConfigLabel())
                    mode = LabMode.LONG
                },
                onExit = { mode = LabMode.LIVE },
            )
        }

        if (mode == LabMode.LONG) {
            longRun?.let { run ->
                LongSessionRunningScreen(run, sessionConfigLabel(), onFinish = {
                    scope.launch {
                        run.finish()
                        longNotice = "Sessão salva: ${run.file.name}, ${run.minutes} min."
                        longRun = null
                        mode = LabMode.LONG_SETUP
                    }
                })
            }
        }

        if (mode == LabMode.LATENCY) {
            LatencyScreen(
                probe = latencyProbe,
                calibrated = calibration != null,
                window = { reset -> source.pipelineWindow(reset) },
                meta = {
                    "${sessionConfigLabel()}  recebido ${if (stats.frameWidth > 0) "${stats.frameWidth}x${stats.frameHeight}" else "—"}  " +
                        orientationLabel(rotation)
                },
                specs = specs,
                onExit = { mode = LabMode.LIVE },
            )
        }

        if (mode == LabMode.GUIDED) {
            guided?.let { session -> GuidedTestScreen(session, deviceLine(specs), onExit = { exitGuided() }) }
        }

        if (mode == LabMode.LOOK) {
            look?.let { session -> LookTestScreen(session, specs, onExit = { exitLook() }) }
        }

        if (mode == LabMode.RAPID_BLINK) {
            rapid?.let { session ->
                RapidBlinkScreen(
                    session, calibration, deviceLine(specs),
                    onCalibrate = { exitRapid(); startCalibration() },
                    onExit = { exitRapid() },
                )
            }
        }

        if (mode == LabMode.BLINK_SUMMARY) {
            blinkResult?.let { (s, meta) ->
                val tally = blinkTallies[meta.tallyKey(s.minHoldMillis)] ?: LongBlinkTrial.FalseRateTally()
                BlinkSummaryScreen(s, meta, tally, onBack = { mode = LabMode.LIVE })
            }
        }
    }
}

@Composable
private fun IncompleteCalibrationScreen(
    rotation: Int,
    weak: List<String>,
    calibration: DirectionCalibration,
    onRecalibrate: () -> Unit,
    onUseAnyway: () -> Unit,
    onDiscard: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Big("Calibração incompleta — ${orientationLabel(rotation)}", bold = true)
            Big("Lado(s) FRACO: ${weak.joinToString(", ")}")
            Big(
                "O movimento medido nesse lado ficou abaixo do mínimo (ou do ruído do centro): essa direção não será " +
                    "reconhecida e os testes ficariam distorcidos. Recalibre com a cabeça parada, levando o olhar " +
                    "até o ponto de cada lado.",
            )
            calibrationLines(calibration).forEach { Mono(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onRecalibrate) { Text("Recalibrar") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onUseAnyway) { Text("Usar mesmo assim") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onDiscard) { Text("Descartar") }
            }
        }
    }
}

@Composable
private fun Big(text: String, bold: Boolean = false) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 16.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    )
}

@Composable
private fun MeasurementPanel(
    lite: Boolean,
    perf: io.github.takeshinishikawa.comunicador.core.model.PerfState,
    stats: io.github.takeshinishikawa.comunicador.vision.PipelineStats,
    cameraStatus: CameraStatus,
    reading: LiveReading,
    rotation: Int,
    calibration: DirectionCalibration?,
    compensate: Boolean,
    failure: String?,
    notice: String?,
    modifier: Modifier = Modifier,
) {
    val f = reading.features
    val face = f?.facePresent == true
    Column(modifier = modifier.background(Color(0xAA000000)).padding(8.dp)) {
        val cfg = perf.config
        val received = if (stats.frameWidth > 0) "${stats.frameWidth}×${stats.frameHeight} rot ${stats.rotationDegrees}°" else "—"
        Mono(
            "modo ${if (lite) "LEVE" else "padrão"}  |  pedido ${cfg.width}×${cfg.height}  recebido $received",
            color = if (lite) Color(0xFFFFD54F) else Color.White,
        )
        Mono("alvo/teto ${cfg.targetFps} fps  |  delegado ${cfg.delegate}  |  blendshapes ${if (cfg.blendshapesEnabled) "sim" else "não"}")
        Mono("fps ${fmt(perf.measuredFps, 1)}  |  inferência p50 ${fmt(perf.inferenceP50Millis, 1)} ms  p95 ${fmt(perf.inferenceP95Millis, 1)} ms")
        Mono("em voo ${stats.inFlight}  enviados ${stats.admitted}  descartes ocupado ${stats.droppedBusy} taxa ${stats.droppedRate}")
        Mono("fora de ordem ${stats.outOfOrder}  prazo ${stats.staleReleases}  erros ${stats.errors}  conv. lenta ${stats.bitmapFallbacks}")
        Mono("câmera: ${cameraLabel(cameraStatus)}", color = if (cameraStatus.isError) Color(0xFFFF6B6B) else Color.White)
        Mono(
            "orientação ${orientationLabel(rotation)}  |  calibração ${calibrationLabel(calibration)}",
            color = if (calibration == null) Color(0xFFFFD54F) else Color.White,
        )
        Mono(if (face) "ROSTO: sim" else "ROSTO: não", color = if (face) Color(0xFF7CFC00) else Color(0xFFFF6B6B))
        if (f != null && face) {
            Mono("abertura E ${fmt(f.openLeft)} D ${fmt(f.openRight)}  íris ${fmt(f.irisDiameterPx, 1)} px  flags ${f.qualityFlags.bits}")
            Mono("cabeça yaw ${fmt(f.headYaw, 0)}° pitch ${fmt(f.headPitch, 0)}° roll ${fmt(f.headRoll, 0)}° z ${fmt(f.headZ, 0)} cm  rosto x ${fmt(f.faceX)} y ${fmt(f.faceY)}")
            Mono("bruto   h íris ${fmt(reading.rawH, 3)}  h blend ${fmt(reading.rawHBlend, 3)}  v íris ${fmt(reading.rawVIris, 3)}  v blend ${fmt(reading.rawVBlend, 3)}")
            Mono(
                "piscada E ${fmt(f.eyeBlinkLeft)} D ${fmt(f.eyeBlinkRight)}  olho fechado ${if (reading.closed) "SIM" else "não"}  " +
                    closureLabel(calibration),
                color = if (reading.closed) Color(0xFFFFD54F) else Color.White,
            )
        }
        if (calibration != null) {
            val pose = calibration.neutralPose
            Mono(
                when {
                    !compensate -> "compensação: desligada"
                    pose == null -> "compensação: INATIVA (calibração antiga, sem pose: recalibre)"
                    else -> "compensação  blend h ${fmt(reading.blend.shiftH)} v ${fmt(reading.blend.shiftV)}  " +
                        "íris h ${fmt(reading.iris.shiftH)} v ${fmt(reading.iris.shiftV)}"
                },
                color = if (compensate && pose == null) Color(0xFFFFD54F) else Color.White,
            )
            if (pose != null) {
                Mono(
                    "neutro: yaw ${fmt(pose.headYaw, 0)}° pitch ${fmt(pose.headPitch, 0)}° z ${fmt(pose.headZ, 0)} cm  " +
                        "rosto x ${fmt(pose.faceX)} y ${fmt(pose.faceY)}",
                )
            }
            Mono("calib. blend  h ${fmt(reading.blend.h)}  v ${fmt(reading.blend.v)}  → ${directionLabel(reading.blend.direction)}")
            Mono("calib. íris   h ${fmt(reading.iris.h)}  v ${fmt(reading.iris.v)}  → ${directionLabel(reading.iris.direction)}")
            calibrationLines(calibration).forEach { Mono(it) }
        }
        notice?.let { Mono(it, color = Color(0xFF80D8FF)) }
        failure?.let { Mono(it, color = Color(0xFFFF6B6B)) }
    }
}

private fun deviceLine(specs: io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs): String =
    "${specs.manufacturer} ${specs.model}  API ${specs.sdkInt}  SoC ${specs.socManufacturer ?: "?"} " +
        "${specs.socModel ?: "?"}  RAM ${"%.1f".format(specs.totalRamBytes / 1_073_741_824.0)} GiB  " +
        "faixa ${specs.provisionalTier}"

internal val IRIS_MIN_SPAN = CalibratedDirectionEstimator.Config().minSpanIris
internal val BLEND_MIN_SPAN = CalibratedDirectionEstimator.Config().minSpanBlendshapes
private val CLOSURE = CalibratedDirectionEstimator.Config().closure

/**
 * Lados da calibração que a variante principal não reconhece (amplitude abaixo do mínimo efetivo, que considera a MAD
 * do neutro; o horizontal da variante com blendshapes é o de maior amplitude entre íris e `eyeLookIn/Out`). Vazio =
 * calibração completa.
 */
private fun weakSides(c: DirectionCalibration): List<String> {
    val variant = if (c.blendshapes != null) "blend" else "íris"
    return c.weakSides().map { "${directionLabel(it)} ($variant)" }
}

/** Linhas de calibração (neutro/extremos) para painel e resumos: h íris, h blend (com a escolha) e verticais. */
internal fun calibrationLines(c: DirectionCalibration, prefix: String = ""): List<String> = buildList {
    add("${prefix}h íris  ${axisLabel(c.irisOnly.horizontal, IRIS_MIN_SPAN)}")
    c.horizontalBlendshapes?.let { add("${prefix}h blend ${axisLabel(it, BLEND_MIN_SPAN)}") }
    c.blendshapes?.let { add("${prefix}h usado pela variante blend: ${horizontalSourceLabel(it.horizontalSource)}") }
    add("${prefix}v íris  ${axisLabel(c.irisOnly.vertical, IRIS_MIN_SPAN)}")
    c.blendshapes?.let { add("${prefix}v blend ${axisLabel(it.vertical, BLEND_MIN_SPAN)}") }
}

internal fun horizontalSourceLabel(s: HorizontalSource): String =
    if (s == HorizontalSource.BLENDSHAPES) "eyeLookIn/Out (blend)" else "íris"

/** Referência do critério de olho fechado (relativo ao neutro calibrado ou limite fixo). */
private fun closureLabel(c: DirectionCalibration?): String {
    val open = c?.neutralOpenness ?: Float.NaN
    val blink = c?.neutralBlink ?: Float.NaN
    if (!open.isFinite() && !blink.isFinite()) {
        return "(fixo: abertura < ${fmt(CLOSURE.fixedOpenness)} ou piscada > ${fmt(CLOSURE.fixedBlink)})"
    }
    val parts = buildList {
        if (open.isFinite()) add("abertura < ${fmt(CLOSURE.opennessRatio * open)}")
        if (blink.isFinite()) add("piscada > ${fmt(CLOSURE.blinkThreshold(blink))}")
    }
    return "(relativo: ${parts.joinToString(" e ")})"
}

/** Variante principal: blendshapes quando calibrados e presentes no quadro; senão só íris. */
private fun primaryReading(r: LiveReading, calibration: DirectionCalibration?): VariantReading =
    if (calibration?.blendshapes != null && r.features?.hasBlendshapes == true) r.blend else r.iris

private fun DirectionCalibrationCollector.currentTargetOrLast(): Direction = targets[targetIndex]

private fun calibrationLabel(c: DirectionCalibration?): String = when {
    c == null -> "NÃO (toque Calibrar)"
    c.blendshapes != null -> "sim (blend + íris)"
    else -> "sim (só íris)"
}

/** Neutro e extremos de um eixo; avisa lado com amplitude pequena demais (mínimo efetivo, com a MAD do neutro). */
internal fun axisLabel(a: AxisCalibration, baseMinSpan: Float): String {
    val minSpan = a.minSpanFor(baseMinSpan)
    val warn = buildString {
        if (!a.negativeUsable(minSpan)) append("  − FRACO")
        if (!a.positiveUsable(minSpan)) append("  + FRACO")
    }
    return "neutro ${fmt(a.neutral, 3)} (MAD ${fmt(a.neutralMad, 4)})  −${fmt(a.negative, 3)}  +${fmt(a.positive, 3)}$warn"
}

private fun cameraLabel(s: CameraStatus): String = when (s) {
    CameraStatus.OFF -> "desligada"
    CameraStatus.WAITING -> "aguardando ficar livre"
    CameraStatus.OPENING -> "abrindo"
    CameraStatus.OPEN -> "aberta"
    CameraStatus.CLOSED -> "fechada"
    CameraStatus.IN_USE -> "EM USO por outro app (feche-o)"
    CameraStatus.DISABLED -> "DESATIVADA (política do aparelho ou Não perturbe)"
    CameraStatus.UNAVAILABLE -> "INDISPONÍVEL (sem câmera frontal ou falha ao ligar)"
    CameraStatus.ERROR -> "ERRO (o sistema tenta reabrir)"
}

internal fun directionLabel(d: Direction): String = when (d) {
    Direction.CENTER -> "CENTRO"
    Direction.LEFT -> "ESQUERDA"
    Direction.RIGHT -> "DIREITA"
    Direction.UP -> "CIMA"
    Direction.DOWN -> "BAIXO"
    Direction.UNKNOWN -> "—"
}

internal fun fmt(v: Float, decimals: Int = 2): String = if (v.isNaN()) "—" else "%.${decimals}f".format(v)

@Composable
internal fun Mono(text: String, modifier: Modifier = Modifier, color: Color = Color.White) {
    Text(text = text, color = color, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = modifier)
}
