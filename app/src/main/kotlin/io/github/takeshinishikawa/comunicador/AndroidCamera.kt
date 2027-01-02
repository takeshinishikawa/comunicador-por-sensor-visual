package io.github.takeshinishikawa.comunicador

import android.content.Context
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.PerfState
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource
import io.github.takeshinishikawa.comunicador.wiring.CameraPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlin.coroutines.CoroutineContext

/**
 * A câmera do processo inteiro: uma [CameraFeatureSource], criada na primeira coleta (já com permissão). Use na thread
 * principal.
 */
class AndroidCamera(private val context: Context, private val clock: Clock) : CameraPort {
    /** À frente ou não: a câmera não depende de qual Activity está aberta, só de haver uma visível. */
    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private var source: CameraFeatureSource? = null
    private val shownPreview = MutableStateFlow<View?>(null)

    /**
     * Precisa estar na tela, mesmo coberta: o CameraX só entrega quadros depois que a pré-visualização tem onde desenhar.
     * `null` antes da primeira coleta.
     */
    val preview: StateFlow<View?> = shownPreview.asStateFlow()

    /** A falha que o pipeline de visão deixou escapar nesta coleta. */
    @Volatile private var escaped = CompletableDeferred<EventCode>()

    fun onVisible(isVisible: Boolean) {
        owner.registry.currentState = if (isVisible) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    }

    override val features: Flow<FaceFeatures> = flow {
        val failure = CompletableDeferred<EventCode>().also { escaped = it }
        val camera = source ?: create().also {
            source = it
            shownPreview.value = it.previewView
        }
        emitAll(merge(camera.features, flow { throw FeatureSourceException(failure.await()) }).conflate())
    }

    override val frameSize: Pair<Int, Int>?
        get() = source?.stats?.value?.takeIf { it.frameWidth > 0 && it.frameHeight > 0 }?.let { it.frameWidth to it.frameHeight }

    override val isFailing: Boolean get() = source?.cameraStatus?.value?.isError == true

    override val perf: PerfState? get() = source?.perf?.value

    private fun create() = CameraFeatureSource(
        context = context,
        lifecycleOwner = owner,
        clock = clock,
        pipelineDispatcher = ContainedDispatcher(Dispatchers.Default.limitedParallelism(1)) {
            escaped.complete(EventCode.LANDMARKER_ERROR)
        },
    )
}

/**
 * [inner] sem deixar uma tarefa que lança derrubar o processo. O pipeline de `:vision` agenda tarefas soltas, e a biblioteca
 * nativa do MediaPipe pode falhar com `Error` (ex.: não carregar neste aparelho), que ele não trata.
 */
internal class ContainedDispatcher(
    private val inner: CoroutineDispatcher,
    private val onFailure: () -> Unit,
) : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = inner.dispatch(
        context,
        Runnable {
            try {
                block.run()
            } catch (e: Throwable) {
                onFailure()
            }
        },
    )
}
