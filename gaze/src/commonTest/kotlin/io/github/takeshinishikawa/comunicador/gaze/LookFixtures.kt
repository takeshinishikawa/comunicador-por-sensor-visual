package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.PI
import kotlin.math.tan
import kotlin.random.Random

/** Geometria exata para a conta do teste do olhar: íris linear na tela em cm e na cabeça ([headH]/[headV] por radiano de `H − K`). */
internal class ExactEye(val headH: Float = -0.2f, val headV: Float = -0.15f, val distance: Float = 45f) {
    val perCmH = 0.009f
    val perCmV = -0.007f

    /** Quem está em [yaw]/[pitch] (graus de `H`) e com o rosto em [faceX]/[faceY] olha [xCm], [yCm]. */
    fun iris(xCm: Float, yCm: Float, yaw: Float, pitch: Float, faceX: Float, faceY: Float): Pair<Float, Float> {
        val (h, v) = headMinusCamera(yaw, pitch, faceX, faceY)
        return 0.01f + perCmH * xCm + headH * h to 0.05f + perCmV * yCm + headV * v
    }

    fun sample(
        t: GridTarget, yaw: Float = 0f, pitch: Float = 0f, faceX: Float = 0f, faceY: Float = 0f, pose: Boolean = true,
        missXCm: Float = 0f, missYCm: Float = 0f, z: Float = distance,
    ): GridPointSample {
        val (h, v) = iris(PHONE_PORTRAIT.xCm(t.xFrac) + missXCm, PHONE_PORTRAIT.yCm(t.yFrac) + missYCm, yaw, pitch, faceX, faceY)
        return GridPointSample(
            t, floatArrayOf(h, v, Float.NaN, Float.NaN), 30,
            pose = if (pose) NeutralPose(yaw, pitch, z, faceX, faceY) else null, irisMadH = 0.0045f, irisMadV = 0.0035f,
        )
    }

    fun frame(i: Int, yaw: Float, pitch: Float, faceX: Float, faceY: Float, shift: Float = 0f): FaceFeatures {
        val (h, v) = iris(PHONE_PORTRAIT.xCm(0.5f), PHONE_PORTRAIT.yCm(0.5f), yaw, pitch, faceX, faceY)
        return face(i * FRAME_NANOS_30FPS, irisX = h + shift, irisY = v + shift).copy(headYaw = yaw, headPitch = pitch, faceX = faceX, faceY = faceY, headZ = distance)
    }

    /** 8 s: metade andando para os lados, metade para cima e para baixo. [shift] = centro deslocado nesses quadros. */
    fun motion(
        horizontal: Float = 0.12f, vertical: Float = 0.12f, shift: Float = 0f, frames: Int = 240, minMillis: Long = 0L,
    ): HeadMotion = HeadMotion(config = HeadMotion.Config(minMillis = minMillis)).also { m ->
        for (i in 0 until frames) {
            val swing = triangle(i / 60f)
            val sideways = i < frames / 2
            m.onFrame(frame(i, 1f, -2f, if (sideways) horizontal * swing else 0f, if (sideways) 0f else vertical * swing, shift))
        }
    }

    companion object {
        /** `H − K` escrito aqui de novo, a partir do KDoc de [FaceFeatures], para não testar a fórmula com ela mesma. */
        fun headMinusCamera(yaw: Float, pitch: Float, faceX: Float, faceY: Float): Pair<Float, Float> {
            fun cameraAngle(face: Float) = kotlin.math.atan(-face * 2 * tan(31.5 * PI / 180)) // rosto à direita: câmera à esquerda
            return (yaw * PI / 180 - cameraAngle(faceX)).toFloat() to (pitch * PI / 180 - cameraAngle(faceY)).toFloat()
        }

        /** Vai e volta entre −1 e 1, período 1. */
        fun triangle(t: Float): Float = (t - t.toInt()).let { if (it < 0.25f) 4 * it else if (it < 0.75f) 2 - 4 * it else 4 * it - 4 }
    }
}

/** Os 24 alvos parados: 12 células da 3×4 e os 6 centros da 2×3 duas vezes. */
internal fun stillTargets(seed: Int = 1): List<GridTarget> {
    val areas = (0 until LookTrial.AREAS.count).map(LookTrial.AREAS::target)
    return (GRID_3X4_CENTERS + areas + areas).shuffled(Random(seed))
}
