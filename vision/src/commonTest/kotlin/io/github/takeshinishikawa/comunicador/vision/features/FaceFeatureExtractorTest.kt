package io.github.takeshinishikawa.comunicador.vision.features

import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.vision.landmarks.Blendshape
import io.github.takeshinishikawa.comunicador.vision.landmarks.FaceMesh
import io.github.takeshinishikawa.comunicador.vision.landmarks.LandmarkFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Landmarks sintéticos geométricos, em pixels de um quadro 640×480 **não espelhado** (como a câmera entrega): o olho
 * direito do usuário aparece à esquerda da imagem.
 */
class FaceFeatureExtractorTest {
    private val extractor = FaceFeatureExtractor()

    /** Olhos 40 px de largura; [dx]/[dy] deslocam as duas íris em pixels da imagem (y da imagem cresce para baixo). */
    private fun syntheticFace(
        dx: Float = 0f,
        dy: Float = 0f,
        lidGap: Float = 16f,
        withIris: Boolean = true,
        w: Int = 640,
        h: Int = 480,
        rotation: Int = 0,
        moveX: Float = 0f,
        moveY: Float = 0f,
    ): LandmarkFrame {
        val f = LandmarkFrame()
        f.facePresent = true
        f.tsNanos = 42
        f.count = if (withIris) FaceMesh.LANDMARK_COUNT_WITH_IRIS else FaceMesh.LANDMARK_COUNT
        // [w]×[h] e os pontos abaixo são da imagem EM PÉ. [rotation] é o `rotationDegrees` do CameraX (giro horário que
        // põe o quadro de entrada em pé); os landmarks vêm no quadro de ENTRADA, não girado (como o MediaPipe devolve).
        // Em pé → entrada = girar no sentido horário (360 − rotation)°; cada 90° horário: (x, y) em W×H → (H − y, x).
        val quarterTurns = ((360 - rotation) / 90) % 4
        f.imageWidth = if (quarterTurns % 2 == 1) h else w
        f.imageHeight = if (quarterTurns % 2 == 1) w else h
        f.rotationDegrees = rotation
        fun put(i: Int, x: Float, y: Float) {
            var px = x + moveX
            var py = y + moveY
            var curH = h.toFloat()
            var curW = w.toFloat()
            repeat(quarterTurns) {
                val nx = curH - py
                py = px
                px = nx
                val t = curW
                curW = curH
                curH = t
            }
            f.xs[i] = px / f.imageWidth
            f.ys[i] = py / f.imageHeight
        }
        // Olho direito do usuário (lado esquerdo da imagem).
        put(FaceMesh.RIGHT_EYE_OUTER, 240f, 200f)
        put(FaceMesh.RIGHT_EYE_INNER, 280f, 200f)
        put(FaceMesh.RIGHT_EYE_UPPER, 260f, 200f - lidGap / 2)
        put(FaceMesh.RIGHT_EYE_LOWER, 260f, 200f + lidGap / 2)
        // Olho esquerdo do usuário (lado direito da imagem).
        put(FaceMesh.LEFT_EYE_INNER, 360f, 200f)
        put(FaceMesh.LEFT_EYE_OUTER, 400f, 200f)
        put(FaceMesh.LEFT_EYE_UPPER, 380f, 200f - lidGap / 2)
        put(FaceMesh.LEFT_EYE_LOWER, 380f, 200f + lidGap / 2)
        if (withIris) {
            for ((center, cx) in listOf(FaceMesh.RIGHT_IRIS_CENTER to 260f, FaceMesh.LEFT_IRIS_CENTER to 380f)) {
                val x = cx + dx
                val y = 200f + dy
                put(center, x, y)
                put(center + 1, x + 6f, y)
                put(center + 2, x, y - 6f)
                put(center + 3, x - 6f, y)
                put(center + 4, x, y + 6f)
            }
        }
        return f
    }

    private fun assertNear(expected: Float, actual: Float, tol: Float = 1e-3f) {
        assertTrue(abs(expected - actual) <= tol, "esperado $expected, obtido $actual")
    }

