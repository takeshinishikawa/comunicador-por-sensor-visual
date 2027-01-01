package io.github.takeshinishikawa.comunicador.safety

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReopenBrakeTest {
    private val minute = 60_000L

    @Test
    fun theSixthReopeningInFiveMinutesWaitsForATouch() {
        val brake = ReopenBrake()
        repeat(6) { assertTrue(brake.mayOpen(1_000L * it), "abertura $it") }
        assertFalse(brake.mayOpen(6_000))
        assertFalse(brake.mayOpen(4 * minute), "negar não pode empurrar o prazo nem soltar")
        brake.release()
        assertTrue(brake.mayOpen(4 * minute))
    }

    @Test
    fun failuresFarApartNeverStopIt() {
        val brake = ReopenBrake()
        repeat(50) { assertTrue(brake.mayOpen(it * minute), "$it") }
    }

    @Test
    fun theCountSurvivesARecreatedScreenButNotARestartedPhone() {
        var brake = ReopenBrake()
        repeat(6) {
            assertTrue(brake.mayOpen(10 * minute + it))
            brake = ReopenBrake(brake.times)
        }
        assertFalse(ReopenBrake(brake.times).mayOpen(11 * minute))
        val restarted = ReopenBrake(brake.times)
        assertTrue(restarted.mayOpen(5_000))
        assertEquals(1, restarted.times.size)
    }
}
