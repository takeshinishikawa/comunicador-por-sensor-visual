package io.github.takeshinishikawa.comunicador.vision.lab

import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.vision.features.FaceFeatureExtractor
import io.github.takeshinishikawa.comunicador.vision.landmarks.FaceMesh
import io.github.takeshinishikawa.comunicador.vision.landmarks.LandmarkFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Só pontos sintéticos: gravação de pessoa nunca entra no repositório (AGENTS.md §1). */
@OptIn(LabFacePointsApi::class)
class LabFacePointsTest {
    private val table = listOf(
        33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163, 7,
        263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390, 249,
        468, 469, 470, 471, 472, 473, 474, 475, 476, 477,
        98, 327,
    )

    private fun plantedX(i: Int) = 0.1f + i / 1000f
    private fun plantedY(i: Int) = 0.9f - (i * 37 % 478) / 1000f

    /** Um valor diferente em cada um dos 478 pontos, matriz com 16 valores diferentes e pose plausível. */
    private fun plantedFrame(rotation: Int = 0, count: Int = FaceMesh.LANDMARK_COUNT_WITH_IRIS) = LandmarkFrame().apply {
        tsNanos = 42
        facePresent = true
        imageWidth = 640
        imageHeight = 480
        rotationDegrees = rotation
        this.count = count
        for (i in xs.indices) {
            xs[i] = plantedX(i)
            ys[i] = plantedY(i)
            zs[i] = 5f + i
        }
        for (i in matrix.indices) matrix[i] = (i + 1) / 20f
        hasMatrix = true
    }

    /** O que o leitor da gravação consegue remontar: o que não foi copiado fica `NaN`. */
    private fun rebuilt(p: LabFacePoints) = LandmarkFrame().apply {
        xs.fill(Float.NaN)
        ys.fill(Float.NaN)
        zs.fill(Float.NaN)
        matrix.fill(Float.NaN)
        tsNanos = p.tsNanos
        facePresent = p.facePresent
        imageWidth = p.imageWidth
        imageHeight = p.imageHeight
        rotationDegrees = p.rotationDegrees
        count = if (p.facePresent) FaceMesh.LANDMARK_COUNT_WITH_IRIS else 0
        if (p.facePresent) {
            LabFacePoints.MESH_INDICES.forEachIndexed { k, i ->
                xs[i] = p.points[2 * k]
                ys[i] = p.points[2 * k + 1]
            }
        }
        hasMatrix = p.matrix.isNotEmpty()
        p.matrix.copyInto(matrix)
    }

    @Test
    fun the44IndicesAreTheApprovedOnesInOrder() {
        assertEquals(44, LabFacePoints.MESH_INDICES.toSet().size)
        assertEquals(table, LabFacePoints.MESH_INDICES)
    }

    @Test
    fun eachPointAndMatrixValueLandsInItsPlace() {
        val p = plantedFrame(rotation = 270).copyLabFacePoints()
        assertEquals(88, p.points.size)
        table.forEachIndexed { k, i ->
            assertEquals(plantedX(i), p.points[2 * k], "x do ponto $i")
            assertEquals(plantedY(i), p.points[2 * k + 1], "y do ponto $i")
        }
        assertContentEquals(FloatArray(16) { (it + 1) / 20f }, p.matrix)
        assertTrue(p.facePresent)
        assertEquals(listOf(42, 640, 480, 270), listOf(p.tsNanos.toInt(), p.imageWidth, p.imageHeight, p.rotationDegrees))
    }

    @Test
    fun the44PointsGiveTheSameFeaturesAsTheWholeFrame() {
        val extractor = FaceFeatureExtractor()
        for (rotation in listOf(0, 90, 180, 270)) {
            val frame = plantedFrame(rotation)
            val whole = extractor.extract(frame)
            val numbers = with(whole) {
                listOf(irisLeftX, irisLeftY, irisRightX, irisRightY, openLeft, openRight, headYaw, headPitch, headRoll, headZ, faceX, faceY, irisDiameterPx)
            }
            assertTrue(numbers.none { it.isNaN() }, "o quadro inteiro tem de dar números para a comparação valer: $whole")
            assertFalse(QualityFlags.IRIS_UNRELIABLE in whole.qualityFlags)
            assertEquals(whole, extractor.extract(rebuilt(frame.copyLabFacePoints())), "rotação $rotation")
        }
    }