    @Test
    fun centeredGazeIsZeroAndEyesOpen() {
        val ff = extractor.extract(syntheticFace())
        assertTrue(ff.facePresent)
        assertNear(0f, ff.irisLeftX)
        assertNear(0f, ff.irisRightX)
        assertNear(0f, ff.irisLeftY)
        assertNear(0f, ff.irisRightY)
        assertNear(0.4f, ff.openLeft)
        assertNear(0.4f, ff.openRight)
        assertNear(12f, ff.irisDiameterPx)
        assertEquals(42, ff.tsNanos)
    }

    @Test
    fun gazeToUsersRightIsPositiveX() {
        // Num quadro não espelhado, a direita do usuário fica à esquerda da imagem (dx < 0).
        val ff = extractor.extract(syntheticFace(dx = -5f))
        assertNear(0.125f, ff.irisRightX)
        assertNear(0.125f, ff.irisLeftX)
        assertNear(0f, ff.irisRightY)
    }

    @Test
    fun gazeToUsersLeftIsNegativeX() {
        val ff = extractor.extract(syntheticFace(dx = 5f))
        assertNear(-0.125f, ff.irisRightX)
        assertNear(-0.125f, ff.irisLeftX)
    }

    @Test
    fun gazeUpIsPositiveYAndDownNegative() {
        val up = extractor.extract(syntheticFace(dy = -3f))
        assertNear(0.075f, up.irisLeftY)
        assertNear(0.075f, up.irisRightY)
        assertNear(0f, up.irisLeftX)
        val down = extractor.extract(syntheticFace(dy = 3f))
        assertNear(-0.075f, down.irisLeftY)
        assertNear(-0.075f, down.irisRightY)
    }

    @Test
    fun closedEyeHasNearZeroOpenness() {
        val ff = extractor.extract(syntheticFace(lidGap = 0.4f))
        assertTrue(ff.openLeft < 0.02f && ff.openRight < 0.02f)
    }

    @Test
    fun rotatedFrameGivesSameFeatures() {
        val a = extractor.extract(syntheticFace(dx = -5f, dy = -3f))
        val b = extractor.extract(syntheticFace(dx = -5f, dy = -3f, rotation = 270))
        assertNear(a.irisRightX, b.irisRightX)
        assertNear(a.irisLeftY, b.irisLeftY)
        assertNear(a.openLeft, b.openLeft)
        assertNear(a.irisDiameterPx, b.irisDiameterPx)
    }

    @Test
    fun nonSquareInputRotated270UsesUnrotatedInputSize() {
        // Câmera frontal típica: quadro de entrada 640×480 (deitado), rotationDegrees 270, retrato 480×640 em pé.
        // Os landmarks vêm normalizados pelo quadro de ENTRADA; a largura/altura têm de ser as do bitmap (640×480).
        val upright = extractor.extract(syntheticFace(dx = -5f, dy = -3f, w = 480, h = 640))
        val frame = syntheticFace(dx = -5f, dy = -3f, w = 480, h = 640, rotation = 270)
        assertEquals(640, frame.imageWidth)
        assertEquals(480, frame.imageHeight)
        val rotated = extractor.extract(frame)
        assertNear(0.4f, rotated.openLeft)
        assertNear(0.4f, rotated.openRight)
        assertNear(0.075f, rotated.irisLeftY) // olhar para cima continua y > 0
        assertNear(0.075f, rotated.irisRightY)
        assertNear(0.125f, rotated.irisRightX)
        assertNear(12f, rotated.irisDiameterPx)
        assertNear(upright.irisLeftY, rotated.irisLeftY)
        assertNear(upright.irisDiameterPx, rotated.irisDiameterPx)
        assertFalse(QualityFlags.IRIS_UNRELIABLE in rotated.qualityFlags)

        // Regressão: com largura/altura trocadas pela rotação (480×640), a escala fica anisotrópica e distorce tudo.
        val swapped = extractor.extract(
            syntheticFace(dx = -5f, dy = -3f, w = 480, h = 640, rotation = 270).apply {
                imageWidth = 480
                imageHeight = 640
            },
        )
        assertTrue(abs(swapped.openLeft - 0.4f) > 0.1f, "abertura com dimensões trocadas: ${swapped.openLeft}")
        assertTrue(abs(swapped.irisLeftY - 0.075f) > 0.01f, "íris y com dimensões trocadas: ${swapped.irisLeftY}")
    }

