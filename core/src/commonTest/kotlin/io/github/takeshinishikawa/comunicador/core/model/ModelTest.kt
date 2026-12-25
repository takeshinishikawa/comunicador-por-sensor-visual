package io.github.takeshinishikawa.comunicador.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelTest {
    private fun sample(ts: Long = 1_000L) = FaceFeatures(
        tsNanos = ts, facePresent = true,
        irisLeftX = 0.1f, irisLeftY = -0.05f, irisRightX = 0.12f, irisRightY = -0.04f,
        openLeft = 0.3f, openRight = 0.31f,
        hasBlendshapes = false,
        eyeLookInLeft = Float.NaN, eyeLookOutLeft = Float.NaN, eyeLookUpLeft = Float.NaN, eyeLookDownLeft = Float.NaN,
        eyeLookInRight = Float.NaN, eyeLookOutRight = Float.NaN, eyeLookUpRight = Float.NaN,
        eyeLookDownRight = Float.NaN, eyeBlinkLeft = Float.NaN, eyeBlinkRight = Float.NaN,
        headYaw = 2f, headPitch = -1f, headRoll = 0.5f, headZ = 45f, faceX = 0.1f, faceY = -0.2f,
        irisDiameterPx = 14f, faceLuma = 0.6f,
        qualityFlags = QualityFlags.BLENDSHAPES_OFF,
    )

    @Test
    fun faceFeaturesEqualityAndCopy() {
        val a = sample()
        assertEquals(a, sample())
        assertEquals(a.hashCode(), sample().hashCode())
        val b = a.copy(tsNanos = 2_000L)
        assertNotEquals(a, b)
        assertEquals(1_000L, a.tsNanos) // cópia não altera o original
        assertEquals(a, b.copy(tsNanos = 1_000L))
    }

    @Test
    fun nanFieldsCompareEqual() {
        assertEquals(FaceFeatures.noFace(5L), FaceFeatures.noFace(5L))
        assertFalse(FaceFeatures.noFace(5L).facePresent)
        assertTrue(FaceFeatures.noFace(5L).irisLeftX.isNaN())
    }

    @Test
    fun qualityFlagsSetOperations() {
        val f = QualityFlags.LOW_LIGHT + QualityFlags.IRIS_UNRELIABLE
        assertTrue(QualityFlags.LOW_LIGHT in f)
        assertTrue(QualityFlags.IRIS_UNRELIABLE in f)
        assertFalse(QualityFlags.EYE_OCCLUDED in f)
        assertFalse(QualityFlags.NONE in f)
        assertEquals(QualityFlags.LOW_LIGHT, f - QualityFlags.IRIS_UNRELIABLE)
        assertTrue(QualityFlags.NONE.isEmpty)
        val all = listOf(
            QualityFlags.LOW_LIGHT, QualityFlags.HEAD_POSE_OUT_OF_RANGE, QualityFlags.EYE_OCCLUDED,
            QualityFlags.IRIS_UNRELIABLE, QualityFlags.BLENDSHAPES_OFF,
        )
        assertEquals(all.size, all.map { it.bits }.distinct().size)
        all.forEach { assertEquals(1, it.bits.countOneBits()) }
    }

    @Test
    fun valueTypesAreEqualByValue() {
        assertEquals(GazeSample(1, Direction.UP, 0.9f), GazeSample(1, Direction.UP, 0.9f))
        assertEquals(ScreenPoint(1f, 2f, 0.5f), ScreenPoint(1f, 2f, 0.5f).copy())
        assertEquals(SwitchEvent(3, SwitchSource.LONG_BLINK, 1_000), SwitchEvent(3, SwitchSource.LONG_BLINK, 1_000))
        val cfg = PipelineConfig(480, 360, 30, InferenceDelegate.GPU, 2, true)
        val perf = PerfState(cfg, 0, 29.5f, 18f, 31f)
        assertEquals(perf, perf.copy())
        assertEquals(15, perf.copy(config = cfg.copy(targetFps = 15)).config.targetFps)
    }

    @Test
    fun invalidValuesAreRejected() {
        assertFailsWith<IllegalArgumentException> { GazeSample(1, Direction.UP, 1.5f) }
        assertFailsWith<IllegalArgumentException> { GazeSample(1, Direction.UP, Float.NaN) }
        assertFailsWith<IllegalArgumentException> { SwitchEvent(1, SwitchSource.LONG_BLINK, -1) }
        assertFailsWith<IllegalArgumentException> { PipelineConfig(480, 360, 0, InferenceDelegate.CPU, 2, false) }
        assertFailsWith<IllegalArgumentException> { PipelineConfig(0, 360, 30, InferenceDelegate.CPU, 2, false) }
        assertFailsWith<IllegalArgumentException> { PipelineConfig(480, 360, 30, InferenceDelegate.CPU, 0, false) }
    }

    @Test
    fun eventCodesAreUniqueAndResolvable() {
        val codes = EventCode.entries.map { it.code }
        assertEquals(codes.size, codes.distinct().size)
        EventCode.entries.forEach { assertEquals(it, EventCode.fromCode(it.code)) }
        assertNull(EventCode.fromCode(-1))
    }
}
