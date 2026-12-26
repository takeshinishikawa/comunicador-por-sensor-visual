package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import kotlin.test.Test
import kotlin.test.assertEquals

class InvitesTest {
    private fun off(reason: GazeUnavailableReason) = AppUiState(AppScreen.PHRASES, gaze = GazeAvailability.Unavailable(reason))

    @Test
    fun invitesOnlyToWhatACaregiverCanFix() {
        assertEquals(InviteKind.ALLOW_CAMERA, inviteFor(off(GazeUnavailableReason.NO_PERMISSION), cameraBlocked = false))
        assertEquals(InviteKind.UNBLOCK_CAMERA, inviteFor(off(GazeUnavailableReason.NO_PERMISSION), cameraBlocked = true))
        assertEquals(InviteKind.CALIBRATE, inviteFor(off(GazeUnavailableReason.NOT_CALIBRATED), cameraBlocked = false))
        (GazeUnavailableReason.entries - GazeUnavailableReason.NO_PERMISSION - GazeUnavailableReason.NOT_CALIBRATED).forEach {
            assertEquals(null, inviteFor(off(it), cameraBlocked = false))
        }
        listOf(GazeAvailability.Starting, GazeAvailability.Available).forEach {
            assertEquals(null, inviteFor(AppUiState(AppScreen.PHRASES, gaze = it), cameraBlocked = false))
        }
    }

    @Test
    fun measurementReadsAsText() {
        val lines = GazeMeasurement(
            125_900, 7, 2, 1, medianVertical = 0.31f, medianHorizontal = 0.05f, centerShare = 0.494f, fps = 28.46f,
            medianVerticalUsed = 0.08f, centerShareUsed = 0.971f,
        ).lines()
        assertEquals("Tempo com o olhar valendo: 2 min 5 s", lines[0])
        assertEquals("Escolhas pelo olhar: 7; falas: 2; campainhas: 1", lines[1])
        assertEquals("Distância do meio (0 = meio, 1 = borda): vertical 0,31, horizontal 0,05", lines[2])
        assertEquals("Quadros perto do meio na vertical: 49%", lines[3])
        assertEquals("Depois da correção do descanso: vertical 0,08; perto do meio 97%", lines[4])
        assertEquals("Quadros por segundo: 28,5", lines[5])
        assertEquals("Depois da correção do descanso: vertical –; perto do meio –", GazeMeasurement().lines()[4])
        assertEquals("Quadros por segundo: –", GazeMeasurement().lines()[5])
    }

    @Test
    fun meterKeepsMediansAndSharesAndIgnoresClosedEyesForPosition() {
        val meter = GazeMeter()
        var ts = 0L
        listOf(0.1f, -0.3f, 0.41f, -0.41f, 0.9f).forEach { v -> repeat(20) { meter.onFrame(ts, 0.05f, v, v / 2); ts += 40_000_000L } }
        repeat(100) { meter.onFrame(ts, Float.NaN, Float.NaN, Float.NaN); ts += 40_000_000L }
        ts += 5_000_000_000L // o olhar não valia: não conta
        meter.onFrame(ts, 5f, -5f, -5f)
        val m = meter.summary()
        assertEquals(0.41f, m.medianVertical!!, 0.011f)
        assertEquals(0.05f, m.medianHorizontal!!, 0.011f)
        assertEquals(40f / 101, m.centerShare!!, 0.001f)
        assertEquals(0.21f, m.medianVerticalUsed!!, 0.011f)
        assertEquals(80f / 101, m.centerShareUsed!!, 0.001f)
        assertEquals(199 * 40L, m.gazeMillis)
        assertEquals(25f, m.fps!!, 0.01f)
    }
}
