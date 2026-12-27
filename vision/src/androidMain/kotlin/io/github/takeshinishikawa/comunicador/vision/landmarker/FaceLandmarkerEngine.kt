package io.github.takeshinishikawa.comunicador.vision.landmarker

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.vision.camera.FrameGate
import io.github.takeshinishikawa.comunicador.vision.landmarks.Blendshape
import io.github.takeshinishikawa.comunicador.vision.landmarks.LandmarkFrame
import io.github.takeshinishikawa.comunicador.vision.perf.SensorTimeBase
import io.github.takeshinishikawa.comunicador.vision.perf.sensorLagNanos
import io.github.takeshinishikawa.comunicador.vision.perf.sensorTimeBaseOf
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * MediaPipe Face Landmarker em `LIVE_STREAM`, 1 rosto, blendshapes conforme [PipelineConfig] e matriz de pose (TK-025).
 * Escrito para este projeto (sem código copiado do Project Gameface).
 *
 * Fluxo: [submit] (thread de análise) admite o quadro pelo [FrameGate] (1 em voo), copia os pixels RGBA para um
 * `Bitmap` reaproveitado, chama `detectAsync` com a rotação do quadro e retorna — o chamador fecha o `ImageProxy` na
 * hora. O ouvinte do MediaPipe descarta resultado fora de ordem, copia landmarks/blendshapes/matriz para o
 * [LandmarkFrame] (buffers reaproveitados) e chama [onResult]; o quadro continua "em voo" até o chamador chamar
 * [release] depois de extrair as características, para ninguém sobrescrever o [LandmarkFrame] no meio da leitura.
 *
 * Modelo: asset `face_landmarker.task`, colocado no APK pela tarefa Gradle do app (nunca baixado pelo app).
 * Delegado: CPU por padrão; GPU só se pedido, com *fallback* explícito para CPU se a criação falhar.
 *
 * Construir **fora da thread principal** (o construtor chama `createFromOptions`, que carrega o modelo): o
 * [io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource] constrói no executor do pipeline, depois de fechar
 * o Landmarker anterior.
 */
