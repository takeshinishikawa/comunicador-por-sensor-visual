package io.github.takeshinishikawa.comunicador.wiring

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibleScreensTest {
    @Test
    fun theOldScreenLeavingAfterTheNewOneArrivedKeepsTheAppInFront() {
        val screens = VisibleScreens()
        assertTrue(screens.update("antiga", true))
        assertTrue(screens.update("nova", true))
        assertTrue(screens.update("antiga", false))
        assertFalse(screens.update("nova", false))
    }

    @Test
    fun repeatedNewsDoesNotLeaveAScreenBehind() {
        val screens = VisibleScreens()
        repeat(2) { screens.update("a", true) }
        assertFalse(screens.update("a", false))
        assertFalse(screens.update("a", false))
        assertTrue(screens.update("a", true))
    }
}
