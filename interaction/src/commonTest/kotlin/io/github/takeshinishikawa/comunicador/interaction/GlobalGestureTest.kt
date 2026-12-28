package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction.CENTER
import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UNKNOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Cima sustentado (TK-088) por estado da sessão. */
class GlobalGestureTest {
    private val frame = FRAME_NANOS / 1_000_000L + 1

    private fun assertMillis(expected: Long, actual: Long?) {
        assertNotNull(actual, "não saiu")
        assertTrue(actual in expected..expected + frame, "saiu em $actual ms, esperado $expected")
    }

    private fun SessionDriver.millisToBell(): Long? = millisUntil(UP) { it == AppEffect.RingBell }

    @Test
    fun opensThePanelThenRingsWithProgress() {
        val d = SessionDriver()
        d.center()
        assertMillis(1_000, d.millisUntil(UP) { it == SELECTED }) // escolha comum: abriu D
        assertEquals(listOf("D"), d.state.breadcrumb)
        assertNull(d.state.bellHold)
        assertMillis(1_000 - frame, d.millisUntil(UP) { it == SELECTED })
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.look(UP, 500)
        assertEquals(0.5f, checkNotNull(d.state.bellHold).fraction, 0.06f)
        val effects = d.look(UP, 600)
        assertEquals(1, effects.count { it == AppEffect.RingBell })
        assertTrue(d.look(UP, 10_000).none { it == AppEffect.RingBell || it is AppEffect.Speak }, "um gesto toca uma vez e não responde Sim")
        d.touch(UiAction.Back)
        assertEquals(emptyList(), d.state.breadcrumb, "o nível das frases é o de antes do gesto")
    }

