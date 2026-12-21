package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertEquals

class G2pModuleTest {
    @Test
    fun moduleNameIsStable() {
        assertEquals("g2p", G2pModule.NAME)
    }
}
