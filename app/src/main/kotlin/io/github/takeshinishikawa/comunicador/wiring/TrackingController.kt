package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.FeatureSource
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** O que a câmera está entregando agora. */
enum class Tracking { OFF, STARTING, NO_PERMISSION, CAMERA_ERROR, NO_FRAMES, NO_FACE, READY }

/**
 * Liga [source] só com o app à frente e com permissão, e a religa sozinha quando ela falha ou para (TK-078/079).
 *
 * **Uma coleta só**, que atravessa trocas de tela e giros: é ela que mantém um único Landmarker. Só segundo plano, falta de
 * permissão, falha ou câmera parada a encerram, e a próxima espera a anterior acabar. As novas tentativas se espaçam até
 * [MAX_WAIT_MILLIS] e voltam ao começo no primeiro quadro.
 *
 * Tudo, inclusive [onFrame], na thread de [scope].
 *
 * @param cameraFailing a câmera diz que está em erro (ex.: em uso por outro app) sem ter encerrado o fluxo.
 */
class TrackingController(
    private val source: FeatureSource,
    private val cameraFailing: () -> Boolean,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val log: SafeLog,
    private val onFrame: (FaceFeatures) -> Unit,
) {
    private var foreground = false
    private var permitted = false
    private var job: Job? = null

    /** Quem coleta segura até terminar de desligar: nunca há duas coletas. */
    private val one = Mutex()
    private var openedAt = 0L
    private var attemptAt = 0L
    private var lastFrameAt: Long? = null
    private var lastFaceAt: Long? = null
    /** Falhou e ainda não voltou a mandar quadro. */
    private var failed = false

    /** Entre uma falha e a próxima tentativa: não há câmera ligada para vigiar. */
    private var waiting = false
    private var stallMillis = FIRST_STALL_MILLIS

    fun onForeground(visible: Boolean) {
        foreground = visible
        update()
    }

    fun onPermission(granted: Boolean) {
        permitted = granted
        update()
    }

    fun status(): Tracking {
        val now = clock.nowNanos()
        val frame = lastFrameAt
        val face = lastFaceAt
        return when {
            !foreground -> Tracking.OFF
            !permitted -> Tracking.NO_PERMISSION
            failed || cameraFailing() -> Tracking.CAMERA_ERROR
            frame == null -> if (millis(openedAt, now) < OPENING_MILLIS) Tracking.STARTING else Tracking.NO_FRAMES
            millis(frame, now) >= NO_FRAMES_MILLIS -> Tracking.NO_FRAMES
            // Até o último quadro, e não até agora: câmera engasgada não é rosto ausente.
            millis(face ?: openedAt, frame) >= NO_FACE_MILLIS -> Tracking.NO_FACE
            else -> Tracking.READY
        }
    }

    /** Religa uma câmera que ficou muda sem dizer que falhou, inclusive a que religou depois de uma falha. Chame a cada ~100–250 ms. */
    fun onTick() {
        if (job == null || waiting) return
        val now = clock.nowNanos()
        if (millis(maxOf(lastFrameAt ?: attemptAt, attemptAt), now) < stallMillis) return
        stallMillis = (stallMillis * 2).coerceAtMost(MAX_WAIT_MILLIS)
        collect()
    }

    private fun update() {
        val run = foreground && permitted
        if (run == (job?.isActive == true)) return
        if (run) {
            openedAt = clock.nowNanos()
            lastFrameAt = null
            lastFaceAt = null
            failed = false
            stallMillis = FIRST_STALL_MILLIS
            collect()
        } else {
            job?.cancel()
            job = null
        }
    }

    private fun collect() {
        job?.cancel()
        attemptAt = clock.nowNanos()
        job = scope.launch { one.withLock { collectForever() } }
    }

    private suspend fun collectForever() {
        var wait = FIRST_RETRY_MILLIS
        while (true) {
            attemptAt = clock.nowNanos()
            waiting = false
            var code = EventCode.CAMERA_ERROR
            var delivered = false
            try {
                source.features.collect {
                    delivered = true
                    frame(it)
                }
            } catch (e: Throwable) { // também erro de biblioteca nativa: sem câmera o app segue por toque
                currentCoroutineContext().ensureActive()
                if (e is FeatureSourceException) code = e.code
            }
            failed = true
            waiting = true
            log.event(code)
            if (delivered) wait = FIRST_RETRY_MILLIS
            delay(wait)
            wait = (wait * 2).coerceAtMost(MAX_WAIT_MILLIS)
        }
    }

    private fun frame(features: FaceFeatures) {
        val now = clock.nowNanos()
        lastFrameAt = now
        if (features.facePresent) lastFaceAt = now
        failed = false
        stallMillis = FIRST_STALL_MILLIS
        try {
            onFrame(features)
        } catch (e: Exception) {
            log.event(EventCode.APP_ERROR) // um quadro perdido não desliga a câmera
        }
    }

    private fun millis(from: Long, to: Long): Long = (to - from) / 1_000_000L

    companion object {
        const val NO_FRAMES_MILLIS: Long = 3_000L
        const val NO_FACE_MILLIS: Long = 1_000L

        /** Antes do primeiro quadro: carregar o modelo e abrir a câmera pode passar de 3 s em aparelho lento. */
        const val OPENING_MILLIS: Long = 8_000L
        const val FIRST_RETRY_MILLIS: Long = 1_000L
        const val FIRST_STALL_MILLIS: Long = 10_000L
        const val MAX_WAIT_MILLIS: Long = 30_000L
    }
}
