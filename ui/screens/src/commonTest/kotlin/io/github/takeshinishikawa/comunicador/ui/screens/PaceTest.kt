package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PaceTest {
    @Test
    fun presetsGoFromTheDefaultToSlowerAndAreAllValid() {
        assertEquals(listOf("Rápido", "Médio", "Calmo"), PACE_PRESETS.map { it.name })
        assertEquals(listOf(1_000L, 1_500L, 2_500L), PACE_PRESETS.map { it.dwellMillis })
        PACE_PRESETS.forEach { AppSettings(dwellMillis = it.dwellMillis) }
    }

    @Test
    fun dwellWalksBy100AndStopsAtTheLimits() {
        assertEquals(1_100L, stepDwell(1_000, 1))
        assertEquals(900L, stepDwell(1_000, -1))
        assertEquals(400L, stepDwell(400, -1))
        assertEquals(4_000L, stepDwell(4_000, 1))
        assertEquals(1_100L, stepDwell(1_050, 1)) // valor fora de múltiplo se alinha, sem pular
        assertEquals(1_000L, stepDwell(1_050, -1))
    }

    @Test
    fun speechRateCrossesTheWholeRangeWithoutDrift() {
        var rate = AppSettings.SPEECH_RATE.start
        var steps = 0
        while (rate < AppSettings.SPEECH_RATE.endInclusive) {
            rate = stepRate(rate, 1)
            AppSettings(speechRate = rate) // fora da faixa lançaria
            assertTrue(++steps <= 20, "não chegou ao fim: $rate")
        }
        assertEquals(20, steps)
        assertEquals(1f, stepRate(1.1f, -1))
        assertEquals(0.5f, stepRate(0.5f, -1))
    }

    @Test
    fun everyYesNoMappingHasExactlyOneOptionAndTheLabelMatchesThePanel() {
        val names = mapOf(Direction.UP to "em cima", Direction.DOWN to "embaixo", Direction.LEFT to "esquerda", Direction.RIGHT to "direita")
        YesNoMapping.entries.forEach { mapping ->
            assertEquals(1, YES_NO_OPTIONS.count { it.isChosen(mapping) }, "$mapping")
            val slots = quickPanelSlots(mapping).associate { it.title to it.direction }
            assertEquals("Sim: ${names[slots["Sim"]]}. Não: ${names[slots["Não"]]}.", yesNoLabel(mapping))
        }
        assertEquals(listOf(YesNoMapping.UP_YES, YesNoMapping.LEFT_YES), YES_NO_OPTIONS.map { it.mapping })
    }

    @Test
    fun labelsUseCommaAndNameTheLimits() {
        assertEquals("1,0 s", dwellLabel(1_000))
        assertEquals("0,4 s (mínimo)", dwellLabel(400))
        assertEquals("4,0 s (máximo)", dwellLabel(4_000))
        assertEquals("normal", rateLabel(1f))
        assertEquals("1,3 ×", rateLabel(1.3f))
        assertEquals("2,5 × (máximo)", rateLabel(2.5f))
    }
}
