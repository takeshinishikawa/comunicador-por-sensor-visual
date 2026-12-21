package io.github.takeshinishikawa.comunicador.vision

import android.content.Context
import android.os.SystemClock
import android.view.View
import androidx.camera.core.ImageAnalysis
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.PerfState
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.FeatureSource
import io.github.takeshinishikawa.comunicador.vision.camera.FrontCamera
import io.github.takeshinishikawa.comunicador.vision.features.FaceFeatureExtractor
import io.github.takeshinishikawa.comunicador.vision.landmarker.FaceLandmarkerEngine
import io.github.takeshinishikawa.comunicador.vision.perf.PerfMeter
import io.github.takeshinishikawa.comunicador.vision.source.conflatedFeatureFlow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [FeatureSource] real (TK-027): câmera frontal (CameraX) → Face Landmarker (MediaPipe) → [FaceFeatures].
 *
 * - Coletar [features] liga câmera e Landmarker; cancelar desliga os dois. Um coletor por vez.
 * - Saída em `Channel.CONFLATED`; análise do quadro, extração e medição rodam em [pipelineDispatcher]
 *   (`limitedParallelism(1)`, arquitetura §4). O ouvinte do MediaPipe só copia os landmarks para buffers internos.
 * - Nada do quadro nem landmark sai do módulo: só [FaceFeatures], [perf] e [stats] (números).
 * - Falha irrecuperável (sem câmera frontal, câmera ocupada, Landmarker não cria) encerra o fluxo com
 *   `FeatureSourceException` (código, sem texto).
 * - A câmera segue o ciclo de vida de [lifecycleOwner]: em STOPPED não chegam quadros.
 *
 * Crie e use na thread principal (a pré-visualização é uma `View`).
 */
class CameraFeatureSource(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    val config: PipelineConfig = DEFAULT_CONFIG,
    private val clock: Clock = Clock { SystemClock.elapsedRealtimeNanos() },
    private val pipelineDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) : FeatureSource {
    private val appContext: Context = context.applicationContext
    private val viewContext: Context = context
    private val pipelineExecutor = pipelineDispatcher.asExecutor()
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)
    private val camera = FrontCamera(viewContext, lifecycleOwner, pipelineExecutor)

    private val _perf = MutableStateFlow(PerfState(config, 0, 0f, Float.NaN, Float.NaN))

    /** Desempenho medido (fps, p50/p95 de inferência), atualizado ~2×/s enquanto coleta. */
    val perf: StateFlow<PerfState> = _perf.asStateFlow()

    private val _stats = MutableStateFlow(PipelineStats.EMPTY)

    /** Contadores do pipeline (quadros em voo, descartes, erros) para o laboratório. */
    val stats: StateFlow<PipelineStats> = _stats.asStateFlow()

    /** Pré-visualização da câmera frontal, só para exibir (nunca gravada). */
    val previewView: View get() = camera.previewView

    override val features: Flow<FaceFeatures> = conflatedFeatureFlow { sink ->
        val extractor = FaceFeatureExtractor()
        val meter = PerfMeter()
        var resultsSinceSnapshot = 0
        var effectiveConfig = config
        var engineRef: FaceLandmarkerEngine? = null
        val engine = try {
            FaceLandmarkerEngine(
                context = appContext,
                config = config,
                clock = clock,
                onResult = { frame, token, inferenceNanos ->
                    // Thread do MediaPipe: só agenda; o quadro segue "em voo" até a extração terminar.
                    pipelineExecutor.execute {
                        val features = extractor.extract(frame)
                        engineRef?.release(token)
                        meter.onResult(clock.nowNanos(), inferenceNanos)
                        sink.emit(features)
                        if (++resultsSinceSnapshot >= SNAPSHOT_EVERY) {
                            resultsSinceSnapshot = 0
                            _perf.value = meter.snapshot(effectiveConfig)
                            engineRef?.let { publishStats(it) }
                        }
                    }
                },
                onError = { code ->
                    if (code == EventCode.LANDMARKER_ERROR) engineRef?.let { publishStats(it) }
                },
            )
        } catch (e: Exception) {
            sink.fail(EventCode.LANDMARKER_ERROR)
            null
        }
        engineRef = engine
        if (engine != null) {
            effectiveConfig = config.copy(delegate = engine.delegate)
            _perf.value = PerfState(effectiveConfig, 0, 0f, Float.NaN, Float.NaN)
            val analyzer = ImageAnalysis.Analyzer { image ->
                try {
                    engine.submit(image)
                } finally {
                    image.close() // close() imediato: o pixel já foi copiado (ou o quadro foi descartado)
                }
            }
            mainExecutor.execute {
                camera.start(config, analyzer) { sink.fail(EventCode.CAMERA_ERROR) }
            }
        }
        val stop: () -> Unit = {
            mainExecutor.execute {
                camera.stop()
                // Depois da última análise em andamento (mesmo executor de 1 tarefa por vez).
                pipelineExecutor.execute { engine?.close() }
            }
        }
        stop
    }

    private fun publishStats(engine: FaceLandmarkerEngine) {
        val gate = engine.gate
        _stats.value = PipelineStats(
            inFlight = gate.inFlight,
            admitted = gate.admitted,
            droppedBusy = gate.droppedBusy,
            droppedRate = gate.droppedRate,
            staleReleases = gate.staleReleases,
            outOfOrder = gate.outOfOrder,
            errors = engine.errors.get(),
            bitmapFallbacks = engine.bitmapFallbacks.get(),
            frameWidth = engine.lastFrameWidth,
            frameHeight = engine.lastFrameHeight,
            rotationDegrees = engine.lastRotationDegrees,
            delegate = engine.delegate,
        )
    }

    companion object {
        /** Degrau inicial da Fase 0: 640×480, 30 fps alvo, CPU, blendshapes ligados. */
        val DEFAULT_CONFIG: PipelineConfig = PipelineConfig(
            width = 640,
            height = 480,
            targetFps = 30,
            delegate = InferenceDelegate.CPU,
            cpuThreads = 2,
            blendshapesEnabled = true,
        )
        private const val SNAPSHOT_EVERY: Int = 15
    }
}
