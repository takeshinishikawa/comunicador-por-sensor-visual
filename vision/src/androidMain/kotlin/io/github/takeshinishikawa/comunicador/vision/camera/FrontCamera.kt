package io.github.takeshinishikawa.comunicador.vision.camera

import android.content.Context
import android.util.Size
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import java.util.concurrent.Executor

/**
 * Câmera frontal com CameraX (TK-024): pré-visualização + `ImageAnalysis` com `STRATEGY_KEEP_ONLY_LATEST`, RGBA_8888,
 * resolução de [PipelineConfig] (ou a mais próxima). Segue o ciclo de vida de [lifecycleOwner] (STARTED ↔ STOPPED).
 *
 * Nada é gravado: o analisador recebe o quadro, converte em RAM e fecha na hora. A resolução só muda ao chamar
 * [start] de novo com outro [PipelineConfig] (nunca sozinha durante a sessão).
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
    private var stopped = false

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

    /** Liga câmera e análise. [onError] recebe falhas de abertura (sem câmera frontal, câmera ocupada...). */
    fun start(config: PipelineConfig, analyzer: ImageAnalysis.Analyzer, onError: (Throwable) -> Unit) {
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
                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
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
                    .build()
                previewUseCase.setSurfaceProvider((previewView as PreviewView).surfaceProvider)

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    previewUseCase,
                    imageAnalysis,
                )
                provider = cameraProvider
                analysis = imageAnalysis
                preview = previewUseCase
            } catch (e: Exception) {
                onError(e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Desliga câmera e análise (idempotente). */
    fun stop() {
        stopped = true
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
}
