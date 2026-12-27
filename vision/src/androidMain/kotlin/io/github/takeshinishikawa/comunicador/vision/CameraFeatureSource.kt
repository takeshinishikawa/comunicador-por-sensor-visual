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
import io.github.takeshinishikawa.comunicador.vision.lab.LabFacePoints
import io.github.takeshinishikawa.comunicador.vision.lab.LabFacePointsApi
import io.github.takeshinishikawa.comunicador.vision.lab.finishFrame
import io.github.takeshinishikawa.comunicador.vision.landmarker.FaceLandmarkerEngine
import io.github.takeshinishikawa.comunicador.vision.perf.PerfMeter
import io.github.takeshinishikawa.comunicador.vision.perf.PipelineWindow
import io.github.takeshinishikawa.comunicador.vision.perf.StageRecorder
import io.github.takeshinishikawa.comunicador.vision.source.conflatedFeatureFlow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 * - Nada do quadro sai do módulo, só [FaceFeatures], [perf] e [stats] (números). Landmark também não, com uma exceção:
 *   [facePointsListener], só para o Teste do olhar do `:lab:f0` (AGENTS.md §1).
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

    /**
     * Recebe uma cópia de 44 pontos e da posição da cabeça de cada quadro extraído, com ou sem rosto. Só para a gravação
     * do Teste do olhar do `:lab:f0`, e só enquanto a pessoa escolheu gravar; `null` (padrão) = nenhuma cópia.
     *
     * Chamado no executor do pipeline, antes de o [FaceFeatures] do mesmo `tsNanos` sair em [features] (que pode perder
     * quadros se o coletor atrasa; aqui não se perde nenhum). Tem de voltar rápido: demora atrasa os quadros seguintes.
     * O que ele lançar é engolido, sem aviso: quem grava trata os próprios erros. Lido uma vez por quadro: depois de
     * trocar ou anular, o anterior ainda pode receber o quadro em andamento.
     */
    @LabFacePointsApi
    @Volatile
    var facePointsListener: ((LabFacePoints) -> Unit)? = null

    /** Sessões ligadas ou ainda desligando (0 = câmera desligada e Landmarker fechado). */
    private val sessions = MutableStateFlow(0)

    private val _perf = MutableStateFlow(PerfState(initialConfig, 0, 0f, Float.NaN, Float.NaN))

    /**
     * Desempenho medido (fps, p50/p95 de inferência), atualizado por tempo (a cada [SNAPSHOT_PERIOD_MILLIS] ms) enquanto
     * coleta, com ou sem resultados: sem resultado há mais de 1 s, o fps cai a 0.
     */
    val perf: StateFlow<PerfState> = _perf.asStateFlow()

    private val _stats = MutableStateFlow(PipelineStats.EMPTY)

    /** Contadores do pipeline (quadros em voo, descartes, erros) para o laboratório; atualizados junto com [perf]. */
    val stats: StateFlow<PipelineStats> = _stats.asStateFlow()

    private val _cameraStatus = MutableStateFlow(CameraStatus.OFF)

    /** Estado da câmera (aberta, em uso por outro app, desativada, indisponível...) para mostrar na tela. */
    val cameraStatus: StateFlow<CameraStatus> = _cameraStatus.asStateFlow()

    // Etapas por quadro (TK-039/041/045). Só no executor do pipeline.
    private val stages = StageRecorder()

    /**
     * Janela de desempenho desde o início da coleta ou da última leitura com [reset] (resultados, fps, p50/p95 por
     * etapa: câmera, conversão, inferência, extração). Só números. Lida no executor do pipeline (sem corrida com os
     * quadros); pode chamar de qualquer thread. Sem coleta ativa, a janela só cresce sem resultados.
     */
    suspend fun pipelineWindow(reset: Boolean = true): PipelineWindow =
        withContext(pipelineDispatcher) { stages.snapshot(clock.nowNanos(), reset) }

    /** Pré-visualização da câmera frontal, só para exibir (nunca gravada). */
    val previewView: View get() = camera.previewView

    override val features: Flow<FaceFeatures> = flow {
        // Espera a coleta anterior terminar de desligar (troca de modo): 1 Landmarker e 1 quadro em voo, no máximo.
        sessions.first { it == 0 }
        emitAll(session())
    }

    @OptIn(LabFacePointsApi::class)
    private fun session(): Flow<FaceFeatures> = conflatedFeatureFlow { sink ->
        sessions.update { it + 1 }
        val sessionConfig = config
        // active: pipeline ainda aberto (só muda no executor do pipeline). stopping: coleta cancelada (lido na thread
        // principal antes de ligar a câmera, para não ligar depois do desligamento).
        val active = AtomicBoolean(true)
        val stopping = AtomicBoolean(false)
        _stats.value = PipelineStats.EMPTY.copy(delegate = sessionConfig.delegate)
        _perf.value = PerfState(sessionConfig, 0, 0f, Float.NaN, Float.NaN)
        _cameraStatus.value = CameraStatus.OPENING
        val extractor = FaceFeatureExtractor()
        val meter = PerfMeter()
        var effectiveConfig = sessionConfig
        // Só lido/escrito no executor do pipeline (criação, extração, fechamento); o ouvinte de erro só lê números.
        var engineRef: FaceLandmarkerEngine? = null

        // FaceLandmarker.createFromOptions carrega o modelo (dezenas a centenas de ms): roda no executor do pipeline,
        // nunca na thread principal. A coleta anterior já fechou o Landmarker dela antes de esta começar (sessions == 0,
        // fechamento no mesmo executor serial): no máximo 1 Landmarker vivo.
        pipelineExecutor.execute {
            if (stopping.get()) return@execute
            stages.reset(clock.nowNanos())
            val engine = try {
                FaceLandmarkerEngine(
                    context = appContext,
                    config = sessionConfig,
                    clock = clock,
                    onResult = { frame, token, timing ->
                        // Thread do MediaPipe: só agenda; o quadro segue "em voo" até a extração terminar.
                        pipelineExecutor.execute {
                            if (!active.get()) {
                                engineRef?.release(token)
                                return@execute
                            }
                            val extractStart = clock.nowNanos()
                            val features = extractor.extract(frame)
                            val now = clock.nowNanos()
                            // Tempos lidos antes de liberar o quadro (objeto reaproveitado pelo próximo).
                            stages.onResult(
                                cameraNanos = timing.cameraNanos,
                                conversionNanos = timing.conversionNanos,
                                inferenceNanos = timing.inferenceNanos,
                                extractionNanos = now - extractStart,
                                facePresent = features.facePresent,
                                sensorTimeBase = timing.sensorTimeBase,
                            )
                            meter.onResult(now, timing.inferenceNanos)
                            finishFrame(
                                frame = frame,
                                listener = facePointsListener,
                                release = { engineRef?.release(token) },
                                emit = { sink.emit(features) },
                            )
                        }
                    },
                    onError = { _ -> }, // erros contados no motor; o painel os lê no próximo ciclo do relógio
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
                if (stopping.get()) return@execute
                camera.start(
                    sessionConfig,
                    analyzer,
                    onError = {
                        _cameraStatus.value = CameraStatus.UNAVAILABLE
                        sink.fail(EventCode.CAMERA_ERROR)
                    },
                    onStatus = { status -> if (!stopping.get()) _cameraStatus.value = status },
                    onTimestampSource = { engine.sensorDeclaresRealtime = it },
                )
            }
        }
        // Painel por tempo (não por resultado): sem resultados, o fps cai a 0 em vez de congelar. Mesmo executor serial
        // da extração (o medidor é de uma thread por vez).
        val ticker = CoroutineScope(pipelineDispatcher + Job())
        ticker.launch {
            while (isActive) {
                delay(SNAPSHOT_PERIOD_MILLIS)
                if (!active.get()) continue
                _perf.value = meter.snapshot(effectiveConfig, clock.nowNanos())
                engineRef?.let { publishStats(it) }
            }
        }
        val stop: () -> Unit = {
            stopping.set(true)
            ticker.cancel()
            mainExecutor.execute {
                camera.stop()
                if (!_cameraStatus.value.isError) _cameraStatus.value = CameraStatus.OFF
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
        /** Período de atualização de [perf] e [stats]. */
        const val SNAPSHOT_PERIOD_MILLIS: Long = 500L
    }
}
