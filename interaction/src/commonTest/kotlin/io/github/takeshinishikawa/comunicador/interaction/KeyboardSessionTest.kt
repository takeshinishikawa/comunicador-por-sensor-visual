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
import kotlin.random.Random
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

    /** Acabe a fala como acabar, sair pelo olhar custa 2 escolhas, e o rascunho está lá na volta (achado do aparelho, 26/12/2026). */
    @Test
    fun howeverTheSpeechEndsTwoLooksLeadBackToThePhrases() {
        val ends = mapOf<String, (SessionDriver) -> Unit>(
            "terminou" to { it.finishSpeech() },
            "falhou" to { it.session.onSpeech(SpeechUpdate.Failed("ab")) },
            "parada" to { it.touch(UiAction.StopSpeech) },
            "sem notícia" to { it.ticks(60_000) },
        )
        for ((how, end) in ends) {
            val d = writing()
            d.choose(DOWN)
            d.choose(LEFT)
            assertEquals("ab", d.state.speaking, how)
            end(d)
            d.choose(DOWN)
            assertEquals(listOf(SELECTED), d.choose(UP), how)
            assertEquals(AppScreen.PHRASES, d.state.screen, how)
            assertNull(d.state.highlightText, how)
            d.choose(RIGHT) // Escrever
            assertEquals(Draft("ab", spoken = true), d.state.draft, how)
            d.choose(DOWN)
            assertEquals(listOf<AppEffect>(AppEffect.Speak("ab")), d.choose(LEFT), "$how: falar de novo")
            d.finishSpeech()
            d.choose(DOWN)
            d.choose(RIGHT)
            assertEquals(Draft("a", spoken = false), d.state.draft, "$how: apagar")
        }
    }

    /** "Voltar às frases" fica em CIMA: quem segura para chamar não perde o teclado depois da pausa. */
    @Test
    fun leavingOnTheWayToTheBellIsUndone() {
        val d = writing()
        d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
        d.finishSpeech()
        d.choose(DOWN)
        d.choose(UP)
        assertEquals(AppScreen.PHRASES, d.state.screen)
        val effects = d.look(UP, 2_100)
        assertEquals(1, effects.count { it == AppEffect.RingBell })
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        d.touch(UiAction.Pause)
        d.touch(UiAction.Resume)
        assertEquals(AppScreen.KEYBOARD, d.state.screen)
        assertEquals(Draft("ab", spoken = true), d.state.draft)
    }

    @Test
    fun theItemHidesWithoutAKeyboardAndInTwoDirections() {
        val cases = listOf(
            driver(keyboard = null), driver(AppSettings(directionMode = DirectionMode.TWO_VERTICAL)),
            driver(AppSettings(directionMode = DirectionMode.TWO_HORIZONTAL)),
        )
        for (d in cases) {
            assertEquals(listOf("a", "b"), d.state.regions.flatMap { it.items }.map { it.id } - "@pausa") // só vertical, a Pausa é um item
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

    /**
     * [FakeKeyboard] com a sugestão dada por [word], refeita a cada mudança, como quando o dicionário acaba de carregar ou o texto
     * é falado. Como no teclado de verdade, o id do item leva a palavra: tocar na que não está mais em oferta não faz nada.
     */
    private class Changing(private val inner: FakeKeyboard, private val word: (FakeKeyboard) -> String) : Keyboard by inner {
        private val shown = word(inner)
        private val face = inner.copy(word = shown)
        private val id = "${FakeKeyboard.ITEM_WORD}:$shown"
        override val regions = face.regions.map { if (it.title == shown) Region(it.direction, shown, listOf(RegionItem(id, shown))) else it }
        override fun choose(direction: Direction) = face.choose(direction)?.wrap()
        override fun touch(itemId: String) = when (itemId) {
            id -> face.touch(FakeKeyboard.ITEM_WORD)?.wrap()
            FakeKeyboard.ITEM_WORD -> null
            else -> face.touch(itemId)?.wrap()
        }
        override fun back() = Changing(inner.back(), word)
        override fun root() = Changing(inner.root(), word)
        override fun markSpoken() = Changing(inner.markSpoken(), word)
        override fun refreshed() = Changing(inner, word)
        private fun KeyStep.wrap() = KeyStep(Changing(keyboard as FakeKeyboard, word), command)
    }

    private val SessionDriver.offered get() = state.regions.single { it.direction == RIGHT }.items.single()

    /** Falado o texto, as sugestões já são as do próximo: a tela mostra as novas, e é a mostrada que o olhar e o toque escrevem. */
    @Test
    fun howeverTheSpeechEndsTheWordShownIsTheWordWritten() {
        val word = { keyboard: FakeKeyboard -> if (keyboard.spoken) "Eu" else "ver" }
        val ends = mapOf<String, (SessionDriver) -> Unit>(
            "terminou" to { it.finishSpeech() },
            "falhou" to { it.session.onSpeech(SpeechUpdate.Failed("ab")) },
            "parada" to { it.touch(UiAction.StopSpeech) },
            "sem notícia" to { it.ticks(60_000) },
        )
        val writes = mapOf<String, (SessionDriver) -> Unit>(
            "olhar" to { it.choose(RIGHT) },
            "toque" to { it.touch(UiAction.SelectItem(it.offered.id)) },
        )
        for ((how, end) in ends) for ((by, write) in writes) {
            val d = driver(keyboard = Changing(FakeKeyboard("ab"), word)).apply { touch(UiAction.OpenKeyboard) }
            d.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK))
            assertEquals("ver", d.offered.label)
            d.center()
            d.look(RIGHT, 800)
            end(d)
            assertEquals(Changing(FakeKeyboard("ab", spoken = true), word).regions, d.state.regions, how)
            assertEquals("Eu", d.offered.label, how)
            d.look(RIGHT, 1_500)
            assertEquals("ab", d.text, "$how: o olhar que já estava no lado não escolhe a palavra nova")
            write(d)
            assertEquals("Eu", d.text, "$how, $by")
        }
    }

    /** Qualquer sequência de entradas: a sugestão na tela é sempre a do texto que está na tela. */
    @Test
    fun noInputLeavesTheScreenBehindTheKeyboard() {
        val word = { keyboard: FakeKeyboard -> "${keyboard.text.length}/${keyboard.spoken}" }
        val random = Random(39)
        val d = driver(tree = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(leaf("a"), leaf("b"), write))), keyboard = Changing(FakeKeyboard("ab"), word))
        val inputs = listOf<(SessionDriver) -> Unit>(
            { it.choose(LEFT) }, { it.choose(UP) }, { it.choose(RIGHT) }, { it.choose(DOWN) },
            { it.center(); it.look(UP, 2_100) },
            { it.touch(UiAction.SelectItem(FakeKeyboard.ITEM_SPEAK)) }, { it.touch(UiAction.SelectItem(FakeKeyboard.ITEM_DELETE)) },
            { it.touch(UiAction.SelectItem("tecla:a")) }, { it.touch(UiAction.StopSpeech) }, { it.ticks(60_000) },
            { if (it.state.speaking != null) it.finishSpeech() },
            { d -> d.state.speaking?.let { d.session.onSpeech(SpeechUpdate.Failed(it)) } },
            { it.touch(UiAction.Back) }, { it.touch(UiAction.Yes) }, { it.touch(UiAction.Pause) }, { it.touch(UiAction.Resume) },
            { it.session.onWordsChanged() }, { it.session.onCalibration(CalibrationUi(UP, "Olhe")) }, { it.session.onCalibration(null) },
            { it.session.onSettings(AppSettings(directionMode = DirectionMode.entries[random.nextInt(DirectionMode.entries.size)])) },
        )
        var checked = 0
        repeat(4_000) { step ->
            if (random.nextInt(4) == 0) d.touch(UiAction.OpenKeyboard)
            val input = random.nextInt(inputs.size)
            inputs[input](d)
            val draft = d.state.draft ?: return@repeat
            val offered = d.state.regions.flatMap { it.items }.singleOrNull { it.id.startsWith(FakeKeyboard.ITEM_WORD) } ?: return@repeat
            assertEquals("${draft.text.length}/${draft.spoken}", offered.label, "passo $step, entrada $input")
            checked++
        }
        assertTrue(checked > 500, "só $checked vezes na tela inicial do teclado")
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

    @Test
    fun theTextOfAnotherOpeningWaitsInTheKeyboard() {
        val session = TalkSession(tree, keyboard = FakeKeyboard())
        session.onUnspoken("ab")
        assertEquals("ab", session.unspoken)
        assertEquals(AppScreen.PHRASES, session.state.screen)
        session.onAction(UiAction.OpenKeyboard, 0L)
        assertEquals(Draft("ab", spoken = false), session.state.draft)
        session.onUnspoken("formato de outra versão")
        assertEquals("ab", session.unspoken)
        assertEquals(emptyList(), TalkSession(tree).onUnspoken("ab")) // sem teclado
    }

    /** O gesto do Painel rápido desfaz a escolha de CIMA; o texto que o disco trouxe no meio dele fica. */
    @Test
    fun theGestureInCourseDoesNotEraseTheTextThatCameBack() {
        val d = driver().apply { touch(UiAction.OpenKeyboard) }
        d.choose(UP)
        d.session.onUnspoken("ab")
        d.look(UP, 1_500)
        assertEquals(AppScreen.QUICK_PANEL, d.state.screen)
        assertEquals("ab", d.session.unspoken)
    }
}
