package io.github.takeshinishikawa.comunicador.ui.designsystem

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SteadyFillTest {
    /** Maior número de trocas de sentido (sobe/desce) em qualquer janela de 1 s, animando a 60 quadros por segundo. */
    private fun worstSecond(target: (Long) -> Float): Int {
        val fill = SteadyFill()
        val reversals = mutableListOf<Long>()
        var heading = 0
        for (frame in 0 until 60 * 60) {
            val now = frame * 1_000L / 60
            val before = fill.shown
            val change = fill.update(target(now), now) - before
            val direction = if (change > 0f) 1 else if (change < 0f) -1 else continue
            if (direction != heading) reversals += now
            heading = direction
        }
        return reversals.maxOfOrNull { start -> reversals.count { it in start until start + 1_000 } } ?: 0
    }

    @Test
    fun neverAlternatesMoreThanThreeTimesPerSecond() {
        val noise = Random(7)
        val cases = mapOf<String, (Long) -> Float>(
            "liga e desliga a cada quadro" to { (it / 17 % 2).toFloat() },
            "5 Hz" to { (it / 100 % 2).toFloat() },
            "ruído puro" to { noise.nextFloat() },
            "sobe tremendo" to { ((it % 2_000) / 2_000f * 0.8f + noise.nextFloat() * 0.2f) },
            "permanência mínima seguida" to { it % 400 / 400f },
        )
        cases.forEach { (name, target) ->
            val worst = worstSecond(target)
            assertTrue(worst in 1..3, "$name: $worst alternâncias em 1 s")
        }
    }

    @Test
    fun followsASteadyDwellWithoutDelay() {
        val fill = SteadyFill()
        for (ms in 0L..1_000L step 40) assertEquals(ms / 1_000f, fill.update(ms / 1_000f, ms))
    }

    @Test
    fun catchesUpWithTheTargetAfterHolding() {
        val fill = SteadyFill()
        fill.update(0.6f, 0)
        assertEquals(0.6f, fill.update(0f, 100), "cedo demais para voltar")
        assertEquals(0f, fill.update(0f, SteadyFill.MIN_REVERSAL_MILLIS))
    }
}
