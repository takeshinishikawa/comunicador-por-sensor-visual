package io.github.takeshinishikawa.comunicador.ui.screens

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O modo só vertical nas telas: o que ocupa cada lado, o que se alcança por toque e o que é avisado. */
class VerticalModeTest {
    private val three = AppSettings()
    private val vertical = AppSettings(directionMode = DirectionMode.TWO_VERTICAL)

    @Test
    fun noScreenPutsAnythingOnTheSidesAndTouchStillReachesAll() {
        for (mapping in YesNoMapping.entries) {
            val settings = vertical.copy(yesNo = mapping)
            val panel = slotsFor(AppUiState(AppScreen.QUICK_PANEL, settings = settings))
            val yes = if (mapping == YesNoMapping.DOWN_YES) Direction.DOWN else Direction.UP
            assertEquals(mapOf(yes to UiAction.Yes, opposite(yes) to UiAction.No), panel.associate { it.direction to it.action }, "$mapping")
            val words = if (yes == Direction.UP) "Sim: em cima. Não: embaixo." else "Sim: embaixo. Não: em cima."
            assertEquals(words, yesNoLabel(settings.panelYesNo), "os Ajustes dizem o que o painel mostra")
            assertEquals(mapping, three.copy(yesNo = mapping).panelYesNo)
        }
        val bar = barActions(AppScreen.QUICK_PANEL, vertical = true)
        assertEquals(listOf("Frases" to UiAction.Back, "Pausa" to UiAction.Pause, "Ajustes" to UiAction.OpenPace), bar)
        for (screen in AppScreen.entries - AppScreen.QUICK_PANEL) assertEquals(barActions(screen), barActions(screen, vertical = true), "$screen")
        assertEquals(listOf<Pair<String, UiAction>>("Ajustes" to UiAction.OpenPace), barActions(AppScreen.QUICK_PANEL))
    }

    private fun opposite(side: Direction) = if (side == Direction.UP) Direction.DOWN else Direction.UP

    @Test
    fun thePauseSaysWhatIsMissingToResumeAndOneTouchResumes() {
        for (title in listOf("Retomar: olhe para baixo duas vezes", "Retomar: olhe para o meio e para baixo de novo")) {
            val regions = listOf(Region(Direction.DOWN, title, listOf(RegionItem("@retomar", title))))
            val slots = slotsFor(AppUiState(AppScreen.PAUSE, regions, settings = vertical))
            assertEquals(listOf(Direction.UP to UiAction.RingBell, Direction.DOWN to UiAction.Resume), slots.map { it.direction to it.action })
            assertEquals(title, slots.last().title)
        }
    }

    @Test
    fun onlyAFailureOfJustTheSidesOffersTheMode() {
        fun offers(vararg weak: Direction, failed: Boolean = true) = offersVertical(CalibrationUi(null, "Fraco", failed, weak.toSet()))
        assertTrue(offers(Direction.LEFT) && offers(Direction.RIGHT) && offers(Direction.LEFT, Direction.RIGHT))
        assertFalse(offers() || offers(Direction.DOWN) || offers(Direction.LEFT, Direction.UP) || offers(Direction.LEFT, failed = false))
        assertFalse(offersVertical(null))
    }

    @Test
    fun restoringSaysBeforehandThatTheDirectionsChange() {
        assertEquals(listOf("Direções do olhar: de três lados para só cima e baixo."), restoreChanges(three, vertical))
        assertTrue(VERTICAL_WARNING in assertNotNull(restoreVerticalWarning(three, vertical)))
        assertEquals(listOf("Direções do olhar: de só cima e baixo para três lados."), restoreChanges(vertical, three))
        assertNull(restoreVerticalWarning(vertical, three))
        assertNull(restoreVerticalWarning(vertical, vertical))
        // Modo sem botão nos Ajustes não vem do arquivo, nem liga nem desliga nada.
        for (now in listOf(three, vertical)) for (mode in DirectionMode.entries - AppSettings.OFFERED_MODES) {
            val file = now.copy(directionMode = mode)
            assertEquals(emptyList(), restoreChanges(now, file))
            assertNull(restoreVerticalWarning(now, file))
        }
        assertEquals(AppSettings.OFFERED_MODES, DIRECTION_OPTIONS.map { it.second }.toSet())
    }

    /** O aviso do Sim e do Não fala do que muda já; o que só muda ao voltar a três lados é dito à parte, nunca calado. */
    @Test
    fun restoringSaysWhereYesAndNoReallyGo() {
        val sides = three.copy(yesNo = YesNoMapping.LEFT_YES)
        assertNull(restoreWarning(three, vertical.copy(yesNo = YesNoMapping.LEFT_YES)))
        assertTrue(restoreChanges(vertical, vertical.copy(yesNo = YesNoMapping.LEFT_YES)).single().startsWith("Sim e não, quando voltar a três lados"))
        assertTrue("fica Sim: em cima. Não: embaixo." in assertNotNull(restoreWarning(sides, vertical.copy(yesNo = YesNoMapping.LEFT_YES))))
        assertTrue("fica Sim: esquerda. Não: direita." in assertNotNull(restoreWarning(vertical, sides)))
    }
}