    /**
     * Direita do usuário = x > 0 em retrato e nas duas paisagens (L04 guiado). Câmera frontal: `rotationDegrees` =
     * (orientação do sensor + rotação da tela) mod 360. Sensor a 270° (o mais comum): tela 0° → 270, tela 90° → 0,
     * tela 270° → 180; sensor a 90°: 90, 180 e 0. As quatro rotações do quadro cobrem os dois casos; a imagem em pé é
     * retrato (480×640) com a tela a 0° e paisagem (640×480) com a tela a 90°/270°.
     */
    @Test
    fun usersRightIsPositiveInPortraitAndBothLandscapes() {
        for ((rotation, upright) in listOf(270 to (480 to 640), 0 to (640 to 480), 180 to (640 to 480), 90 to (480 to 640))) {
            val (w, h) = upright
            // Imagem não espelhada: a direita do usuário fica à esquerda da imagem em pé (dx < 0).
            val right = extractor.extract(syntheticFace(dx = -4f, w = w, h = h, rotation = rotation))
            val left = extractor.extract(syntheticFace(dx = 4f, w = w, h = h, rotation = rotation))
            assertTrue(right.irisRightX > 0.05f && right.irisLeftX > 0.05f, "rotação $rotation: direita deu ${right.irisRightX}")
            assertTrue(left.irisRightX < -0.05f && left.irisLeftX < -0.05f, "rotação $rotation: esquerda deu ${left.irisRightX}")
            assertNear(0f, right.irisRightY)
        }
    }

    @Test
    fun everyRotationGivesSameFeatures() {
        val a = extractor.extract(syntheticFace(dx = -5f, dy = -3f, w = 480, h = 640))
        for (rotation in listOf(90, 180, 270)) {
            val b = extractor.extract(syntheticFace(dx = -5f, dy = -3f, w = 480, h = 640, rotation = rotation))
            assertNear(a.irisRightX, b.irisRightX)
            assertNear(a.irisLeftY, b.irisLeftY)
            assertNear(a.openLeft, b.openLeft)
            assertNear(a.irisDiameterPx, b.irisDiameterPx)
        }
    }

    /** Rosto da figura: olhos no ponto (320, 200) da imagem em pé; [moveX]/[moveY] deslocam o rosto em pixels. */
    @Test
    fun facePositionIsUprightAndSignedLikeTheUserInEveryRotation() {
        for (rotation in listOf(0, 90, 180, 270)) for ((w, h) in listOf(480 to 640, 640 to 480)) {
            val short = 480f
            val centered = extractor.extract(syntheticFace(w = w, h = h, rotation = rotation, moveX = w / 2f - 320f, moveY = h / 2f - 200f))
            assertNear(0f, centered.faceX)
            assertNear(0f, centered.faceY)
            // 48 px para a esquerda e 24 px para cima da imagem não espelhada = direita e cima do usuário.
            val moved = extractor.extract(syntheticFace(w = w, h = h, rotation = rotation, moveX = w / 2f - 320f - 48f, moveY = h / 2f - 200f - 24f))
            assertNear(48f / short, moved.faceX)
            assertNear(24f / short, moved.faceY)
            assertNear(0f, moved.irisRightX)
        }
    }

    @Test
    fun withoutIrisFlagsUnreliableAndIrisIsNaN() {
        val ff = extractor.extract(syntheticFace(withIris = false))
        assertTrue(ff.irisLeftX.isNaN() && ff.irisRightY.isNaN() && ff.irisDiameterPx.isNaN())
        assertTrue(QualityFlags.IRIS_UNRELIABLE in ff.qualityFlags)
        assertNear(0.4f, ff.openLeft)
    }

