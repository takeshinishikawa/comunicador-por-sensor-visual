package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.BellHold
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Draft
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.SelectionProgress
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlotsTest {
    private val pain = Region(Direction.LEFT, "Corpo", listOf(RegionItem("dor", "Dor"), RegionItem("frio", "Frio")))
    private fun phrases(regions: List<Region>, path: List<String> = emptyList()) =
        AppUiState(AppScreen.PHRASES, regions = regions, breadcrumb = path)

    @Test
    fun yesFollowsTheSettingAndNoIsAlwaysTheOppositeSide() {
        val expected = mapOf(
            YesNoMapping.UP_YES to (Direction.UP to Direction.DOWN),
            YesNoMapping.DOWN_YES to (Direction.DOWN to Direction.UP),
            YesNoMapping.LEFT_YES to (Direction.LEFT to Direction.RIGHT),
            YesNoMapping.RIGHT_YES to (Direction.RIGHT to Direction.LEFT),
        )
        YesNoMapping.entries.forEach { mapping ->
            val byAction = quickPanelSlots(mapping).associateBy { it.action }
            assertEquals(expected.getValue(mapping), byAction.getValue(UiAction.Yes).direction to byAction.getValue(UiAction.No).direction)
            assertEquals("Sim", byAction.getValue(UiAction.Yes).title)
            assertEquals("Não", byAction.getValue(UiAction.No).title)
            assertEquals(setOf(UiAction.Yes, UiAction.No, UiAction.Back, UiAction.Pause), byAction.keys)
            assertEquals(4, quickPanelSlots(mapping).map { it.direction }.toSet().size, "dois no mesmo lado em $mapping")
        }
    }

    @Test
    fun defaultQuickPanelReturnsOnTheLeftAndPausesOnTheRight() {
        val byDirection = quickPanelSlots(YesNoMapping.UP_YES).associate { it.direction to it.action }
        assertEquals(UiAction.Back, byDirection[Direction.LEFT])
        assertEquals(UiAction.Pause, byDirection[Direction.RIGHT])
    }

    @Test
    fun pauseOffersOnlyResumeAndTheBell() {
        // Também com a campainha ativa: o olhar não silencia, então o cartão de CIMA não promete isso.
        for (phase in BellPhase.entries) {
            val slots = slotsFor(AppUiState(AppScreen.PAUSE, bell = BellState(phase, 1L.takeIf { phase != BellPhase.IDLE })))
            assertEquals(listOf(Direction.UP to UiAction.RingBell, Direction.RIGHT to UiAction.Resume), slots.map { it.direction to it.action }, "$phase")
        }
        assertTrue(barActions(AppScreen.PAUSE).isEmpty())
    }

    @Test
    fun backShowsOnlyWithALevelOpenAndNeverTwice() {
        assertTrue(slotsFor(phrases(listOf(pain))).none { it.direction == Direction.DOWN })
        assertEquals(UiAction.Back, slotsFor(phrases(listOf(pain), listOf("Corpo"))).single { it.direction == Direction.DOWN }.action)
        val ownBack = Region(Direction.DOWN, "", emptyList())
        val slot = slotsFor(phrases(listOf(pain, ownBack), listOf("Corpo"))).single { it.direction == Direction.DOWN }
        assertEquals("Voltar", slot.title)
        assertEquals(UiAction.SelectRegion(Direction.DOWN), slot.action)
    }

    /** A forma que a sessão manda dentro de um nível: "Voltar" é um item de BAIXO. */
    @Test
    fun theSessionsOwnBackIsTheSmallCardAndTheOnlyOne() {
        val state = phrases(listOf(pain.copy(title = ""), Region(Direction.DOWN, "Voltar", listOf(RegionItem("@voltar", "Voltar")))), listOf("Corpo"))
        val down = slotsFor(state).single { it.direction == Direction.DOWN }
        assertTrue(down.small)
        assertEquals("Voltar", down.title)
        assertFalse(needsBackButton(state))

        val lonePhrase = Region(Direction.DOWN, "Dor", listOf(RegionItem("dor", "Dor")))
        assertFalse(slotsFor(phrases(listOf(lonePhrase))).single().small, "uma frase sozinha embaixo não é Voltar")
        assertTrue(needsBackButton(phrases(listOf(lonePhrase), listOf("Corpo"))))

        val backInTheRight = pain.copy(direction = Direction.RIGHT, items = pain.items + RegionItem("@voltar", "Voltar"))
        assertEquals(1, slotsFor(phrases(listOf(pain, backInTheRight), listOf("Corpo"))).count { slot -> slot.title == "Voltar" || slot.items.any { it.label == "Voltar" } })
    }

    @Test
    fun backMovesToItsOwnButtonWhenTheBottomHasItems() {
        val busy = pain.copy(direction = Direction.DOWN)
        assertTrue(needsBackButton(phrases(listOf(busy), listOf("Corpo"))))
        assertFalse(needsBackButton(phrases(listOf(busy))))
        assertFalse(needsBackButton(phrases(listOf(pain), listOf("Corpo"))))
    }

    @Test
    fun theKeyboardShowsItsOwnRegionsAndLeavesOnlyByItsButton() {
        val regions = listOf(
            Region(Direction.LEFT, "", listOf(RegionItem("tecla:a", "a"), RegionItem("tecla:b", "b"))),
            Region(Direction.DOWN, "Voltar", listOf(RegionItem("@acima", "Voltar"))),
        )
        val slots = slotsFor(AppUiState(AppScreen.KEYBOARD, regions, draft = Draft("oi", spoken = false)))
        assertEquals(regions.map { it.items }, slots.map { it.items })
        assertEquals(listOf<UiAction>(UiAction.SelectRegion(Direction.LEFT), UiAction.SelectRegion(Direction.DOWN)), slots.map { it.action })
        assertEquals(listOf("Frases" to UiAction.Back, "Pausa" to UiAction.Pause), barActions(AppScreen.KEYBOARD))
    }

    @Test
    fun noticeLeavesOnlyWhenTheUseReallyStarts() {
        val rest = phrases(listOf(pain))
        assertFalse(hasStarted(rest))
        assertFalse(hasStarted(rest.copy(progress = SelectionProgress(Direction.LEFT, 0.2f, armed = true))))
        assertTrue(hasStarted(rest.copy(progress = SelectionProgress(Direction.LEFT, 0.25f, armed = true))))
        assertTrue(hasStarted(rest.copy(bellHold = BellHold(0f))))
        assertTrue(hasStarted(rest.copy(speaking = "Água")))
        assertTrue(hasStarted(rest.copy(highlightText = "Água")))
        assertFalse(hasStarted(AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(null, "Vamos começar"))))
        assertTrue(hasStarted(AppUiState(AppScreen.CALIBRATION, calibration = CalibrationUi(Direction.CENTER, "Olhe"))))
    }
}
