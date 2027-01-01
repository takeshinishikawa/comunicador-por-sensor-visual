package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O modo só vertical na sessão: painel que fecha sozinho, item Pausa e retomada em duas olhadas. */
class VerticalAccessTest {
    private val vertical = AppSettings(directionMode = DirectionMode.TWO_VERTICAL)
    private val off = GazeAvailability.Unavailable(GazeUnavailableReason.NO_FACE)

    private fun panel(settings: AppSettings = vertical) = SessionDriver(settings).apply { touch(UiAction.OpenQuickPanel) }
    private fun paused(settings: AppSettings = vertical) = SessionDriver(settings).apply { touch(UiAction.Pause) }

    private fun SessionDriver.sides() = state.regions.associate { it.direction to it.items.map { item -> item.id } }

    /** Quanto o painel fica aberto com a pessoa olhando para [at]. */
    private fun SessionDriver.millisOpen(at: Direction = Direction.CENTER, limit: Long = 60_000): Long {
        val start = frameNanos
        while (state.screen == AppScreen.QUICK_PANEL && frameNanos - start < limit * 1_000_000L) frame(at)
        return (frameNanos - start) / 1_000_000L
    }

    /** Uma olhada inteira para baixo, na Pausa, com o meio antes. */
    private fun SessionDriver.lookDown() {
        center()
        look(Direction.DOWN, 1_600)
    }

    @Test
    fun thePanelHasOnlyYesAndNoWhateverTheSetting() {
        for (mapping in YesNoMapping.entries) {
            val d = panel(vertical.copy(yesNo = mapping))
            val yes = if (mapping == YesNoMapping.DOWN_YES) Direction.DOWN else Direction.UP
            val no = if (yes == Direction.UP) Direction.DOWN else Direction.UP
            assertEquals(mapOf(yes to listOf("@sim"), no to listOf("@nao")), d.sides(), "$mapping")
            d.center()
            assertTrue(AppEffect.Speak("Sim") in d.look(yes, 1_050), "$mapping")
            d.finishSpeech()
            d.center()
            assertTrue(AppEffect.Speak("Não") in d.look(no, 1_050), "$mapping")
            assertEquals(mapping, d.state.settings.yesNo, "o ajuste gravado não muda")
        }
    }

    @Test
    fun thePanelClosesAfterFifteenSecondsAndOnlyInThisMode() {
        assertTrue(panel().millisOpen() in 14_900L..15_200L)
        for (mode in DirectionMode.entries - DirectionMode.TWO_VERTICAL) {
            assertTrue(panel(AppSettings(directionMode = mode)).millisOpen(limit = 120_000) >= 120_000, "$mode")
        }
    }

    /** Volta ao nível em que a pessoa estava, e o olhar tem de passar pelo meio antes de escolher algo ali. */
    @Test
    fun itGoesBackToTheSameLevelAndTheGazeStartsOver() {
        val d = SessionDriver(vertical)
        d.touch(UiAction.SelectItem("c"))
        val before = d.state.regions
        d.touch(UiAction.OpenQuickPanel)
        d.millisOpen()
        assertEquals(AppScreen.PHRASES to before, d.state.screen to d.state.regions)
        assertFalse(d.state.progress.armed)
        assertTrue(d.look(Direction.DOWN, 3_000).isEmpty())
    }

    @Test
    fun theDeadlineStartsOverAtEachAnswerAndWaitsForTheVoice() {
        val d = panel()
        d.center(12_000)
        assertTrue(AppEffect.Speak("Não") in d.look(Direction.DOWN, 1_100))
        d.center(14_000) // a fala demora: abaixo do limite de uma fala sem notícia
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.finishSpeech()
        assertTrue(d.millisOpen() in 14_900L..15_200L)

        val touched = panel()
        touched.center(12_000)
        touched.touch(UiAction.Yes)
        touched.finishSpeech()
        assertTrue(touched.millisOpen() in 14_900L..15_200L)
    }

    /** Fala que nunca dá notícia: a sessão a abandona, e o prazo anda depois disso. */
    @Test
    fun aVoiceThatNeverEndsDoesNotHoldThePanelForever() {
        val d = panel()
        d.touch(UiAction.Yes)
        assertTrue(d.millisOpen() in 30_000L..33_000L)
        assertEquals("Sim", d.state.highlightText)
    }

