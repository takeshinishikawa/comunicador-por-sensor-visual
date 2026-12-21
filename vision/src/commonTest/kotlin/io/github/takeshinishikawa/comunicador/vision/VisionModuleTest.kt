package io.github.takeshinishikawa.comunicador.vision

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisionModuleTest {
    @Test
    fun moduleNameIsStable() {
        assertEquals("vision", VisionModule.NAME)
    }

    @Test
    fun platformNameIsProvided() {
        assertTrue(visionPlatformName.isNotBlank())
    }
}
