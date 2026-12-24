package io.github.takeshinishikawa.comunicador.vision.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.vision.CameraStatus
import java.util.concurrent.Executor

/**
 * Câmera frontal com CameraX (TK-024): pré-visualização + `ImageAnalysis` com `STRATEGY_KEEP_ONLY_LATEST`, RGBA_8888,
 * resolução de [PipelineConfig] (ou a mais próxima). Segue o ciclo de vida de [lifecycleOwner] (STARTED ↔ STOPPED).
 *
 * Nada é gravado: o analisador recebe o quadro, converte em RAM e fecha na hora. A resolução só muda ao chamar
 * [start] de novo com outro [PipelineConfig] (nunca sozinha durante a sessão).
 *
 * Rotação: `setTargetRotation` explícito com a rotação do display atual em [start] (análise e pré-visualização), e
 * atualizado por `DisplayListener` enquanto ligada (pega também 90° ↔ 270°, que não recria a Activity). Assim a
 * rotação do quadro analisado (`rotationDegrees`) acompanha a tela em retrato e paisagem.
 *
 * Threads: [start], [stop] e [previewView] só na thread principal; o analisador roda em [analysisExecutor].
 */
internal class FrontCamera(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val analysisExecutor: Executor,
) {
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var preview: Preview? = null
    private var stateSource: CameraInfo? = null
    private var stateObserver: Observer<CameraState>? = null
    private var stopped = false
    private val displayManager: DisplayManager? = context.getSystemService(DisplayManager::class.java)
    private var displayListener: DisplayManager.DisplayListener? = null

    /** Cada [start] ganha uma geração: um ouvinte de um [start] anterior (troca de modo rápida) não liga nada. */
    private var generation = 0

    /** Pré-visualização (só exibição na tela; nunca gravada). */
    val previewView: View by lazy(LazyThreadSafetyMode.NONE) {
        PreviewView(context).apply {
            // TextureView: convive bem com o overlay do Compose por cima.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    /**
     * Liga câmera e análise. [onError] recebe falhas ao ligar (sem câmera frontal, falha de bind). [onStatus] recebe o
     * `CameraState` do CameraX traduzido em [CameraStatus] (em uso por outro app, desativada, erro...), na thread
     * principal, até [stop]. [onTimestampSource] diz, ao ligar, se a câmera declara carimbos em `elapsedRealtime`.
     */
    fun start(
        config: PipelineConfig,
        analyzer: ImageAnalysis.Analyzer,
        onError: (Throwable) -> Unit,
        onStatus: (CameraStatus) -> Unit,
        onTimestampSource: (declaresRealtime: Boolean) -> Unit,
    ) {
        stopped = false
        val myGeneration = ++generation
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (stopped || myGeneration != generation) return@addListener
            try {
                val cameraProvider = future.get()
                if (!cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    onError(IllegalStateException("no front camera"))
                    return@addListener
                }
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(config.width, config.height),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()
                val rotation = currentDisplayRotation()
                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                imageAnalysis.setAnalyzer(analysisExecutor, analyzer)
                val previewUseCase = Preview.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                            .build(),
                    )
                    .setTargetRotation(rotation)
                    .build()
                previewUseCase.setSurfaceProvider((previewView as PreviewView).surfaceProvider)

                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    previewUseCase,
                    imageAnalysis,
                )
                onTimestampSource(declaresRealtimeTimestamps(camera.cameraInfo))
                removeStateObserver()
                val observer = Observer<CameraState> { state -> onStatus(statusOf(state)) }
                camera.cameraInfo.cameraState.observeForever(observer)
                stateSource = camera.cameraInfo
                stateObserver = observer
                provider = cameraProvider
                analysis = imageAnalysis
                preview = previewUseCase
                listenToDisplayRotation()
            } catch (e: Exception) {
                onError(e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** `SENSOR_INFO_TIMESTAMP_SOURCE == REALTIME`; `false` = desconhecida ou não lida (vale a base plausível). */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun declaresRealtimeTimestamps(info: CameraInfo): Boolean = runCatching {
        Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    }.getOrDefault(false)

    /** Desliga câmera e análise (idempotente). */
    fun stop() {
        stopped = true
        removeStateObserver()
        removeDisplayListener()
        analysis?.clearAnalyzer()
        val p = provider
        val a = analysis
        val pv = preview
        if (p != null) {
            if (a != null && pv != null) p.unbind(a, pv) else p.unbindAll()
        }
        provider = null
        analysis = null
        preview = null
    }

    /** Rotação do display da pré-visualização (ou do display padrão, se ainda não anexada), em `Surface.ROTATION_*`. */
    private fun currentDisplayRotation(): Int =
        previewView.display?.rotation
            ?: displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            ?: Surface.ROTATION_0

    private fun listenToDisplayRotation() {
        removeDisplayListener()
        val manager = displayManager ?: return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val ownId = previewView.display?.displayId ?: Display.DEFAULT_DISPLAY
                if (displayId != ownId) return
                val rotation = currentDisplayRotation()
                analysis?.setTargetRotation(rotation)
                preview?.setTargetRotation(rotation)
            }
        }
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        displayListener = listener
    }

    private fun removeDisplayListener() {
        displayListener?.let { displayManager?.unregisterDisplayListener(it) }
        displayListener = null
    }

    private fun removeStateObserver() {
        val observer = stateObserver
        if (observer != null) stateSource?.cameraState?.removeObserver(observer)
        stateSource = null
        stateObserver = null
    }

    private fun statusOf(state: CameraState): CameraStatus {
        val error = state.error
        if (error != null) {
            return when (error.code) {
                CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraStatus.IN_USE
                CameraState.ERROR_CAMERA_DISABLED, CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> CameraStatus.DISABLED
                else -> CameraStatus.ERROR
            }
        }
        return when (state.type) {
            CameraState.Type.PENDING_OPEN -> CameraStatus.WAITING
            CameraState.Type.OPENING -> CameraStatus.OPENING
            CameraState.Type.OPEN -> CameraStatus.OPEN
            else -> CameraStatus.CLOSED
        }
    }
}
