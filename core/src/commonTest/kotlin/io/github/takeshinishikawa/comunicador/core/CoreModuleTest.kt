package io.github.takeshinishikawa.comunicador.core

import kotlin.test.Test
import kotlin.test.assertEquals

class CoreModuleTest {
    @Test
    fun moduleNameIsStable() {
        assertEquals("core", CoreModule.NAME)
    }
}
