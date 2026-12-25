package io.github.takeshinishikawa.comunicador.vision.prova

import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Só na branch descartável: roda o Landmarker real numa imagem fixa e grava os números em files/prova.txt. */
class ProvaActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread { run() }.start() // exceção não tratada de propósito: derruba o processo
    }

    private fun options(mode: RunningMode) = FaceLandmarker.FaceLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
        .setRunningMode(mode).setNumFaces(1).setOutputFaceBlendshapes(true).setOutputFacialTransformationMatrixes(true)

    private fun run() {
        val bmp = checkNotNull(BitmapFactory.decodeFile(File(filesDir, "portrait.jpg").path))
        val out = StringBuilder()
        Log.i("PROVA", "criando IMAGE")
        FaceLandmarker.createFromOptions(this, options(RunningMode.IMAGE).build()).use { lm ->
            repeat(5) { dump(out, "IMAGE$it", lm.detect(BitmapImageBuilder(bmp).build())) }
        }
        Log.i("PROVA", "criando LIVE_STREAM")
        val queue = LinkedBlockingQueue<FaceLandmarkerResult>()
        val live = options(RunningMode.LIVE_STREAM).setResultListener { r, _ -> queue.put(r) }
            .setErrorListener { e -> throw e }.build()
        FaceLandmarker.createFromOptions(this, live).use { lm ->
            for (i in 1..60) {
                lm.detectAsync(BitmapImageBuilder(bmp).build(), i * 33L)
                dump(out, "LIVE$i", checkNotNull(queue.poll(20, TimeUnit.SECONDS)) { "sem resultado $i" })
            }
        }
        File(filesDir, "prova.txt").writeText(out.toString())
        Log.i("PROVA", "FIM ${out.lines().size} linhas")
    }

    private fun dump(out: StringBuilder, tag: String, r: FaceLandmarkerResult) {
        out.append("$tag faces ${r.faceLandmarks().size}\n")
        r.faceLandmarks().forEach { f -> f.forEachIndexed { i, p -> out.append("$tag lm$i ${p.x()} ${p.y()} ${p.z()}\n") } }
        r.faceBlendshapes().ifPresent { b -> b.forEach { f -> f.forEach { c -> out.append("$tag bs_${c.categoryName()} ${c.score()}\n") } } }
        r.facialTransformationMatrixes().ifPresent { m -> m.forEach { out.append("$tag mat ${it.joinToString(" ")}\n") } }
    }
}
