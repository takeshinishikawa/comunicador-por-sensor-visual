package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AccessMode
import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.KeyStep
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import io.github.takeshinishikawa.comunicador.core.testing.FakeKeyboard
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CalibrationUi
import io.github.takeshinishikawa.comunicador.core.ui.Draft
import io.github.takeshinishikawa.comunicador.core.ui.Region
import io.github.takeshinishikawa.comunicador.core.ui.RegionItem
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O teclado dentro da sessão (TK-165, TK-169), com [FakeKeyboard]: o de verdade é testado em `:communication`. */
class KeyboardSessionTest {
    private val write = PhraseNode("escrever", "Escrever", opensKeyboard = true)

    /** ESQUERDA = a · DIREITA = Escrever · CIMA = b. */
    private val tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(leaf("a"), write, leaf("b"))))

    private fun driver(settings: AppSettings = AppSettings(), keyboard: Keyboard? = FakeKeyboard(), tree: PhraseTree = this.tree) =
        SessionDriver(settings, tree, keyboard = keyboard)

    private fun writing(text: String = "ab", settings: AppSettings = AppSettings()) =
        driver(settings, FakeKeyboard(text)).apply { touch(UiAction.OpenKeyboard) }

    /** Do centro até [direction], o bastante para uma escolha e pouco para o gesto da campainha. */
    private fun SessionDriver.choose(direction: Direction): List<AppEffect> = center() + look(direction, 1_100)

    private val SessionDriver.text get() = state.draft?.text

    private fun learned(effects: List<AppEffect>) = effects.filterIsInstance<AppEffect.LearnPhrase>().map { it.text }

    @Test
    fun writesSpeaksAndLeavesByGazeAlone() {
        for (mode in listOf(DirectionMode.THREE, DirectionMode.FOUR)) {
            val d = driver(AppSettings(directionMode = mode))
            assertNull(d.state.draft)
            assertEquals(listOf(SELECTED), d.choose(RIGHT))
            assertEquals(AppScreen.KEYBOARD, d.state.screen)
            assertEquals(Draft("", spoken = false), d.state.draft)
            assertEquals(listOf(LEFT, UP, RIGHT, DOWN), d.state.regions.map { it.direction })
            d.choose(LEFT)
            assertEquals(listOf(SELECTED), d.choose(UP), "escolher letra confirma com o som curto")
            assertEquals("b", d.text)
            d.choose(RIGHT)
            assertEquals("bsol", d.text)
            d.choose(DOWN)
            assertEquals(listOf<AppEffect>(AppEffect.Speak("bsol")), d.choose(LEFT))
            assertEquals("bsol", d.state.speaking)
            assertEquals(listOf<AppEffect>(AppEffect.LearnPhrase("bsol")), d.finishSpeech())
            assertEquals(AppScreen.KEYBOARD, d.state.screen, "o texto continua na tela")
            assertEquals(Draft("bsol", spoken = true), d.state.draft)
            repeat(4) {
                d.choose(DOWN)
                d.choose(RIGHT)
            }
            assertEquals("", d.text)
            d.choose(DOWN)
            d.choose(LEFT)
            assertEquals(AppScreen.PHRASES, d.state.screen)
            assertNull(d.state.draft)
        }
    }

    @Test
    fun theItemHidesWithoutAKeyboardAndInTwoDirections() {
        val cases = listOf(
            driver(keyboard = null), driver(AppSettings(directionMode = DirectionMode.TWO_VERTICAL)),
            driver(AppSettings(directionMode = DirectionMode.TWO_HORIZONTAL)),
        )
        for (d in cases) {
            assertEquals(listOf("a", "b"), d.state.regions.flatMap { it.items }.map { it.id })
            d.touch(UiAction.OpenKeyboard)
            d.touch(UiAction.SelectItem("escrever"))
            assertEquals(AppScreen.PHRASES, d.state.screen)
        }
    }

    @Test
    fun changingToTwoDirectionsLeavesTheKeyboard() {
        val d = writing()
        d.session.onSettings(AppSettings(directionMode = DirectionMode.TWO_VERTICAL))
        assertEquals(AppScreen.PHRASES, d.state.screen)
        assertTrue(d.state.regions.flatMap { it.items }.none { it.id == "escrever" })
        d.touch(UiAction.Pause)
        d.touch(UiAction.Resume)
        assertEquals(AppScreen.PHRASES, d.state.screen)
        d.session.onSettings(AppSettings())
        d.touch(UiAction.OpenKeyboard)
        assertEquals("ab", d.text)
    }

    @Test
    fun theDraftSurvivesEveryRoundTrip() {
        val calibrate = listOf(CalibrationUi(UP, "Olhe"), null)
        val trips = mapOf<String, (SessionDriver) -> Unit>(
            "frases pelo botão" to { it.touch(UiAction.Back) },
            "frase falada" to { it.touch(UiAction.Back); it.touch(UiAction.SelectItem("a")); it.finishSpeech() },
            "painel com resposta" to { it.touch(UiAction.OpenQuickPanel); it.touch(UiAction.Yes); it.finishSpeech(); it.touch(UiAction.Back) },
            "ritmo" to { it.touch(UiAction.OpenPace); it.touch(UiAction.UpdateSettings(AppSettings(dwellMillis = 700))); it.touch(UiAction.Back) },
            "frases novas" to { it.session.onPhrases(testTree) },
            "aviso de rosto" to { d -> d.look(Direction.UNKNOWN, 2_000) },
        )
        trips.forEach { (name, trip) ->
            val d = writing()
            d.touch(UiAction.SelectRegion(LEFT))
            trip(d)
            if (d.state.screen != AppScreen.KEYBOARD) {
                d.touch(UiAction.OpenKeyboard)
                assertEquals(4, d.state.regions.size, "$name: na tela inicial")
            }
            assertEquals("ab", d.text, name)
        }
        // Pausa e calibração (é também o que um giro da tela provoca) devolvem a pessoa ao teclado, sem procurar "Escrever".
        val back = mapOf<String, (SessionDriver) -> Unit>(
            "pausa" to { it.touch(UiAction.Pause); it.touch(UiAction.Resume) },
            "pausa pelo olhar" to { it.touch(UiAction.Pause); it.center(); it.look(RIGHT, 1_600) },
            "calibração" to { d -> calibrate.forEach { d.session.onCalibration(it) } },
            "calibração cancelada" to { it.session.onCalibration(calibrate[0]); it.touch(UiAction.CancelCalibration) },
        )
        back.forEach { (name, trip) ->
            val d = writing()
            trip(d)
            assertEquals(AppScreen.KEYBOARD to "ab", d.state.screen to d.text, name)
        }
    }

    @Test
    fun thePanelAlwaysGoesBackToThePhrases() {
        val d = writing()
        d.center()
        d.look(UP, 2_100)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.choose(LEFT)
        assertEquals(AppScreen.PHRASES, d.state.screen)
    }

    @Test
    fun theBellGestureLeavesNoLetterAndNoLevel() {
        // Da tela inicial, CIMA abre um grupo no caminho; de dentro dele, CIMA escreve uma letra.
        for (inside in listOf(false, true)) {
            val d = writing()
            if (inside) d.choose(LEFT)
            d.center()
            val effects = d.look(UP, 3_100)
            assertEquals(1, effects.count { it == AppEffect.RingBell }, "dentro = $inside")
            assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
            d.touch(UiAction.OpenKeyboard)
            assertEquals("ab", d.text, "dentro = $inside")
        }
    }

    /** Olhar para cima, soltar e voltar são duas escolhas: só a do próprio gesto se desfaz. */
    @Test
    fun anOlderLetterIsNotUndoneByALaterGesture() {
        val d = writing()
        d.choose(LEFT)
        d.choose(UP) // letra b
        d.center()
        d.look(UP, 2_100)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.touch(UiAction.OpenKeyboard)
        assertEquals("abb", d.text)
    }

    /** "Escrever" em CIMA: quem só queria chamar não acaba no teclado depois da pausa. */
    @Test
    fun openingTheKeyboardOnTheWayToTheBellIsUndone() {
        val d = driver(tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(leaf("a"), leaf("b"), write))))
        d.center()
        d.look(UP, 1_100)
        assertEquals(AppScreen.KEYBOARD, d.state.screen)
        d.look(UP, 1_000)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.touch(UiAction.Pause)
        d.touch(UiAction.Resume)
        assertEquals(AppScreen.PHRASES, d.state.screen)
    }

    @Test
    fun onlySpeechHeardToTheEndTeachesAndOnlyOnce() {
        fun speaking() = writing().apply { touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK)) }

        val repeated = speaking()
        assertEquals(listOf("ab"), learned(repeated.finishSpeech()))
        assertEquals(listOf<AppEffect>(AppEffect.Speak("ab")), repeated.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK)))
        assertEquals(emptyList(), learned(repeated.finishSpeech()), "repetir não ensina de novo")

        val stopped = speaking()
        assertEquals(emptyList(), learned(stopped.touch(UiAction.StopSpeech)))
        assertEquals(Draft("ab", spoken = true), stopped.state.draft)
        stopped.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        assertEquals(listOf("ab"), learned(stopped.finishSpeech()), "parada e falada depois, ensina")

        val failed = speaking()
        assertEquals(emptyList(), learned(failed.session.onSpeech(SpeechUpdate.Failed("ab"))))
        assertEquals("ab", failed.state.highlightText)
        assertEquals(Draft("ab", spoken = true), failed.state.draft)

        val silent = speaking()
        assertEquals(emptyList(), learned(silent.ticks(60_000)), "fala que nunca dá notícia")
        assertEquals("ab", silent.state.highlightText)
        assertNull(silent.state.speaking)
    }

    /** Destaque e bipe também comunicam: o texto que falhou, foi parado ou nunca deu notícia está dito. */
    @Test
    fun afterAnySpeechALetterOrWordStartsANewTextAndDeleteEdits() {
        val ends = mapOf<String, (SessionDriver) -> Unit>(
            "terminou" to { it.finishSpeech() },
            "falhou" to { it.session.onSpeech(SpeechUpdate.Failed("ab")) },
            "parada" to { it.touch(UiAction.StopSpeech) },
            "sem notícia" to { it.ticks(60_000) },
            "trocada por outra" to { it.touch(UiAction.OpenQuickPanel); it.touch(UiAction.Yes); it.finishSpeech(); it.touch(UiAction.OpenKeyboard) },
        )
        val next = mapOf("tecla:n" to "n", FakeKeyboard.ITEM_WORD to "sol", FakeKeyboard.ITEM_DELETE to "a")
        for ((how, end) in ends) for ((item, text) in next) {
            val d = writing()
            d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
            end(d)
            assertEquals(Draft("ab", spoken = true), d.state.draft, how)
            d.touch(UiAction.SelectItem(item))
            assertEquals(Draft(text, spoken = false), d.state.draft, "$how, $item")
        }
    }

    @Test
    fun repeatingWhileItSpeaksTeachesOnceAndANewEqualTextTeachesAgain() {
        val d = writing()
        repeat(2) { d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK)) }
        assertEquals(listOf("ab"), learned(d.finishSpeech()))
        d.touch(UiAction.SelectItem("tecla:a"))
        d.touch(UiAction.SelectItem("tecla:b"))
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        d.touch(UiAction.StopSpeech)
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        assertEquals(listOf("ab"), learned(d.finishSpeech()), "outro texto, igual ao que já ensinou")
    }

    /** A mesma frase, dita por um botão, não é a do teclado. */
    @Test
    fun aPhraseThatReplacesTheSpeechTeachesNothing() {
        val d = writing("fala a")
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        d.touch(UiAction.Back)
        d.touch(UiAction.SelectItem("a"))
        assertEquals("fala a", d.state.speaking)
        assertEquals(emptyList(), d.finishSpeech())
        d.touch(UiAction.OpenKeyboard)
        assertEquals(Draft("fala a", spoken = true), d.state.draft)
    }

    @Test
    fun aLetterTouchedDuringTheSpeechIsKeptAsUnspoken() {
        val d = writing()
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        d.touch(UiAction.SelectItem("tecla:n"))
        assertEquals(listOf("ab"), learned(d.finishSpeech()))
        assertEquals(Draft("abn", spoken = false), d.state.draft)
    }

    @Test
    fun touchIsImmediateAndLateTouchesDoNoHarm() {
        val d = writing("")
        d.touch(UiAction.SelectItem("tecla:n"))
        assertEquals("n", d.text)
        d.touch(UiAction.SelectRegion(LEFT))
        d.touch(UiAction.SelectItem("tecla:n")) // letra de outro nível, ainda na tela de quem tocou
        assertEquals("nn", d.text)
        d.touch(UiAction.SelectItem(DirectionNavigator.ITEM_BACK))
        assertEquals(AppScreen.KEYBOARD to "nn", d.state.screen to d.text)
        d.touch(UiAction.OpenQuickPanel)
        d.touch(UiAction.SelectItem("tecla:n"))
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.touch(UiAction.OpenKeyboard)
        assertEquals("nn", d.text, "tecla tocada depois que o teclado saiu da tela")
    }

    @Test
    fun touchOnlyStillWritesAndTheBellStillAnswersTheGaze() {
        val d = writing(settings = AppSettings(accessMode = AccessMode.TOUCH_ONLY))
        d.center()
        d.look(LEFT, 3_000)
        assertEquals("ab", d.text)
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_WORD))
        assertEquals("absol", d.text)
        d.center()
        assertNotNull(d.millisUntil(UP) { it == AppEffect.RingBell })
        assertEquals(AppScreen.KEYBOARD to "absol", d.state.screen to d.text)
    }

    @Test
    fun aNewWordClearsTheHighlightOfTheFailedSpeech() {
        val d = writing()
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        d.session.onSpeech(SpeechUpdate.Failed("ab"))
        d.choose(RIGHT)
        assertEquals("sol", d.text)
        assertNull(d.state.highlightText)
    }

    /** O que a voz não disse nas frases não vai para cima do que se escreve. A falha que chega já no teclado aparece. */
    @Test
    fun anOldHighlightDoesNotFollowThePersonIntoTheKeyboard() {
        val d = driver(keyboard = FakeKeyboard("ab"))
        fun fail() = d.session.onSpeech(SpeechUpdate.Failed("fala a"))
        d.touch(UiAction.SelectItem("a"))
        fail()
        assertEquals("fala a", d.state.highlightText)
        d.choose(RIGHT) // Escrever
        assertEquals(AppScreen.KEYBOARD to "ab", d.state.screen to d.text)
        assertNull(d.state.highlightText)
        d.touch(UiAction.Back)
        d.touch(UiAction.SelectItem("a"))
        d.touch(UiAction.OpenKeyboard)
        fail()
        assertEquals("fala a", d.state.highlightText)
        d.session.onWordsChanged()
        assertEquals("fala a", d.state.highlightText, "só sai com a próxima escolha")
    }

    /** Sugestão que muda com [word], como quando o dicionário acaba de carregar. */
    private class Changing(private val inner: Keyboard, private val word: () -> String) : Keyboard by inner {
        private val shown = word()
        override val regions
            get() = inner.regions.filter { it.direction != RIGHT } + Region(RIGHT, shown, listOf(RegionItem(FakeKeyboard.ITEM_WORD, shown)))
        override fun choose(direction: Direction) = inner.choose(direction)?.wrap()
        override fun touch(itemId: String) = inner.touch(itemId)?.wrap()
        override fun back() = Changing(inner.back(), word)
        override fun root() = Changing(inner.root(), word)
        override fun markSpoken() = Changing(inner.markSpoken(), word)
        override fun refreshed() = Changing(inner, word)
        private fun KeyStep.wrap() = KeyStep(Changing(keyboard, word), command)
    }

    @Test
    fun aSuggestionThatChangesUnderTheGazeStartsOver() {
        var word = "sol"
        val d = driver(keyboard = Changing(FakeKeyboard(), { word })).apply { touch(UiAction.OpenKeyboard) }
        d.center()
        d.look(RIGHT, 800)
        word = "sopa"
        assertEquals(emptyList(), d.session.onWordsChanged())
        assertEquals("sopa", d.state.regions.single { it.direction == RIGHT }.title)
        assertEquals(emptyList(), d.look(RIGHT, 1_500), "a palavra nova não foi escolhida")
        // Outro lado enchendo não perde nada.
        d.center()
        d.look(LEFT, 800)
        word = "sal"
        d.session.onWordsChanged()
        assertEquals(listOf(SELECTED), d.look(LEFT, 300))
    }

    @Test
    fun theBellGestureSurvivesWordsChanging() {
        var word = "sol"
        val d = driver(keyboard = Changing(FakeKeyboard("ab"), { word })).apply { touch(UiAction.OpenKeyboard) }
        d.center()
        d.look(UP, 1_500)
        word = "sopa"
        d.session.onWordsChanged()
        val effects = d.look(UP, 1_600)
        assertEquals(1, effects.count { it == AppEffect.RingBell })
        d.touch(UiAction.OpenKeyboard)
        assertEquals("ab", d.text)
        assertEquals("sopa", d.state.regions.single { it.direction == RIGHT }.title, "o rascunho desfeito também tem as palavras novas")
    }

    @Test
    fun forgettingWordsIsOnlyAnOrder() {
        val d = writing()
        assertEquals(listOf<AppEffect>(AppEffect.ForgetWords), d.touch(UiAction.ForgetWords))
        assertEquals("ab", d.text)
        assertEquals(emptyList(), SessionDriver().session.onWordsChanged(), "sem teclado, nada a refazer")
    }
}
