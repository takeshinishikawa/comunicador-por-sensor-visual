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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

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
 * - Troca de configuração (TK-039, modo leve do laboratório): mude [config] e colete de novo. Cada coleta lê [config]
 *   ao começar e **espera a anterior desligar por completo** (câmera desligada e Landmarker fechado) antes de ligar
 *   câmera e Landmarker de novo: nunca há dois Landmarkers vivos nem dois quadros em voo. A mesma câmera e a mesma
 *   [previewView] servem às duas configurações.
 *
 * Crie e use na thread principal (a pré-visualização é uma `View`).
 */
class CameraFeatureSource(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    initialConfig: PipelineConfig = DEFAULT_CONFIG,
    private val clock: Clock = Clock { SystemClock.elapsedRealtimeNanos() },
    private val pipelineDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) : FeatureSource {
    private val appContext: Context = context.applicationContext
    private val viewContext: Context = context
    private val pipelineExecutor = pipelineDispatcher.asExecutor()
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)
    private val camera = FrontCamera(viewContext, lifecycleOwner, pipelineExecutor)

    /**
     * Configuração da próxima coleta (lida ao começar a coletar; mudar durante a coleta só vale na próxima). A resolução
     * nunca muda sozinha: só quando o chamador troca a configuração e coleta de novo.
     */
    @Volatile var config: PipelineConfig = initialConfig

    /** Sessões ligadas ou ainda desligando (0 = câmera desligada e Landmarker fechado). */
    private val sessions = MutableStateFlow(0)

    private val _perf = MutableStateFlow(PerfState(initialConfig, 0, 0f, Float.NaN, Float.NaN))

    /** Desempenho medido (fps, p50/p95 de inferência), atualizado ~2×/s enquanto coleta. */
    val perf: StateFlow<PerfState> = _perf.asStateFlow()

    private val _stats = MutableStateFlow(PipelineStats.EMPTY)

    /** Contadores do pipeline (quadros em voo, descartes, erros) para o laboratório. */
    val stats: StateFlow<PipelineStats> = _stats.asStateFlow()

    /** Pré-visualização da câmera frontal, só para exibir (nunca gravada). */
    val previewView: View get() = camera.previewView

    override val features: Flow<FaceFeatures> = flow {
        // Espera a coleta anterior terminar de desligar (troca de modo): 1 Landmarker e 1 quadro em voo, no máximo.
        sessions.first { it == 0 }
        emitAll(session())
    }

    private fun session(): Flow<FaceFeatures> = conflatedFeatureFlow { sink ->
        sessions.update { it + 1 }
        val sessionConfig = config
        // active: pipeline ainda aberto (só muda no executor do pipeline). stopping: coleta cancelada (lido na thread
        // principal antes de ligar a câmera, para não ligar depois do desligamento).
        val active = AtomicBoolean(true)
        val stopping = AtomicBoolean(false)
        _stats.value = PipelineStats.EMPTY.copy(delegate = sessionConfig.delegate)
        _perf.value = PerfState(sessionConfig, 0, 0f, Float.NaN, Float.NaN)
        val extractor = FaceFeatureExtractor()
        val meter = PerfMeter()
        var resultsSinceSnapshot = 0
        var effectiveConfig = sessionConfig
        // Só lido/escrito no executor do pipeline (criação, extração, fechamento); o ouvinte de erro só lê números.
        var engineRef: FaceLandmarkerEngine? = null

        // FaceLandmarker.createFromOptions carrega o modelo (dezenas a centenas de ms): roda no executor do pipeline,
        // nunca na thread principal. A coleta anterior já fechou o Landmarker dela antes de esta começar (sessions == 0,
        // fechamento no mesmo executor serial): no máximo 1 Landmarker vivo.
        pipelineExecutor.execute {
            if (stopping.get()) return@execute
            val engine = try {
                FaceLandmarkerEngine(
                    context = appContext,
                    config = sessionConfig,
                    clock = clock,
                    onResult = { frame, token, inferenceNanos ->
                        // Thread do MediaPipe: só agenda; o quadro segue "em voo" até a extração terminar.
                        pipelineExecutor.execute {
                            if (!active.get()) {
                                engineRef?.release(token)
                                return@execute
                            }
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
                        if (code == EventCode.LANDMARKER_ERROR && active.get()) engineRef?.let { publishStats(it) }
                    },
                )
            } catch (e: Exception) {
                sink.fail(EventCode.LANDMARKER_ERROR)
                return@execute
            }
            engineRef = engine
            effectiveConfig = sessionConfig.copy(delegate = engine.delegate)
            _perf.value = PerfState(effectiveConfig, 0, 0f, Float.NaN, Float.NaN)
            val analyzer = ImageAnalysis.Analyzer { image ->
                try {
                    if (active.get()) engine.submit(image)
                } finally {
                    image.close() // close() imediato: o pixel já foi copiado (ou o quadro foi descartado)
                }
            }
            mainExecutor.execute {
                if (!stopping.get()) camera.start(sessionConfig, analyzer) { sink.fail(EventCode.CAMERA_ERROR) }
            }
        }
        val stop: () -> Unit = {
            stopping.set(true)
            mainExecutor.execute {
                camera.stop()
                // Depois da criação e da última análise em andamento (mesmo executor de 1 tarefa por vez).
                pipelineExecutor.execute {
                    active.set(false)
                    engineRef?.close()
                    engineRef = null
                    sessions.update { it - 1 }
                }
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

        /**
         * Modo leve do laboratório (TK-039): aproxima um aparelho de entrada num aparelho médio/topo. Pede 320×240 (a
         * câmera entrega a menor resolução suportada ≥ isso, ou a mais próxima), teto de 15 fps (quadros acima são
         * descartados antes da inferência), CPU, blendshapes ligados (a direção provisória depende deles).
         * `cpuThreads = 1` fica registrado, mas o MediaPipe Tasks (Android) não expõe o número de threads: não é
         * aplicado. Não substitui teste em aparelho de entrada real.
         */
        val LITE_CONFIG: PipelineConfig = PipelineConfig(
            width = 320,
            height = 240,
            targetFps = 15,
            delegate = InferenceDelegate.CPU,
            cpuThreads = 1,
            blendshapesEnabled = true,
        )
        private const val SNAPSHOT_EVERY: Int = 15
    }
}