    @Test
    fun meshWithoutIrisKeepsTheOtherPointsAndTheSameFeatures() {
        // O buffer ainda tem a íris de um quadro anterior: ela não pode sair como se fosse deste.
        val frame = plantedFrame(count = FaceMesh.LANDMARK_COUNT)
        val p = frame.copyLabFacePoints()
        assertTrue(p.facePresent)
        table.forEachIndexed { k, i ->
            if (i >= 468) {
                assertTrue(p.points[2 * k].isNaN() && p.points[2 * k + 1].isNaN(), "íris $i")
            } else {
                assertEquals(plantedX(i), p.points[2 * k])
            }
        }
        val extractor = FaceFeatureExtractor()
        assertEquals(extractor.extract(frame), extractor.extract(rebuilt(p)))
    }

    @Test
    fun withoutFaceNothingOfThePreviousFaceComesOut() {
        val lost = plantedFrame(rotation = 90).apply { setNoFace(43) }
        val broken = plantedFrame(count = 100)
        for (frame in listOf(lost, broken)) {
            val p = frame.copyLabFacePoints()
            assertFalse(p.facePresent)
            assertEquals(FaceFeatureExtractor().extract(frame).facePresent, p.facePresent)
            assertEquals(0, p.points.size)
            assertEquals(0, p.matrix.size)
            assertEquals(640, p.imageWidth)
        }
        assertEquals(43, lost.copyLabFacePoints().tsNanos)
        assertEquals(90, lost.copyLabFacePoints().rotationDegrees)
    }

    @Test
    fun withoutMatrixTheMatrixIsEmpty() {
        val p = plantedFrame().apply { hasMatrix = false }.copyLabFacePoints()
        assertEquals(0, p.matrix.size)
        assertEquals(88, p.points.size)
    }

    @Test
    fun changingTheFrameLaterDoesNotChangeTheCopy() {
        val frame = plantedFrame()
        val p = frame.copyLabFacePoints()
        val points = p.points.copyOf()
        val matrix = p.matrix.copyOf()
        frame.xs.fill(9f)
        frame.ys.fill(9f)
        frame.matrix.fill(9f)
        frame.setNoFace(99)
        assertContentEquals(points, p.points)
        assertContentEquals(matrix, p.matrix)
        assertEquals(42, p.tsNanos)
        assertTrue(p.facePresent)
    }

    @Test
    fun listenerGetsTheCopyAfterTheReleaseAndBeforeTheFeatures() {
        val frame = plantedFrame()
        val steps = mutableListOf<String>()
        finishFrame(
            frame = frame,
            listener = { steps += "pontos ${it.tsNanos} ${it.points[0]}" },
            release = {
                steps += "liberado"
                frame.setNoFace(43) // o próximo quadro já pode sobrescrever
                frame.xs.fill(9f)
            },
            emit = { steps += "características" },
        )
        assertEquals(listOf("liberado", "pontos 42 ${plantedX(33)}", "características"), steps)
    }

    @Test
    fun failingListenerNeitherHoldsTheFrameNorTheFeatures() {
        for (failure in listOf(IllegalStateException(), Error("sem memória"))) {
            val steps = mutableListOf<String>()
            finishFrame(plantedFrame(), listener = { throw failure }, release = { steps += "liberado" }, emit = { steps += "características" })
            assertEquals(listOf("liberado", "características"), steps)
        }
    }

    @Test
    fun withoutListenerTheFrameIsReleasedAndDelivered() {
        val steps = mutableListOf<String>()
        finishFrame(plantedFrame(), listener = null, release = { steps += "liberado" }, emit = { steps += "características" })
        assertEquals(listOf("liberado", "características"), steps)
    }
}
