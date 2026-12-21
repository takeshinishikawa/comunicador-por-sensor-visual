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
        rotate90: Boolean = false,
    ): LandmarkFrame {
        val f = LandmarkFrame()
        f.facePresent = true
        f.tsNanos = 42
        f.count = if (withIris) FaceMesh.LANDMARK_COUNT_WITH_IRIS else FaceMesh.LANDMARK_COUNT
        // Com rotate90 o quadro fica "deitado": troca dimensões e gira cada ponto.
        f.imageWidth = if (rotate90) h else w
        f.imageHeight = if (rotate90) w else h
        fun put(i: Int, x: Float, y: Float) {
            val px = if (rotate90) (h - y) else x
            val py = if (rotate90) x else y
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
        val b = extractor.extract(syntheticFace(dx = -5f, dy = -3f, rotate90 = true))
        assertNear(a.irisRightX, b.irisRightX)
        assertNear(a.irisLeftY, b.irisLeftY)
        assertNear(a.openLeft, b.openLeft)
        assertNear(a.irisDiameterPx, b.irisDiameterPx)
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

    private fun matrixOf(yawDeg: Float = 0f, pitchDeg: Float = 0f, rollDeg: Float = 0f, tz: Float = -50f): FloatArray {
        // R = Rx(pitch) quando só um ângulo é usado por teste; coluna-maior.
        val m = FloatArray(16)
        fun set(row: Int, col: Int, v: Float) { m[col * 4 + row] = v }
        val y = yawDeg * PI.toFloat() / 180f
        val p = pitchDeg * PI.toFloat() / 180f
        val r = rollDeg * PI.toFloat() / 180f
        when {
            yawDeg != 0f -> { set(0, 0, cos(y)); set(0, 2, sin(y)); set(1, 1, 1f); set(2, 0, -sin(y)); set(2, 2, cos(y)) }
            pitchDeg != 0f -> { set(0, 0, 1f); set(1, 1, cos(p)); set(1, 2, -sin(p)); set(2, 1, sin(p)); set(2, 2, cos(p)) }
            else -> { set(0, 0, cos(r)); set(0, 1, -sin(r)); set(1, 0, sin(r)); set(1, 1, cos(r)); set(2, 2, 1f) }
        }
        set(2, 3, tz)
        set(3, 3, 1f)
        return m
    }

    @Test
    fun headPoseFromMatrix() {
        fun withMatrix(m: FloatArray) = syntheticFace().apply { hasMatrix = true; m.copyInto(matrix) }
        val yaw = extractor.extract(withMatrix(matrixOf(yawDeg = 20f)))
        assertNear(20f, yaw.headYaw, 0.01f)
        assertNear(0f, yaw.headPitch, 0.01f)
        assertNear(50f, yaw.headZ)
        assertFalse(QualityFlags.HEAD_POSE_OUT_OF_RANGE in yaw.qualityFlags)

        val pitch = extractor.extract(withMatrix(matrixOf(pitchDeg = -10f)))
        assertNear(-10f, pitch.headPitch, 0.01f)
        val roll = extractor.extract(withMatrix(matrixOf(rollDeg = 15f)))
        assertNear(15f, roll.headRoll, 0.01f)

        val turned = extractor.extract(withMatrix(matrixOf(yawDeg = 35f)))
        assertTrue(QualityFlags.HEAD_POSE_OUT_OF_RANGE in turned.qualityFlags)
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
