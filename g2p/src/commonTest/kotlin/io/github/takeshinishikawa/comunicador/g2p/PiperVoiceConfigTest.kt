package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PiperVoiceConfigTest {
    private val mapJson = """"phoneme_type": "espeak", "phoneme_id_map": {"_": [0], "^": [1], "${'$'}": [2], " ": [3], "a": [14]}"""

    @Test
    fun readsAudioInferenceAndMap() {
        val json = """
            {"audio": {"sample_rate": 22050, "quality": "medium"},
             "inference": {"noise_scale": 0.667, "length_scale": 1, "noise_w": 0.8},
             "num_speakers": 1, $mapJson}
        """.trimIndent()
        val c = PiperVoiceConfig.fromOnnxJson(json)
        assertEquals(22050, c.sampleRate)
        assertEquals(0.667f, c.noiseScale)
        assertEquals(1.0f, c.lengthScale)
        assertEquals(0.8f, c.noiseW)
        assertEquals(1, c.numSpeakers)
        assertContentEquals(intArrayOf(14), c.phonemeIdMap["a"])
    }

    @Test
    fun missingInferenceUsesPiperDefaults() {
        val c = PiperVoiceConfig.fromOnnxJson("""{"audio": {"sample_rate": 16000}, $mapJson}""")
        assertEquals(PiperVoiceConfig.DEFAULT_NOISE_SCALE, c.noiseScale)
        assertEquals(PiperVoiceConfig.DEFAULT_LENGTH_SCALE, c.lengthScale)
        assertEquals(PiperVoiceConfig.DEFAULT_NOISE_W, c.noiseW)
        assertEquals(1, c.numSpeakers)
    }

    @Test
    fun missingSampleRateFails() {
        assertFailsWith<IllegalArgumentException> { PiperVoiceConfig.fromOnnxJson("""{"audio": {}, $mapJson}""") }
    }
}
