package io.github.takeshinishikawa.comunicador.ui.designsystem

import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StatusLineTest {
    @Test
    fun everyReasonHasItsOwnTextWithWhatToDo() {
        val texts = GazeUnavailableReason.entries.map(::unavailableText)
        assertEquals(texts.size, texts.toSet().size)
        texts.forEach {
            assertTrue(it.startsWith("Olhar "), it)
            assertTrue("use " in it.lowercase() && "toque" in it, it)
            assertTrue(it.length <= 95, "longo demais para a faixa: $it")
        }
    }

    @Test
    fun bellGestureWinsOverUnavailableGazeWhichWinsOverTheRingingBell() {
        val noFace = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)
        assertTrue("campainha" in statusLine(noFace, holdingBell = true, bellActive = true).text)
        assertEquals(unavailableText(GazeUnavailableReason.NO_FACE), statusLine(noFace, holdingBell = false, bellActive = true).text)
        assertTrue("Silenciar" in statusLine(GazeAvailability.Available, holdingBell = false, bellActive = true).text)
    }

    @Test
    fun onlyAWorkingGazeIsDrawnAsOn() {
        assertTrue(statusLine(GazeAvailability.Available, holdingBell = false, bellActive = false).gazeOn)
        assertFalse(statusLine(GazeAvailability.Starting, holdingBell = false, bellActive = false).gazeOn)
        GazeUnavailableReason.entries.forEach {
            assertFalse(statusLine(GazeAvailability.Unavailable(it), holdingBell = false, bellActive = false).gazeOn)
        }
    }
}