internal class FaceLandmarkerEngine(
    context: Context,
    config: PipelineConfig,
    private val clock: Clock,
    private val onResult: (frame: LandmarkFrame, token: Long, timing: FrameTiming) -> Unit,
    private val onError: (EventCode) -> Unit,
) {
    val gate: FrameGate = FrameGate(config.targetFps)

    /** Delegado efetivamente em uso (pode ser CPU mesmo com GPU pedido). */
    val delegate: InferenceDelegate

    private val frame = LandmarkFrame()
    private val landmarker: FaceLandmarker

    // Estado do quadro em voo (escrito na análise, lido no ouvinte).
    @Volatile private var inFlightToken: Long = FrameGate.NONE
    @Volatile private var inFlightSubmitNanos: Long = 0L
    @Volatile private var inFlightFrameNanos: Long = 0L
    // Tamanho do quadro de ENTRADA (não girado): o MediaPipe devolve os landmarks nesse sistema, mesmo com rotação em
    // ImageProcessingOptions ("All returned coordinates are in the unrotated and uncropped input image coordinates
    // system", face_landmarker_graph.cc).
    @Volatile private var inputWidth: Int = 0
    @Volatile private var inputHeight: Int = 0
    @Volatile private var inFlightRotation: Int = 0
    @Volatile private var inFlightCameraNanos: Long = -1L
    /** A câmera ligada declara `SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME` (posto por quem a liga). */
    @Volatile var sensorDeclaresRealtime: Boolean = false

    @Volatile private var inFlightTimeBase: SensorTimeBase = SensorTimeBase.UNKNOWN

    // Só no ouvinte do MediaPipe (1 quadro em voo: o consumidor lê antes de liberar o próximo).
    private val timing = FrameTiming()

    // Só na thread de análise.
    private var bitmap: Bitmap? = null
    private var packed: ByteBuffer? = null
    private val rotationOptions = arrayOfNulls<ImageProcessingOptions>(4)

    // Só no ouvinte do MediaPipe.
    private var blendshapeIndex: IntArray? = null

    val errors: AtomicLong = AtomicLong(0)
    val bitmapFallbacks: AtomicLong = AtomicLong(0)

    /** Último tamanho e rotação de quadro vistos (para o laboratório). */
    @Volatile var lastFrameWidth: Int = 0
        private set
    @Volatile var lastFrameHeight: Int = 0
        private set
    @Volatile var lastRotationDegrees: Int = 0
        private set

    init {
        val wantGpu = config.delegate == InferenceDelegate.GPU
        var created: FaceLandmarker? = null
        var used = InferenceDelegate.CPU
        if (wantGpu) {
            created = runCatching { create(context, config, Delegate.GPU) }.getOrNull()
            if (created != null) used = InferenceDelegate.GPU else onError(EventCode.LANDMARKER_GPU_FALLBACK)
        }
        landmarker = created ?: create(context, config, Delegate.CPU)
        delegate = used
    }

    private fun create(context: Context, config: PipelineConfig, delegate: Delegate): FaceLandmarker {
        // config.cpuThreads não é aplicado: o MediaPipe Tasks (Android) não expõe o número de threads da inferência.
        val base = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET)
            .setDelegate(delegate)
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(MIN_CONFIDENCE)
            .setMinFacePresenceConfidence(MIN_CONFIDENCE)
            .setMinTrackingConfidence(MIN_CONFIDENCE)
            .setOutputFaceBlendshapes(config.blendshapesEnabled)
            .setOutputFacialTransformationMatrixes(true)
            .setResultListener { result: FaceLandmarkerResult, _ -> handleResult(result) }
            .setErrorListener { _ -> handleError() }
            .build()
        return FaceLandmarker.createFromOptions(context, options)
    }

    /**
     * Envia o quadro ao Landmarker se o porteiro deixar. **Não** fecha [image]: o chamador fecha logo depois (o
     * pixel já foi copiado). Chamar só na thread de análise.
     */
    fun submit(image: ImageProxy) {
        val nowNanos = clock.nowNanos()
        lastFrameWidth = image.width
        lastFrameHeight = image.height
        val rotation = image.imageInfo.rotationDegrees
        lastRotationDegrees = rotation
        val token = gate.tryAcquire(nowNanos / NANOS_PER_MILLI)
        if (token == FrameGate.NONE) return
        try {
            // Atraso do sensor até aqui (etapa "câmera", TK-045). O carimbo do CameraX pode estar em elapsedRealtime ou
            // em uptime conforme o aparelho: usa a base declarada pela câmera ou, sem declaração, a plausível.
            val sensorNanos = image.imageInfo.timestamp
            val realtimeNow = SystemClock.elapsedRealtimeNanos()
            val uptimeNow = SystemClock.uptimeMillis() * NANOS_PER_MILLI
            val base = sensorTimeBaseOf(sensorNanos, realtimeNow, uptimeNow, declaredRealtime = sensorDeclaresRealtime)
            inFlightTimeBase = base
            inFlightCameraNanos = sensorLagNanos(sensorNanos, realtimeNow, uptimeNow, base)
            val bmp = toBitmap(image)
            inputWidth = bmp.width
            inputHeight = bmp.height
            inFlightRotation = rotation
            inFlightFrameNanos = nowNanos
            inFlightToken = token
            inFlightSubmitNanos = clock.nowNanos()
            landmarker.detectAsync(BitmapImageBuilder(bmp).build(), optionsFor(rotation), token)
        } catch (e: RuntimeException) {
            errors.incrementAndGet()
            gate.release(token)
            onError(EventCode.LANDMARKER_ERROR)
        }
    }

    /** Libera o quadro [token] (depois de extrair as características do [LandmarkFrame]). */
    fun release(token: Long) {
        gate.release(token)
    }

    fun close() {
        runCatching { landmarker.close() }
        bitmap = null
        packed = null
    }

    private fun optionsFor(rotation: Int): ImageProcessingOptions {
        val i = ((rotation / 90) % 4 + 4) % 4
        return rotationOptions[i] ?: ImageProcessingOptions.builder().setRotationDegrees(i * 90).build()
            .also { rotationOptions[i] = it }
    }

    /** RGBA_8888 → `Bitmap` reaproveitado, sem alocar por quadro (exceto no caminho de exceção `toBitmap`). */
    private fun toBitmap(image: ImageProxy): Bitmap {
        val w = image.width
        val h = image.height
        val plane = image.planes[0]
        if (plane.pixelStride != 4) {
            bitmapFallbacks.incrementAndGet()
            return image.toBitmap()
        }
        var bmp = bitmap
        if (bmp == null || bmp.width != w || bmp.height != h) {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap = bmp
        }
        val src = plane.buffer
        val rowBytes = w * 4
        if (plane.rowStride == rowBytes) {
            src.rewind()
            bmp.copyPixelsFromBuffer(src)
        } else {
            val dst = packed?.takeIf { it.capacity() == rowBytes * h }
                ?: ByteBuffer.allocateDirect(rowBytes * h).also { packed = it }
            dst.clear()
            for (row in 0 until h) {
                val start = row * plane.rowStride
                src.limit(minOf(start + rowBytes, src.capacity()))
                src.position(start)
                dst.put(src)
            }
            src.clear()
            dst.flip()
            bmp.copyPixelsFromBuffer(dst)
        }
        return bmp
    }

    private fun handleResult(result: FaceLandmarkerResult) {
        val token = result.timestampMs()
        if (token != inFlightToken || !gate.acceptResult(token)) {
            // Fora de ordem ou de um quadro já liberado por prazo: descarta.
            gate.release(token)
            return
        }
        val inferenceNanos = clock.nowNanos() - inFlightSubmitNanos
        val ts = inFlightFrameNanos
        timing.cameraNanos = inFlightCameraNanos
        timing.conversionNanos = inFlightSubmitNanos - inFlightFrameNanos
        timing.inferenceNanos = inferenceNanos
        timing.sensorTimeBase = inFlightTimeBase
        // Também sem rosto: a gravação do Teste do olhar registra o tamanho e a rotação de todo quadro.
        frame.imageWidth = inputWidth
        frame.imageHeight = inputHeight
        frame.rotationDegrees = inFlightRotation
        val faces = result.faceLandmarks()
        if (faces.isEmpty()) {
            frame.setNoFace(ts)
        } else {
            val landmarks = faces[0]
            val n = minOf(landmarks.size, frame.xs.size)
            for (i in 0 until n) {
                val lm = landmarks[i]
                frame.xs[i] = lm.x()
                frame.ys[i] = lm.y()
                frame.zs[i] = lm.z()
            }
            frame.count = n
            frame.tsNanos = ts
            frame.facePresent = true
            copyBlendshapes(result)
            copyMatrix(result)
        }
        onResult(frame, token, timing)
    }

    private fun copyBlendshapes(result: FaceLandmarkerResult) {
        frame.hasBlendshapes = false
        val all = result.faceBlendshapes()
        if (!all.isPresent || all.get().isEmpty()) return
        val categories = all.get()[0]
        val index = blendshapeIndex ?: IntArray(Blendshape.entries.size) { k ->
            val name = Blendshape.entries[k].mediaPipeName
            categories.indexOfFirst { it.categoryName() == name }
        }.also { blendshapeIndex = it }
        for (k in index.indices) {
            val i = index[k]
            if (i < 0 || i >= categories.size) return
            frame.blendshapes[k] = categories[i].score()
        }
        frame.hasBlendshapes = true
    }

    private fun copyMatrix(result: FaceLandmarkerResult) {
        frame.hasMatrix = false
        val all = result.facialTransformationMatrixes()
        if (!all.isPresent || all.get().isEmpty()) return
        val m = all.get()[0]
        if (m.size < 16) return
        m.copyInto(frame.matrix, 0, 0, 16)
        frame.hasMatrix = true
    }

    private fun handleError() {
        errors.incrementAndGet()
        gate.release(inFlightToken)
        onError(EventCode.LANDMARKER_ERROR)
    }

    /**
     * Tempos por etapa do quadro entregue em [onResult] (ns; `cameraNanos` -1 sem base plausível do carimbo do sensor).
     * Objeto reaproveitado: leia antes de [release].
     */
    class FrameTiming {
        var cameraNanos: Long = -1L
        var conversionNanos: Long = 0L
        var inferenceNanos: Long = 0L
        var sensorTimeBase: SensorTimeBase = SensorTimeBase.UNKNOWN
    }

    companion object {
        /** Nome do asset no APK (o app o coloca por tarefa Gradle com SHA-256 conferido). */
        const val MODEL_ASSET: String = "face_landmarker.task"
        private const val MIN_CONFIDENCE: Float = 0.5f
        private const val NANOS_PER_MILLI: Long = 1_000_000L
    }
}
