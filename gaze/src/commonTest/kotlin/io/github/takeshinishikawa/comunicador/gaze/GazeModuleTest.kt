package io.github.takeshinishikawa.comunicador.gaze

import kotlin.test.Test
import kotlin.test.assertEquals

class GazeModuleTest {
    @Test
    fun moduleNameIsStable() {
        assertEquals("gaze", GazeModule.NAME)
    }
}
