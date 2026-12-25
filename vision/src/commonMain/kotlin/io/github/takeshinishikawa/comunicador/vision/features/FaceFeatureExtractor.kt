package io.github.takeshinishikawa.comunicador.vision.features

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.vision.landmarks.Blendshape
import io.github.takeshinishikawa.comunicador.vision.landmarks.FaceMesh
import io.github.takeshinishikawa.comunicador.vision.landmarks.LandmarkFrame
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * [LandmarkFrame] → [FaceFeatures] (TK-026), nas convenções do KDoc de [FaceFeatures]. Aritmética pura, sem alocação
 * além do próprio [FaceFeatures] devolvido.
 *
 * Íris: a geometria é feita em pixels (x·largura, y·altura) e é **anatômica**: o eixo "direita do usuário" de cada olho
 * vai do canto que fica do lado esquerdo do usuário para o que fica do lado direito (olho direito: interno → externo;
 * olho esquerdo: externo → interno), e "para cima" é a normal desse eixo orientada da pálpebra inferior para a superior.
 * Assim o sinal não depende da rotação do quadro. **Depende de o quadro não ser espelhado**: o modelo rotula olho
 * direito/esquerdo pela aparência na imagem, e os índices de [FaceMesh] assumem o quadro não espelhado que o
 * `ImageAnalysis` do CameraX entrega (só a pré-visualização é espelhada). Num quadro espelhado, direito/esquerdo
 * trocariam e o sinal de x inverteria.
 *
 * Pose: Euler ZYX (`R = Rz(roll)·Ry·Rx`) da matriz de transformação facial (coluna-maior). Referencial métrico do
 * MediaPipe: X para a direita da imagem não espelhada, Y para cima, Z saindo da tela em direção a quem olha; o modelo
 * canônico olha para +Z e tem o olho direito do usuário em X < 0. Daí, nas convenções de [FaceFeatures]:
 * - yaw > 0 = cabeça virada para a direita do usuário (o nariz vai para −X) → `yaw = asin(r20)`;
 * - pitch > 0 = para cima (o nariz vai para +Y) → `pitch = atan2(−r21, r22)`;
 * - roll > 0 = horário **do ponto de vista do usuário** (inclinada para o ombro direito; horário na pré-visualização
 *   espelhada) → `roll = atan2(r10, r00)`.
 * A matriz vem no referencial da câmera do quadro **não girado** (como os landmarks). Girar o quadro só pré-multiplica
 * `Rz`, que não mexe em yaw/pitch nessa decomposição; o roll é compensado: `roll − rotationDegrees`, em (−180, 180].
 * Derivação conferida em teste com matrizes sintéticas; **confirmar no aparelho** (cabeça reta → roll ≈ 0).
 *
 * Posição do rosto: ponto médio dos quatro cantos dos olhos, girado para a imagem em pé por `rotationDegrees` (os landmarks
 * vêm no quadro não girado) e com x invertido, porque a direita do usuário fica à esquerda da imagem não espelhada.
 *
 * TODO(TK-026): `faceLuma` fica `NaN` (precisa dos pixels da região do rosto; entra com a política de luz) e, por isso,
 * a flag `LOW_LIGHT` nunca é marcada aqui.
 */
