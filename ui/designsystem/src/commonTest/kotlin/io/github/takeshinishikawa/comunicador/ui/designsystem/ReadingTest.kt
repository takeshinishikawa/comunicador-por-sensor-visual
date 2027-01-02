package io.github.takeshinishikawa.comunicador.ui.designsystem

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadingTest {
    private val reading = Reading()

    @Test
    fun nothingIsReadInQuietAndWhatDidNotChangeIsNotReadAgain() {
        assertTrue(reading.isLive("Olhar ligado", quiet = false))
        assertFalse(reading.isLive("Olhar ligado", quiet = true))
        assertFalse(reading.isLive("Campainha tocando", quiet = true))
        assertFalse(reading.isLive("Olhar ligado", quiet = false))
        assertFalse(reading.isLive("Olhar ligado", quiet = true)) // outra fala em seguida
        assertFalse(reading.isLive("Olhar ligado", quiet = false))
        assertTrue(reading.isLive("Não vejo o rosto", quiet = false))
        assertTrue(reading.isLive("Não vejo o rosto", quiet = false))
    }

    @Test
    fun whatChangedOrAppearedInQuietIsReadAtTheEnd() {
        assertTrue(reading.isLive("Olhar ligado", quiet = false))
        assertFalse(reading.isLive("Bateria acabando", quiet = true))
        assertTrue(reading.isLive("Bateria acabando", quiet = false))
        val new = Reading()
        assertFalse(new.isLive("Bateria acabando", quiet = true))
        assertTrue(new.isLive("Bateria acabando", quiet = false))
    }
}