    @Test
    fun aLaterGestureDoesNotUndoAnOlderChoiceUp() {
        val two = PhraseNode("d", "D", children = listOf(leaf("d1"), leaf("d2"))) // dentro de D, CIMA não tem função
        val d = SessionDriver(tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(leaf("a"), leaf("b"), two))))
        d.center()
        d.look(UP, 1_100)
        assertEquals(listOf("D"), d.state.breadcrumb)
        d.center()
        d.look(UP, 2_100)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.touch(UiAction.Back)
        assertEquals(listOf("D"), d.state.breadcrumb)
    }

    @Test
    fun lookingAwayCancels() {
        for (away in listOf(CENTER, LEFT, DOWN)) {
            val d = SessionDriver()
            d.center()
            d.look(UP, 2_800)
            assertNotNull(d.state.bellHold)
            d.frame(away)
            assertNull(d.state.bellHold)
            assertFalse(AppEffect.RingBell in d.look(UP, 1_000))
        }
    }

    @Test
    fun timesFollowTheSettings() {
        for ((dwell, hold) in listOf(400L to 1_000L, 1_000L to 4_000L, 2_000L to 2_000L)) {
            for (screen in listOf(UiAction.Back, UiAction.OpenQuickPanel)) {
                val d = SessionDriver(AppSettings(dwellMillis = dwell, bellHoldMillis = hold))
                d.touch(screen)
                d.center()
                // No Painel este olhar falou "Sim" no caminho.
                val spoke = if (screen == UiAction.OpenQuickPanel) GlobalCommandLayer.SPOKE_EXTRA_MILLIS else 0L
                assertMillis(dwell + 1_000 + hold + spoke, d.millisToBell())
            }
        }
    }

    /** Quem espera a voz do "Sim" acabar para soltar o olhar não chama ninguém; quem segura mais 1 s chama, com a barra andando até lá. */
    @Test
    fun theLookThatSpokeNeedsOneMoreSecondAndOnlyThatLook() {
        val d = SessionDriver()
        d.touch(UiAction.OpenQuickPanel)
        d.center()
        assertMillis(1_000, d.millisUntil(UP) { it is AppEffect.Speak })
        d.look(UP, 1_100)
        d.finishSpeech()
        val bar = listOf(700L, 1_100L).map { d.look(UP, it).also { e -> assertEquals(emptyList(), e) }; checkNotNull(d.state.bellHold).fraction }
        assertEquals(0.4f, bar[0], 0.06f)
        assertEquals(0.95f, bar[1], 0.06f)
        assertTrue(AppEffect.RingBell in d.look(UP, 200))
        // Já respondeu e soltou: o olhar seguinte é outro.
        val e = SessionDriver()
        e.touch(UiAction.OpenQuickPanel)
        e.center()
        e.look(DOWN, 1_100)
        e.center()
        assertMillis(3_000, e.millisToBell())
    }

    /** Pedir o meio para o olhar: não pode sair com a campainha a caminho, por mais longa que ela seja. */
    @Test
    fun theCenterIsNeverAskedOnTheWayToTheBell() {
        for (screen in listOf(UiAction.Back, UiAction.OpenQuickPanel, UiAction.Pause)) {
            val d = SessionDriver(AppSettings(dwellMillis = 2_000, bellHoldMillis = 4_000))
            d.touch(screen)
            d.center()
            var asked = false
            assertNotNull(d.millisUntil(UP) { asked = asked || it == LOOK_AT_CENTER; it == AppEffect.RingBell })
            assertFalse(asked, "$screen")
        }
    }

    @Test
    fun ringsFromPauseWithoutLeavingIt() {
        val d = SessionDriver()
        d.touch(UiAction.Pause)
        d.center()
        assertMillis(2_700, d.millisToBell())
        assertEquals(AppScreen.PAUSE, d.state.screen)
    }

    @Test
    fun ringsInTouchOnlyAndNothingElseHappens() {
        val d = SessionDriver(AppSettings(accessMode = AccessMode.TOUCH_ONLY), available = false)
        d.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY))
        d.center()
        for (side in listOf(LEFT, RIGHT, DOWN)) assertEquals(emptyList(), d.look(side, 3_000) + d.center())
        assertMillis(3_000, d.millisToBell())
        assertEquals(AppScreen.PHRASES, d.state.screen)
    }

    @Test
    fun ringsWhileSpeaking() {
        val d = SessionDriver()
        d.touch(UiAction.SelectItem("a"))
        d.center()
        assertMillis(3_000, d.millisToBell())
    }

    @Test
    fun opensThePanelAndRingsFromThePaceScreen() {
        val d = SessionDriver()
        d.touch(UiAction.OpenPace)
        d.center()
        assertMillis(2_000, d.millisUntil(UP) { it == SELECTED })
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        assertMillis(1_000 - frame, d.millisToBell())
        d.center()
        d.look(LEFT, 1_050)
        assertEquals(AppScreen.PHRASES, d.state.screen, "quem ficou na tela do cuidador volta às frases só com o olhar")
    }

    /** Com 2 frases na raiz CIMA não tem função ali; o tempo já olhado não pode virar "Sim" quando o Painel abre. */
    @Test
    fun theGazeThatOpenedThePanelNeverAnswersIt() {
        val d = SessionDriver(tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(leaf("a"), leaf("b")))))
        d.center()
        assertMillis(2_000, d.millisUntil(UP) { it == SELECTED })
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        assertEquals(listOf<AppEffect>(AppEffect.RingBell), d.look(UP, 3_900))
        assertNull(d.state.speaking)
    }

    @Test
    fun gazeIsIgnoredWhileCalibratingOrUnavailable() {
        val d = SessionDriver()
        d.session.onCalibration(CalibrationUi(UP, "Olhe para cima"))
        d.center()
        assertEquals(emptyList(), d.look(UP, 10_000))
        val e = SessionDriver(available = false)
        e.center()
        assertEquals(emptyList(), e.look(UP, 10_000))
        e.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.NOT_CALIBRATED))
        assertEquals(emptyList(), e.look(UP, 10_000))
    }

    @Test
    fun restingWithTheEyesUpNeverRings() {
        val d = SessionDriver()
        assertFalse(AppEffect.RingBell in d.look(UP, 60_000), "nunca passou pelo centro")
        val weak = SessionDriver()
        weak.center()
        assertEquals(emptyList(), weak.look(UP, 3_900, strength = 0.65f), "fraco: acima do limiar do estimador, abaixo de um olhar de propósito")
    }

    @Test
    fun blinkFreezesTheGestureEvenWhenTheEstimatorRestarts() {
        val d = SessionDriver()
        d.touch(UiAction.Pause)
        d.center()
        d.look(UP, 1_500) // 45 quadros = 1.485 ms
        d.look(UNKNOWN, 400)
        d.look(CENTER, 165) // o estimador recomeça do centro após fechamento longo
        assertMillis(2_700 - 1_485, d.millisToBell())
    }

    @Test
    fun doesNotRingAgainWhileCallingNorWhenSilencedUnderTheSameGaze() {
        val d = SessionDriver()
        d.touch(UiAction.OpenQuickPanel)
        d.session.onBell(BellState(BellPhase.RINGING, 5L))
        d.center()
        assertFalse(AppEffect.RingBell in d.look(UP, 5_000))
        d.session.onBell(BellState(BellPhase.SILENCED, 5L))
        assertFalse(AppEffect.RingBell in d.look(UP, 5_000))
        d.finishSpeech()
        d.center()
        assertTrue(AppEffect.RingBell in d.look(UP, 4_200), "depois de sair do lado, chama de novo")
    }

    @Test
    fun callsAgainBetweenRepetitionsButOncePerGesture() {
        val d = SessionDriver()
        d.touch(UiAction.Pause)
        d.center()
        assertMillis(2_700, d.millisToBell())
        d.session.onBell(BellState(BellPhase.RINGING, 5L))
        assertFalse(AppEffect.RingBell in d.look(UP, 3_900))
        d.session.onBell(BellState(BellPhase.SILENT_WAIT, 5L))
        assertFalse(AppEffect.RingBell in d.look(UP, 3_900), "o gesto que já tocou não toca de novo")

        d.center()
        d.look(UP, 2_000)
        assertNotNull(d.state.bellHold, "entre repetições o progresso aparece")
        assertEquals(1, d.look(UP, 3_900).count { it == AppEffect.RingBell })
    }

    @Test
    fun panelStillOpensWhileTheBellIsRinging() {
        val d = SessionDriver()
        d.session.onBell(BellState(BellPhase.RINGING, 5L))
        d.center()
        d.look(UP, 2_100)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
    }
}
