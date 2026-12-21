package io.github.takeshinishikawa.comunicador.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceModuleTest {
    @Test
    fun moduleNameIsStable() {
        assertEquals("voice", VoiceModule.NAME)
    }

    @Test
    fun platformNameIsProvided() {
        assertTrue(voicePlatformName.isNotBlank())
    }
}
