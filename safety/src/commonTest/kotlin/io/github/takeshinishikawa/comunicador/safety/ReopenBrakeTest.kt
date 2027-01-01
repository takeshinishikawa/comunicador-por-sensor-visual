package io.github.takeshinishikawa.comunicador.safety

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReopenBrakeTest {
    private val minute = 60_000L
    private var text: String? = null
    private var broken = false
    private val file = object : FailureFile {
        override fun read(): String? = if (broken) error("disco") else text
        override fun write(text: String) = if (broken) error("disco") else this@ReopenBrakeTest.text = text
    }

    @Test
    fun theSixthReopeningInFiveMinutesWaitsForATouch() {
        val brake = ReopenBrake(file)
        repeat(6) { assertTrue(brake.mayOpen(1_000L * it), "abertura $it") }
        assertFalse(brake.mayOpen(6_000))
        assertFalse(brake.mayOpen(4 * minute), "negar não pode empurrar o prazo nem soltar")
        brake.release()
        assertTrue(brake.mayOpen(4 * minute))
    }

    @Test
    fun failuresFarApartNeverStopIt() {
        val brake = ReopenBrake(file)
        repeat(50) { assertTrue(brake.mayOpen(it * minute), "$it") }
    }

    @Test
    fun theCountSurvivesTheEndOfTheProcessButNotARestartedPhone() {
        repeat(6) { assertTrue(ReopenBrake(file).mayOpen(10 * minute + it)) } // um processo novo a cada abertura
        assertFalse(ReopenBrake(file).mayOpen(11 * minute))
        assertTrue(ReopenBrake(file).mayOpen(5_000))
        assertEquals("1;5000#", text)
    }

    @Test
    fun theTouchIsRememberedToo() {
        repeat(6) { ReopenBrake(file).mayOpen(1_000L * it) }
        ReopenBrake(file).release()
        assertTrue(ReopenBrake(file).mayOpen(7_000))
    }

    @Test
    fun anUnreadableFileIsAnEmptyCount() {
        for (bad in listOf("", "lixo", "1;1000", "2;1000#", "1;x,y#", "1;0;1000#")) {
            text = bad
            val brake = ReopenBrake(file)
            repeat(6) { assertTrue(brake.mayOpen(1_000L * it), "'$bad', abertura $it") }
            assertFalse(brake.mayOpen(6_000), "'$bad'")
        }
    }

    /** Sem disco, a conta vale enquanto a vigia viver, como era. */
    @Test
    fun aBrokenDiskStillBrakesInMemory() {
        broken = true
        val brake = ReopenBrake(file)
        repeat(6) { assertTrue(brake.mayOpen(1_000L * it), "abertura $it") }
        assertFalse(brake.mayOpen(6_000))
        brake.release()
        assertTrue(brake.mayOpen(7_000))
    }
}
