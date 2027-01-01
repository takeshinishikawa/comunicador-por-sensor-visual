package io.github.takeshinishikawa.comunicador.safety

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FailureHistoryTest {
    private var now = 1_798_000_000_000L
    private var text: String? = null
    private var writes = 0
    private var broken = false
    private val file = object : FailureFile {
        override fun read(): String? = if (broken) error("disco") else text
        override fun write(text: String) {
            if (broken) error("disco")
            writes++
            this@FailureHistoryTest.text = text
        }
    }

    private fun open() = FailureHistory(file) { now }

    @Test
    fun whoeverDiesOnScreenIsAFailureAndWhoeverLeftItFirstIsNot() {
        assertFalse(open().reopened, "primeira abertura")
        assertTrue(open().reopened, "morreu antes mesmo de mostrar a tela")
        open().onScreen(false)
        open().run {
            assertFalse(reopened)
            onScreen(false)
            onScreen(true)
        }
        assertTrue(open().reopened)
    }

    @Test
    fun theSameNewsIsNotWrittenTwice() {
        val history = open()
        repeat(5) { history.onScreen(true) }
        assertEquals(1, writes)
        repeat(5) { history.onScreen(false) }
        assertEquals(2, writes)
    }

    @Test
    fun aBrokenDiskOrAnotherFormatIsNoFailure() {
        for (odd in listOf("", "1", "1;1;", "1;2;5#", "2;1;5#", "x;1;#", "1;1;5;6#")) {
            text = odd
            assertFalse(open().reopened, odd)
        }
        text = "1;1;abc,#"
        assertTrue(open().reopened, "a marca vale mesmo com hora ilegível")
        broken = true
        open().run {
            assertFalse(reopened)
            onScreen(false)
        }
    }

    @Test
    fun threeFailuresInFiveMinutesRepeatAndFarApartTheyDoNot() {
        open()
        assertEquals(listOf(false, false, true, true), List(4) { now += 60_000; open().isRepeating })
        // Sem outra queda, fechar e abrir só sai da conta quando as antigas vencem.
        open().onScreen(false)
        now += 60_000
        assertTrue(open().run { onScreen(false); isRepeating })
        now += FailureHistory.WINDOW_MILLIS
        assertFalse(open().isRepeating)
        repeat(10) { now += FailureHistory.WINDOW_MILLIS / 2; assertFalse(open().isRepeating, "$it") }
    }

    @Test
    fun askingToTryAgainStartsTheCountFromZero() {
        repeat(4) { open() }
        open().run {
            assertTrue(isRepeating)
            forgive()
            assertFalse(isRepeating)
        }
        assertEquals(listOf(false, false, true), List(3) { open().isRepeating })
    }

    @Test
    fun aClockSetBackTrapsNobody() {
        repeat(4) { open() }
        now -= 3_600_000
        assertFalse(open().isRepeating)
    }
}
