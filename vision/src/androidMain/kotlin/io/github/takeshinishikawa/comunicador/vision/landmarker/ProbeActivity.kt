package io.github.takeshinishikawa.comunicador.vision.landmarker

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import io.github.takeshinishikawa.comunicador.core.model.InferenceDelegate
import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.core.port.Clock
import java.util.concurrent.atomic.AtomicInteger

/** Só na branch de prova: a peça real do olhar, com quadros em branco no lugar da câmera. */
public class ProbeActivity : Activity() {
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
                engine.close()
                val lm = com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.createFromOptions(this,
                    com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.FaceLandmarkerOptions.builder()
                        .setBaseOptions(com.google.mediapipe.tasks.core.BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                        .setRunningMode(com.google.mediapipe.tasks.vision.core.RunningMode.IMAGE).setOutputFaceBlendshapes(true).build())
                val bmp = android.graphics.Bitmap.createBitmap(640, 480, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(-0x777778) }
                var faces = 0
                repeat(20) { faces += lm.detect(com.google.mediapipe.framework.image.BitmapImageBuilder(bmp).build()).faceLandmarks().size }
                Log.i("SONDA", "fim quadros_respondidos=20 avisos=${events.get()} erros=0 rostos=$faces")
                lm.close()
            } catch (e: Throwable) { Log.e("SONDA", "falhou $e") }
        }.start()
    }
}
