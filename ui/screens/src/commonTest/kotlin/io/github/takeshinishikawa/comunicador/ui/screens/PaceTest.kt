package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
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
    fun theVoiceCrossesItsWholeRangesWithoutDrift() {
        fun cross(range: ClosedFloatingPointRange<Float>, valid: (Float) -> AppSettings): List<Float> {
            val seen = mutableListOf(range.start)
            while (seen.last() < range.endInclusive) {
                seen += stepVoice(seen.last(), 1, range)
                valid(seen.last()) // fora da faixa lançaria
                assertTrue(seen.size <= 20, "não chegou ao fim: $seen")
            }
            return seen
        }
        assertEquals(listOf(0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f), cross(AppSettings.SPEECH_RATE) { AppSettings(speechRate = it) })
        assertEquals(listOf(0.7f, 0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f), cross(AppSettings.SPEECH_PITCH) { AppSettings(speechPitch = it) })
        assertEquals(1f, stepVoice(1.1f, -1, AppSettings.SPEECH_RATE))
        assertEquals(0.5f, stepVoice(0.5f, -1, AppSettings.SPEECH_RATE))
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

    /** Nenhum ajuste muda calado ao restaurar. */
    @Test
    fun everyAdjustOfTheFileIsSaidInWords() {
        val now = AppSettings()
        val changed = listOf(
            now.copy(dwellMillis = 1_500) to "Tempo olhando para escolher: de 1,0 s para 1,5 s.",
            now.copy(speechRate = 1.2f) to "Velocidade da voz: de normal para 1,2 ×.",
            now.copy(speechPitch = 0.8f) to "Tom da voz: de normal para mais grave −2.",
            now.copy(directionMode = DirectionMode.FOUR) to "Direções do olhar: de três para quatro.",
            now.copy(bellHoldMillis = 2_000) to "Tempo olhando para cima até a campainha: de 1,0 s para 2,0 s.",
            now.copy(bellCapMinutes = 5) to "Campainha toca por até: de 10 min para 5 min.",
        )
        for ((file, words) in changed) {
            assertEquals(listOf(words), restoreChanges(now, file))
            assertEquals(emptyList(), restoreWarnings(now, file))
        }
        val warned = listOf(
            now.copy(yesNo = YesNoMapping.DOWN_YES) to
                "Atenção: o lugar do Sim e do Não muda. Hoje é Sim: em cima. Não: embaixo. Com o arquivo fica Sim: embaixo. Não: em cima. Mostre à pessoa.",
            now.copy(accessMode = AccessMode.TOUCH_ONLY) to "Atenção: o olhar deixa de escolher. Fica só o toque.",
        )
        for ((file, words) in warned) {
            assertEquals(emptyList(), restoreChanges(now, file))
            assertEquals(listOf(words), restoreWarnings(now, file))
        }
        // Campo novo em AppSettings precisa de uma linha aqui e no resumo.
        assertEquals(AppSettings().toString().count { it == '=' }, changed.size + warned.size)
        assertEquals(emptyList(), restoreChanges(now, now) + restoreWarnings(now, now))
    }

    @Test
    fun labelsUseCommaAndNameTheLimits() {
        assertEquals("1,0 s", dwellLabel(1_000))
        assertEquals("0,4 s (mínimo)", dwellLabel(400))
        assertEquals("4,0 s (máximo)", dwellLabel(4_000))
        assertEquals("normal", rateLabel(1f))
        assertEquals("1,3 ×", rateLabel(1.3f))
        assertEquals("1,5 × (máximo)", rateLabel(1.5f))
        assertEquals(
            listOf("normal", "mais aguda +2", "mais aguda +3 (máximo)", "mais grave −1", "mais grave −3 (mínimo)"),
            listOf(1f, 1.2f, 1.3f, 0.9f, 0.7f).map(::pitchLabel),
        )
    }
}
