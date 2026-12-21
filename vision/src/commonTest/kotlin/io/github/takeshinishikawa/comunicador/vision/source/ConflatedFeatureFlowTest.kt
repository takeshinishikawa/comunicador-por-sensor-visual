package io.github.takeshinishikawa.comunicador.vision.source

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ConflatedFeatureFlowTest {
    @Test
    fun fastProducerSlowConsumerOnlySeesLatestAndNeverQueues() = runTest {
        var sinkRef: FeatureSink? = null
        var stopped = false
        val flow = conflatedFeatureFlow { sink ->
            sinkRef = sink
            val stop: () -> Unit = { stopped = true }
            stop
        }
        val received = mutableListOf<Long>()
        val ready = CompletableDeferred<Unit>()
        val job = launch {
            flow.collect {
                received += it.tsNanos
                if (it.tsNanos == 0L) ready.complete(Unit)
                delay(100) // coletor lento
            }
        }
        testScheduler.advanceUntilIdle() // coleta começou
        val sink = sinkRef!!
        sink.emit(FaceFeatures.noFace(0))
        ready.await()
        // Produtor dispara 1.000 quadros enquanto o coletor está ocupado com o 1º.
        for (i in 1L..1_000L) sink.emit(FaceFeatures.noFace(i))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(0L, 1_000L), received)
        job.cancel()
        testScheduler.advanceUntilIdle()
        assertTrue(stopped, "cancelar a coleta desliga a fonte")
    }

    @Test
    fun failureEndsFlowWithFeatureSourceException() = runTest {
        val flow = conflatedFeatureFlow { sink ->
            sink.fail(EventCode.CAMERA_ERROR)
            val stop: () -> Unit = {}
            stop
        }
        val e = assertFailsWith<FeatureSourceException> { flow.first() }
        assertEquals(EventCode.CAMERA_ERROR, e.code)
    }

    @Test
    fun emitsInOrderWhenConsumerKeepsUp() = runTest {
        val flow = conflatedFeatureFlow { sink ->
            launch {
                for (i in 1L..3L) {
                    sink.emit(FaceFeatures.noFace(i))
                    delay(10)
                }
            }
            val stop: () -> Unit = {}
            stop
        }
        assertEquals(listOf(1L, 2L, 3L), flow.take(3).toList().map { it.tsNanos })
    }
}