internal class FaceFeatureExtractor(
    private val maxYawDegrees: Float = 25f,
    private val maxPitchDegrees: Float = 20f,
    private val minIrisDiameterPx: Float = 6f,
) {
    fun extract(frame: LandmarkFrame): FaceFeatures {
        if (!frame.facePresent || frame.count < FaceMesh.LANDMARK_COUNT || frame.imageWidth <= 0 ||
            frame.imageHeight <= 0
        ) {
            return FaceFeatures.noFace(frame.tsNanos)
        }
        var flags = QualityFlags.NONE
        val w = frame.imageWidth.toFloat()
        val h = frame.imageHeight.toFloat()
        val hasIris = frame.count >= FaceMesh.LANDMARK_COUNT_WITH_IRIS

        // Olho direito do usuário: "direita" = do canto interno para o externo.
        val right = eye(
            frame, w, h,
            leftSide = FaceMesh.RIGHT_EYE_INNER, rightSide = FaceMesh.RIGHT_EYE_OUTER,
            upper = FaceMesh.RIGHT_EYE_UPPER, lower = FaceMesh.RIGHT_EYE_LOWER,
            iris = if (hasIris) FaceMesh.RIGHT_IRIS_CENTER else -1,
        )
        val rightIrisX = scratchX
        val rightIrisY = scratchY
        val rightOpen = scratchOpen
        // Olho esquerdo do usuário: "direita" = do canto externo para o interno.
        val left = eye(
            frame, w, h,
            leftSide = FaceMesh.LEFT_EYE_OUTER, rightSide = FaceMesh.LEFT_EYE_INNER,
            upper = FaceMesh.LEFT_EYE_UPPER, lower = FaceMesh.LEFT_EYE_LOWER,
            iris = if (hasIris) FaceMesh.LEFT_IRIS_CENTER else -1,
        )
        val leftIrisX = scratchX
        val leftIrisY = scratchY
        val leftOpen = scratchOpen

        val irisDiameter = if (hasIris) {
            (
                diameter(frame, w, h, FaceMesh.RIGHT_IRIS_RING_A, FaceMesh.RIGHT_IRIS_RING_B,
                    FaceMesh.RIGHT_IRIS_RING_C, FaceMesh.RIGHT_IRIS_RING_D) +
                    diameter(frame, w, h, FaceMesh.LEFT_IRIS_RING_A, FaceMesh.LEFT_IRIS_RING_B,
                        FaceMesh.LEFT_IRIS_RING_C, FaceMesh.LEFT_IRIS_RING_D)
                ) / 2f
        } else {
            Float.NaN
        }
        if (!hasIris || !right || !left || !(irisDiameter >= minIrisDiameterPx)) flags += QualityFlags.IRIS_UNRELIABLE

        var yaw = Float.NaN
        var pitch = Float.NaN
        var roll = Float.NaN
        var z = Float.NaN
        if (frame.hasMatrix) {
            val m = frame.matrix
            // R[row][col] = m[col * 4 + row]
            val r00 = m[0]
            val r10 = m[1]
            val r20 = m[2]
            val r21 = m[6]
            val r22 = m[10]
            yaw = toDegrees(asin(r20.coerceIn(-1f, 1f)))
            pitch = toDegrees(atan2(-r21, r22))
            roll = wrapDegrees(toDegrees(atan2(r10, r00)) - frame.rotationDegrees)
            z = abs(m[14])
            if (abs(yaw) > maxYawDegrees || abs(pitch) > maxPitchDegrees) flags += QualityFlags.HEAD_POSE_OUT_OF_RANGE
        }

        facePosition(frame, w, h)

        val b = frame.blendshapes
        val hasBs = frame.hasBlendshapes
        if (!hasBs) flags += QualityFlags.BLENDSHAPES_OFF
        fun bs(k: Blendshape): Float = if (hasBs) b[k.ordinal] else Float.NaN

        return FaceFeatures(
            tsNanos = frame.tsNanos,
            facePresent = true,
            irisLeftX = leftIrisX,
            irisLeftY = leftIrisY,
            irisRightX = rightIrisX,
            irisRightY = rightIrisY,
            openLeft = leftOpen,
            openRight = rightOpen,
            hasBlendshapes = hasBs,
            eyeLookInLeft = bs(Blendshape.EYE_LOOK_IN_LEFT),
            eyeLookOutLeft = bs(Blendshape.EYE_LOOK_OUT_LEFT),
            eyeLookUpLeft = bs(Blendshape.EYE_LOOK_UP_LEFT),
            eyeLookDownLeft = bs(Blendshape.EYE_LOOK_DOWN_LEFT),
            eyeLookInRight = bs(Blendshape.EYE_LOOK_IN_RIGHT),
            eyeLookOutRight = bs(Blendshape.EYE_LOOK_OUT_RIGHT),
            eyeLookUpRight = bs(Blendshape.EYE_LOOK_UP_RIGHT),
            eyeLookDownRight = bs(Blendshape.EYE_LOOK_DOWN_RIGHT),
            eyeBlinkLeft = bs(Blendshape.EYE_BLINK_LEFT),
            eyeBlinkRight = bs(Blendshape.EYE_BLINK_RIGHT),
            headYaw = yaw,
            headPitch = pitch,
            headRoll = roll,
            headZ = z,
            faceX = scratchFaceX,
            faceY = scratchFaceY,
            irisDiameterPx = irisDiameter,
            faceLuma = Float.NaN,
            qualityFlags = flags,
        )
    }

    // Saída de eye() sem alocar (extrator é usado por uma thread por vez).
    private var scratchX = Float.NaN
    private var scratchY = Float.NaN
    private var scratchOpen = Float.NaN
    private var scratchFaceX = Float.NaN
    private var scratchFaceY = Float.NaN

    /** Ponto médio entre os olhos ([FaceFeatures.faceX]/[FaceFeatures.faceY]) em [scratchFaceX]/[scratchFaceY]. */
    private fun facePosition(f: LandmarkFrame, w: Float, h: Float) {
        val x = (f.xs[FaceMesh.RIGHT_EYE_OUTER] + f.xs[FaceMesh.RIGHT_EYE_INNER] + f.xs[FaceMesh.LEFT_EYE_INNER] + f.xs[FaceMesh.LEFT_EYE_OUTER]) / 4f
        val y = (f.ys[FaceMesh.RIGHT_EYE_OUTER] + f.ys[FaceMesh.RIGHT_EYE_INNER] + f.ys[FaceMesh.LEFT_EYE_INNER] + f.ys[FaceMesh.LEFT_EYE_OUTER]) / 4f
        val short = minOf(w, h)
        val dx = (x - 0.5f) * w / short
        val dy = (y - 0.5f) * h / short
        // Giro horário de rotationDegrees com y da imagem para baixo: 90° leva (dx, dy) a (−dy, dx).
        val uprightX: Float
        val uprightY: Float
        when (f.rotationDegrees) {
            90 -> { uprightX = -dy; uprightY = dx }
            180 -> { uprightX = -dx; uprightY = -dy }
            270 -> { uprightX = dy; uprightY = -dx }
            else -> { uprightX = dx; uprightY = dy }
        }
        scratchFaceX = -uprightX
        scratchFaceY = -uprightY
    }

    /**
     * Calcula íris (x, y) e abertura de um olho em [scratchX]/[scratchY]/[scratchOpen].
     * @return `false` se a largura do olho é degenerada (então tudo `NaN`).
     */
    private fun eye(
        f: LandmarkFrame, w: Float, h: Float,
        leftSide: Int, rightSide: Int, upper: Int, lower: Int, iris: Int,
    ): Boolean {
        val lx = f.xs[leftSide] * w
        val ly = f.ys[leftSide] * h
        val rx = f.xs[rightSide] * w
        val ry = f.ys[rightSide] * h
        var ux = rx - lx
        var uy = ry - ly
        val width = sqrt(ux * ux + uy * uy)
        if (!(width > 1e-3f)) {
            scratchX = Float.NaN
            scratchY = Float.NaN
            scratchOpen = Float.NaN
            return false
        }
        ux /= width
        uy /= width
        val topX = f.xs[upper] * w
        val topY = f.ys[upper] * h
        val botX = f.xs[lower] * w
        val botY = f.ys[lower] * h
        // Normal ao eixo, orientada da pálpebra inferior para a superior.
        var nx = -uy
        var ny = ux
        if ((topX - botX) * nx + (topY - botY) * ny < 0f) {
            nx = -nx
            ny = -ny
        }
        val lidX = topX - botX
        val lidY = topY - botY
        scratchOpen = sqrt(lidX * lidX + lidY * lidY) / width
        if (iris < 0) {
            scratchX = Float.NaN
            scratchY = Float.NaN
            return true
        }
        val dx = f.xs[iris] * w - (lx + rx) / 2f
        val dy = f.ys[iris] * h - (ly + ry) / 2f
        scratchX = (dx * ux + dy * uy) / width
        scratchY = (dx * nx + dy * ny) / width
        return true
    }

    private fun diameter(f: LandmarkFrame, w: Float, h: Float, a: Int, b: Int, c: Int, d: Int): Float =
        (dist(f, w, h, a, c) + dist(f, w, h, b, d)) / 2f

    private fun dist(f: LandmarkFrame, w: Float, h: Float, i: Int, j: Int): Float {
        val dx = (f.xs[i] - f.xs[j]) * w
        val dy = (f.ys[i] - f.ys[j]) * h
        return sqrt(dx * dx + dy * dy)
    }

    private fun toDegrees(rad: Float): Float = rad * (180f / kotlin.math.PI.toFloat())

    /** Ângulo em (−180, 180]. */
    private fun wrapDegrees(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d <= -180f) d += 360f
        return d
    }
}