    @Test
    fun theDeadlineOnlyRunsWhileTheGazeCounts() {
        val d = panel()
        d.center(10_000)
        d.session.onGazeAvailability(off)
        d.center(20_000)
        d.ticks(20_000)
        d.session.onGazeAvailability(GazeAvailability.Available)
        d.look(Direction.UNKNOWN, 20_000) // olhos fechados
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        assertTrue(d.millisOpen() in 4_800L..5_300L)

        val touch = panel(vertical.copy(accessMode = AccessMode.TOUCH_ONLY))
        touch.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY))
        assertTrue(touch.millisOpen() >= 60_000)
    }

    /** Conferindo o centro os quadros não chegam à sessão: o prazo anda pelo relógio. Celular fora do lugar, fala e app parado não contam. */
    @Test
    fun theDeadlineAlsoRunsWhileTheCenterIsBeingChecked() {
        val check = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)
        val d = panel()
        d.center(10_000)
        d.session.onGazeAvailability(check)
        d.ticks(4_500)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.ticks(1_000)
        assertEquals(AppScreen.PHRASES, d.state.screen)

        val still = panel()
        still.session.onGazeAvailability(GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE))
        still.ticks(20_000)
        still.session.onGazeAvailability(check)
        still.touch(UiAction.Yes)
        still.ticks(14_500) // a voz ainda fala
        still.finishSpeech()
        still.clock.advanceMillis(20_000) // app parado
        still.ticks(14_500)
        assertEquals(AppScreen.QUICK_PANEL, still.state.screen)
        still.ticks(1_000)
        assertEquals(AppScreen.PHRASES, still.state.screen)

        val three = panel(AppSettings())
        three.session.onGazeAvailability(check)
        three.ticks(60_000)
        assertEquals(AppScreen.QUICK_PANEL, three.state.screen)
    }

    /** Quem começou a responder no fim do prazo responde; o olhar fraco, que enche e nunca escolhe, não segura o painel. */
    @Test
    fun anAnswerOnItsWayIsNotCutButAWeakLookDoesNotHoldThePanel() {
        val d = panel()
        d.center(14_500)
        assertTrue(AppEffect.Speak("Não") in d.look(Direction.DOWN, 1_100))

        val weak = panel()
        weak.center(14_500)
        val start = weak.frameNanos
        while (weak.state.screen == AppScreen.QUICK_PANEL) {
            assertTrue(weak.frame(Direction.DOWN, 0.6f).none { it is AppEffect.Speak })
            assertTrue(weak.frameNanos - start < 3_000_000_000L, "preso")
        }
    }

    /** O painel nunca corta o CIMA a caminho da campainha, venha o prazo em que ponto vier. */
    @Test
    fun theDeadlineNeverCutsTheBell() {
        for (wait in 12_000L..15_000L step 250L) for (strength in listOf(1f, 0.8f)) {
            val d = panel()
            d.center(wait)
            if (d.state.screen != AppScreen.QUICK_PANEL) continue
            val out = ArrayList<AppEffect>()
            repeat(200) {
                out += d.frame(Direction.UP, strength)
                if (d.state.speaking != null) d.finishSpeech()
            }
            assertTrue(AppEffect.RingBell in out, "aos $wait, força $strength: $out")
        }
    }

    /** Hoje a resposta que CIMA dá no caminho já recomeça o prazo; a regra vale também sem ela. */
    @Test
    fun theDeadlineWaitsForTheBellEvenWithoutAnAnswerOnTheWay() {
        val access = VerticalAccess()
        var now = 0L
        fun over(ringing: Boolean) = access.panelIsOver(GazeSample(now.also { now += FRAME_NANOS }, Direction.UP, 1f), speaking = false, ringing, choosing = false, 1_000)
        repeat(600) { assertFalse(over(ringing = true)) }
        assertTrue(over(ringing = false))
    }

    @Test
    fun pausaIsTheLastPhraseOnlyInThisModeAndOnlyInTheNavigation() {
        val d = SessionDriver(vertical)
        assertEquals("@pausa", d.state.regions.flatMap { it.items }.last().id)
        for (mode in DirectionMode.entries - DirectionMode.TWO_VERTICAL) {
            assertTrue(SessionDriver(AppSettings(directionMode = mode)).state.regions.none { r -> r.items.any { it.id == "@pausa" } }, "$mode")
        }
        d.touch(UiAction.SelectItem("c"))
        assertTrue(d.state.regions.none { r -> r.items.any { it.id == "@pausa" } }, "dentro de um grupo")
        d.session.onPhraseStorage(PhraseStorage.READY)
        d.touch(UiAction.OpenPace)
        d.touch(UiAction.OpenPhraseEditor)
        assertEquals(testTree.root.children.map { it.id }, assertNotNull(d.state.editor).items.map { it.id })
    }

    @Test
    fun theGazePausesByThePhrasesAndResumesLookingDownTwice() {
        val d = SessionDriver(vertical)
        var looks = 0
        while (d.state.screen == AppScreen.PHRASES) {
            val side = d.state.regions.single { r -> r.items.any { it.id == "@pausa" } }.direction
            d.center()
            assertTrue(d.look(side, 1_050).none { it is AppEffect.Speak })
            assertTrue(++looks < 6)
        }
        assertEquals(AppScreen.PAUSE, d.state.screen)
        assertEquals(mapOf(Direction.DOWN to listOf("@retomar")), d.sides())
        val first = d.state.regions
        d.center()
        assertEquals(listOf(SELECTED), d.look(Direction.DOWN, 1_600).distinct(), "a primeira dá sinal sonoro")
        assertEquals(AppScreen.PAUSE, d.state.screen)
        assertTrue(d.state.regions != first, "e visível: o texto muda")
        assertEquals(Direction.DOWN to 0.5f, d.state.progress.let { it.direction to it.fraction })
        d.lookDown()
        assertEquals(AppScreen.PHRASES, d.state.screen)
        assertTrue(d.state.breadcrumb.isEmpty())
    }

    /** Segurar BAIXO não conta duas vezes, e a segunda tarde demais é outra primeira. */
    @Test
    fun theTwoLooksNeedTheMiddleBetweenThemAndCannotBeFarApart() {
        val held = paused()
        held.center()
        held.look(Direction.DOWN, 20_000)
        assertEquals(AppScreen.PAUSE, held.state.screen)

        val late = paused()
        late.lookDown()
        assertEquals(0.5f, late.state.progress.fraction)
        late.center(5_200)
        assertEquals(0f, late.state.progress.fraction)
        late.look(Direction.DOWN, 1_600)
        assertEquals(AppScreen.PAUSE to 0.5f, late.state.screen to late.state.progress.fraction)
        late.lookDown()
        assertEquals(AppScreen.PHRASES, late.state.screen)
    }

    /** No ritmo mais calmo cada olhada dura 6 s: a segunda, começada a tempo, termina. */
    @Test
    fun theSlowestPaceStillResumes() {
        val d = paused(vertical.copy(dwellMillis = 4_000))
        repeat(2) {
            d.center(600)
            d.look(Direction.DOWN, 6_100)
        }
        assertEquals(AppScreen.PHRASES, d.state.screen)
    }

    @Test
    fun whatInterruptsTheGazeForgetsTheFirstLook() {
        val interruptions = mapOf<String, SessionDriver.() -> Unit>(
            "toque" to { touch(UiAction.SilenceBell) },
            "rosto perdido" to {
                session.onGazeAvailability(off)
                session.onGazeAvailability(GazeAvailability.Available)
            },
            "câmera parada" to { ticks(1_000) },
        )
        for ((name, interrupt) in interruptions) {
            val d = paused()
            d.lookDown()
            val waiting = d.state.regions
            interrupt(d)
            assertTrue(d.state.regions != waiting, name)
            assertEquals(0f, d.state.progress.fraction, name)
            d.lookDown()
            assertEquals(AppScreen.PAUSE, d.state.screen, name)
        }
    }

    @Test
    fun lookingUpInThePauseIsOnlyTheBell() {
        val d = paused()
        d.center()
        val out = d.look(Direction.UP, 5_000)
        assertEquals(listOf<AppEffect>(AppEffect.RingBell), out)
        assertEquals(AppScreen.PAUSE, d.state.screen)
        // Entre as duas olhadas também.
        d.session.onBell(BellState(BellPhase.SILENT_WAIT, 1L))
        d.lookDown()
        d.center()
        assertEquals(listOf<AppEffect>(AppEffect.RingBell), d.look(Direction.UP, 3_500).distinct())
        assertEquals(AppScreen.PAUSE, d.state.screen)
    }

    @Test
    fun oneTouchStillReachesEverything() {
        val d = panel()
        for ((action, screen) in listOf(
            UiAction.Back to AppScreen.PHRASES, UiAction.SelectItem("@pausa") to AppScreen.PAUSE, UiAction.Resume to AppScreen.PHRASES,
            UiAction.Pause to AppScreen.PAUSE, UiAction.SelectItem("@retomar") to AppScreen.PHRASES,
            UiAction.OpenQuickPanel to AppScreen.QUICK_PANEL, UiAction.Pause to AppScreen.PAUSE, UiAction.Resume to AppScreen.PHRASES,
            UiAction.OpenPace to AppScreen.PACE, UiAction.Back to AppScreen.PHRASES,
        )) {
            d.touch(action)
            assertEquals(screen, d.state.screen, "$action")
        }
    }

    /** Trocar o modo com a Pausa ou o painel abertos: as regiões são as do modo novo, e nada fica sem saída. */
    @Test
    fun changingTheModeOnAnyScreenRebuildsIt() {
        val d = paused()
        d.lookDown()
        d.session.onSettings(AppSettings())
        assertEquals(mapOf(Direction.RIGHT to listOf("@retomar")), d.sides())
        assertNull(d.state.progress.direction)
        d.session.onSettings(vertical)
        assertEquals(mapOf(Direction.DOWN to listOf("@retomar")), d.sides())
        assertEquals(0f, d.state.progress.fraction)
        d.touch(UiAction.OpenQuickPanel)
        assertEquals(setOf(Direction.UP, Direction.DOWN), d.sides().keys)
        d.session.onSettings(AppSettings())
        assertEquals(4, d.sides().size)
    }
}
