package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.testing.SplitMix64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DwellMachineTest {
    private val machine = DwellMachine()
    private val step = 10L

    /** Quadros de 10 ms; devolve em que ms saiu a escolha. */
    private fun DwellMachine.look(gaze: Direction, millis: Long, strength: Float = 1f, dwell: Long = 1_000L): Long? {
        for (t in step..millis step step) if (onSample(gaze, strength, step * NANOS_PER_MILLI) { dwell } != null) return t
        return null
    }

    @Test
    fun walksFromIdleToSelectedAndWaitsForTheGazeToLeave() {
        assertFalse(machine.armed)
        machine.look(Direction.CENTER, 300)
        assertTrue(machine.armed)
        assertNull(machine.direction)
        assertNull(machine.look(Direction.LEFT, 500))
        assertEquals(Direction.LEFT, machine.direction)
        assertEquals(0.5f, machine.fraction, 0.001f)
        assertEquals(500L, machine.look(Direction.LEFT, 500))
        assertFalse(machine.armed)
        assertNull(machine.look(Direction.LEFT, 60_000), "o mesmo lado não pode escolher de novo sem sair dele")
        machine.look(Direction.CENTER, 300)
        assertEquals(1_000L, machine.look(Direction.LEFT, 2_000))
    }

    @Test
    fun nothingCountsBeforeTheCenter() {
        assertNull(machine.look(Direction.RIGHT, 5_000))
        machine.look(Direction.CENTER, 290)
        assertFalse(machine.armed)
        assertNull(machine.look(Direction.RIGHT, 5_000))
    }

    @Test
    fun centerEvidenceAccumulatesAcrossShortInterruptions() {
        repeat(2) {
            machine.look(Direction.CENTER, 160)
            machine.look(Direction.UP, 30)
        }
        assertTrue(machine.armed)
    }

    @Test
    fun shortExitDecaysAndLongExitClears() {
        machine.look(Direction.CENTER, 300)
        machine.look(Direction.LEFT, 600)
        machine.look(Direction.CENTER, 240)
        assertEquals(0.52f, machine.fraction, 0.001f) // 600 − 240/3
        machine.look(Direction.CENTER, 20)
        assertEquals(0f, machine.fraction)
        assertNull(machine.direction)
        assertEquals(1_000L, machine.look(Direction.LEFT, 2_000))
    }

    @Test
    fun halfTimeOutsideTheSideNeverSelects() {
        machine.look(Direction.CENTER, 300)
        repeat(200) {
            assertNull(machine.look(Direction.UP, 300))
            assertNull(machine.look(Direction.CENTER, 300))
        }
    }

    @Test
    fun weakGazeNeverSelectsNorLooksComplete() {
        machine.look(Direction.CENTER, 300)
        assertNull(machine.look(Direction.UP, 60_000, strength = 0.70f))
        assertTrue(machine.fraction in 0.85f..0.99f, "cheio na tela sem escolher: ${machine.fraction}")
        // Firmou o olhar: a média da janela sobe e a escolha sai sem recomeçar.
        assertTrue(checkNotNull(machine.look(Direction.UP, 1_000, strength = 1f)) <= 300)
    }

    @Test
    fun sideWithoutFunctionDoesNothing() {
        machine.look(Direction.CENTER, 300)
        assertNull(machine.look(Direction.DOWN, 10_000, dwell = 0L))
        assertNull(machine.direction)
        assertTrue(machine.armed)
    }

    /**
     * TK-082. "±1 alvo a 3 Hz" = a cada 1/3 s uma saída de 1 ou 2 quadros (33–67 ms a 30 fps) para o centro ou um
     * lado vizinho; fase, duração e destino sorteados. Saídas mais longas o estimador já tira (150 ms de permanência mínima).
     */
    @Test
    fun selectsWithinOneAndAHalfDwellUnderThreeHertzNoise() {
        val neighbors = listOf(Direction.CENTER, Direction.UP, Direction.DOWN)
        for (dwell in 400L..4_000L step 100L) for (seed in 1L..40L) {
            val rng = SplitMix64(seed * 1_000 + dwell)
            val m = DwellMachine()
            while (!m.armed) m.onSample(Direction.CENTER, 1f, FRAME_NANOS) { dwell }
            var selected: Direction? = null
            var nanos = 0L
            var frame = 0
            val phase = rng.nextInt(10)
            var length = 0
            var noise = Direction.CENTER
            while (selected == null && nanos < 10 * dwell * NANOS_PER_MILLI) {
                val position = (frame + phase) % 10
                if (position == 0) {
                    length = 1 + rng.nextInt(2)
                    noise = neighbors[rng.nextInt(neighbors.size)]
                }
                selected = m.onSample(if (position < length) noise else Direction.RIGHT, 1f, FRAME_NANOS) { dwell }
                nanos += FRAME_NANOS
                frame++
            }
            assertEquals(Direction.RIGHT, selected, "dwell $dwell semente $seed")
            val limit = dwell * 3 / 2 * NANOS_PER_MILLI
            assertTrue(nanos <= limit, "dwell $dwell semente $seed: ${nanos / NANOS_PER_MILLI} ms")
            assertTrue(nanos >= dwell * NANOS_PER_MILLI, "escolheu antes da permanência")
        }
    }
}
