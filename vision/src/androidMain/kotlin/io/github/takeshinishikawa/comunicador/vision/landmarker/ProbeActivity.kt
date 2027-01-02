package io.github.takeshinishikawa.comunicador.vision.landmarker

import android.app.Activity
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.core.port.Clock
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/** Só na branch de prova: a peça real do olhar, com quadros em branco no lugar da câmera. */
public class ProbeActivity : Activity() {
    private inline fun <reified T> fake(crossinline f: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> f(m.name) } as T

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread {
            try {
                val clock = Clock { SystemClock.elapsedRealtimeNanos() }
                val results = AtomicInteger(); val events = AtomicInteger()
                lateinit var engine: FaceLandmarkerEngine
                engine = FaceLandmarkerEngine(this, PipelineConfig(640, 480, 30, InferenceDelegate.CPU, 2, true), clock,
                    { _, token, _ -> results.incrementAndGet(); engine.release(token) }, { events.incrementAndGet() })
                Log.i("SONDA", "criado")
                val info = fake<ImageInfo> { when (it) { "getTimestamp" -> SystemClock.elapsedRealtimeNanos(); "getRotationDegrees" -> 0; else -> null } }
                val px = ByteBuffer.allocateDirect(640 * 480 * 4); while (px.hasRemaining()) px.put(127)
                val plane = fake<ImageProxy.PlaneProxy> { when (it) { "getRowStride" -> 640 * 4; "getPixelStride" -> 4; else -> px.also { b -> b.rewind() } } }
                val image = fake<ImageProxy> { when (it) { "getWidth" -> 640; "getHeight" -> 480; "getImageInfo" -> info; "getPlanes" -> arrayOf(plane); "getFormat" -> PixelFormat.RGBA_8888; else -> null } }
                repeat(30) { engine.submit(image); Thread.sleep(200) }
                Log.i("SONDA", "fim quadros_respondidos=${results.get()} avisos=${events.get()} erros=${engine.errors.get()}")
                engine.close()
            } catch (e: Throwable) { Log.e("SONDA", "falhou $e") }
        }.start()
    }
}