    @Test
    fun noFaceGivesNoFaceFeatures() {
        val f = LandmarkFrame().apply { setNoFace(7) }
        val ff = extractor.extract(f)
        assertFalse(ff.facePresent)
        assertEquals(7, ff.tsNanos)
        assertTrue(ff.irisLeftX.isNaN())
    }

    @Test
    fun blendshapesAreCopiedAndMissingOnesFlagged() {
        val off = extractor.extract(syntheticFace())
        assertFalse(off.hasBlendshapes)
        assertTrue(off.eyeLookUpLeft.isNaN())
        assertTrue(QualityFlags.BLENDSHAPES_OFF in off.qualityFlags)

        val f = syntheticFace()
        f.hasBlendshapes = true
        Blendshape.entries.forEach { f.blendshapes[it.ordinal] = (it.ordinal + 1) / 100f }
        val on = extractor.extract(f)
        assertTrue(on.hasBlendshapes)
        assertNear(0.01f, on.eyeBlinkLeft)
        assertNear(0.04f, on.eyeLookOutLeft)
        assertNear(0.10f, on.eyeLookDownRight)
        assertFalse(QualityFlags.BLENDSHAPES_OFF in on.qualityFlags)
    }

    /**
     * Matriz de pose coluna-maior `R = Rz(cameraRotation)·Rz(aboutZ)·Ry(aboutY)·Rx(aboutX)` (ângulos em graus pela regra
     * da mão direita, nos eixos do referencial métrico do MediaPipe: X à direita da imagem não espelhada, Y para cima,
     * Z em direção à câmera). [cameraRotation] simula o quadro de entrada não girado: o rosto em pé aparece girado
     * `rotationDegrees` no sentido anti-horário no quadro de entrada, isto é, `Rz(+rotationDegrees)`.
     */
    private fun poseMatrix(
        aboutX: Float = 0f,
        aboutY: Float = 0f,
        aboutZ: Float = 0f,
        cameraRotation: Int = 0,
        tz: Float = -50f,
    ): FloatArray {
        fun rad(d: Float) = d * PI.toFloat() / 180f
        fun mul(a: Array<FloatArray>, b: Array<FloatArray>) = Array(3) { r -> FloatArray(3) { c -> (0 until 3).sumOf { k -> (a[r][k] * b[k][c]).toDouble() }.toFloat() } }
        fun rx(d: Float) = rad(d).let { arrayOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, cos(it), -sin(it)), floatArrayOf(0f, sin(it), cos(it))) }
        fun ry(d: Float) = rad(d).let { arrayOf(floatArrayOf(cos(it), 0f, sin(it)), floatArrayOf(0f, 1f, 0f), floatArrayOf(-sin(it), 0f, cos(it))) }
        fun rz(d: Float) = rad(d).let { arrayOf(floatArrayOf(cos(it), -sin(it), 0f), floatArrayOf(sin(it), cos(it), 0f), floatArrayOf(0f, 0f, 1f)) }
        val r = mul(rz(cameraRotation.toFloat()), mul(rz(aboutZ), mul(ry(aboutY), rx(aboutX))))
        val m = FloatArray(16)
        for (row in 0 until 3) for (col in 0 until 3) m[col * 4 + row] = r[row][col]
        m[14] = tz
        m[15] = 1f
        return m
    }

    private fun withPose(m: FloatArray, rotation: Int = 0) = syntheticFace().apply {
        hasMatrix = true
        rotationDegrees = rotation
        m.copyInto(matrix)
    }

    /** Nariz (direção +Z do modelo canônico) depois da pose: confere que o teste descreve o movimento físico certo. */
    private fun nose(m: FloatArray) = floatArrayOf(m[8], m[9], m[10])

    @Test
    fun headTurnedToUsersRightIsPositiveYaw() {
        // Num quadro não espelhado a direita do usuário fica à esquerda da imagem: o nariz vai para −X.
        val m = poseMatrix(aboutY = -20f)
        assertTrue(nose(m)[0] < 0f)
        val ff = extractor.extract(withPose(m))
        assertNear(20f, ff.headYaw, 0.01f)
        assertNear(0f, ff.headPitch, 0.01f)
        assertNear(0f, ff.headRoll, 0.01f)
        assertNear(50f, ff.headZ)
        assertFalse(QualityFlags.HEAD_POSE_OUT_OF_RANGE in ff.qualityFlags)
        assertNear(-20f, extractor.extract(withPose(poseMatrix(aboutY = 20f))).headYaw, 0.01f)
    }

    @Test
    fun headUpIsPositivePitch() {
        // Queixo para cima: o nariz vai para +Y.
        val m = poseMatrix(aboutX = -10f)
        assertTrue(nose(m)[1] > 0f)
        val ff = extractor.extract(withPose(m))
        assertNear(10f, ff.headPitch, 0.01f)
        assertNear(0f, ff.headYaw, 0.01f)
        assertNear(-10f, extractor.extract(withPose(poseMatrix(aboutX = 10f))).headPitch, 0.01f)
    }

    @Test
    fun headTiltedToUsersRightShoulderIsPositiveRoll() {
        // Alto da cabeça (+Y do modelo) vai para −X (lado da imagem onde está o ombro direito do usuário).
        val m = poseMatrix(aboutZ = 15f)
        assertTrue(m[4] < 0f) // coluna 1 = eixo Y do modelo; componente X
        assertNear(15f, extractor.extract(withPose(m)).headRoll, 0.01f)
    }

    @Test
    fun rotatedInputCompensatesRollAndKeepsYawPitch() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val upright = extractor.extract(withPose(poseMatrix(aboutZ = 15f), 0))
            val rolled = extractor.extract(withPose(poseMatrix(aboutZ = 15f, cameraRotation = rotation), rotation))
            assertNear(upright.headRoll, rolled.headRoll, 0.01f)
            val straight = extractor.extract(withPose(poseMatrix(cameraRotation = rotation), rotation))
            assertNear(0f, straight.headRoll, 0.01f)
            val turned = extractor.extract(withPose(poseMatrix(aboutY = -20f, aboutX = -10f, cameraRotation = rotation), rotation))
            assertNear(20f, turned.headYaw, 0.01f)
            assertNear(10f, turned.headPitch, 0.01f)
            assertNear(0f, turned.headRoll, 0.01f)
        }
        // Sem compensação (rotação ignorada), o roll de uma cabeça reta num quadro a 270° sairia ±90°.
        val notCompensated = extractor.extract(withPose(poseMatrix(cameraRotation = 270), 0))
        assertNear(-90f, notCompensated.headRoll, 0.01f)
    }

    @Test
    fun headPoseOutOfRangeIsFlagged() {
        assertTrue(QualityFlags.HEAD_POSE_OUT_OF_RANGE in extractor.extract(withPose(poseMatrix(aboutY = -35f))).qualityFlags)
        assertTrue(QualityFlags.HEAD_POSE_OUT_OF_RANGE in extractor.extract(withPose(poseMatrix(aboutX = 25f))).qualityFlags)
    }

    @Test
    fun withoutMatrixHeadPoseIsNaN() {
        val ff = extractor.extract(syntheticFace())
        assertTrue(ff.headYaw.isNaN() && ff.headZ.isNaN())
        assertTrue(ff.faceLuma.isNaN()) // TODO documentado no extrator
    }

    @Test
    fun meshIndicesAreTheCanonicalOnes() {
        // Guarda contra troca acidental de índices (risco do TK-026).
        assertEquals(listOf(33, 133, 159, 145, 468), with(FaceMesh) {
            listOf(RIGHT_EYE_OUTER, RIGHT_EYE_INNER, RIGHT_EYE_UPPER, RIGHT_EYE_LOWER, RIGHT_IRIS_CENTER)
        })
        assertEquals(listOf(263, 362, 386, 374, 473), with(FaceMesh) {
            listOf(LEFT_EYE_OUTER, LEFT_EYE_INNER, LEFT_EYE_UPPER, LEFT_EYE_LOWER, LEFT_IRIS_CENTER)
        })
    }
}
