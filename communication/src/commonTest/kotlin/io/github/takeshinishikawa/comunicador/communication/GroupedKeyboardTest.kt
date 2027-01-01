package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.port.KeyCommand
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupedKeyboardTest {
    private val predictor = loadedPredictor()
    private val empty: Keyboard = GroupedKeyboard(predictor)
    private val unloaded: Keyboard = GroupedKeyboard(WordPredictor())

    private fun spoken(keyboard: Keyboard): String = (assertNotNull(keyboard.touch("@falar")).command as KeyCommand.Speak).text

    @Test
    fun homeHasThirteenLettersOnEachSideInAlphabeticalOrder() {
        assertEquals(('a'..'m').map { it.toString() }, empty.labels(LEFT))
        assertEquals(('n'..'z').map { it.toString() }, empty.labels(UP))
        assertEquals(1, empty.labels(RIGHT).size)
        assertTrue(empty.isRoot)
    }

    @Test
    fun lettersFollowTheTreeOfTheSimulation() {
        val tree = mapOf(
            "a" to listOf(LEFT, LEFT), "b" to listOf(LEFT, UP, LEFT, LEFT), "e" to listOf(LEFT, UP, UP), "h" to listOf(LEFT, UP, RIGHT, RIGHT),
            "i" to listOf(LEFT, RIGHT, LEFT), "k" to listOf(LEFT, RIGHT, UP, UP), "m" to listOf(LEFT, RIGHT, RIGHT),
            "n" to listOf(UP, LEFT, LEFT), "o" to listOf(UP, LEFT, UP), "q" to listOf(UP, LEFT, RIGHT, RIGHT),
            "r" to listOf(UP, UP, LEFT), "t" to listOf(UP, UP, RIGHT), "u" to listOf(UP, RIGHT, LEFT),
            "v" to listOf(UP, RIGHT, UP, LEFT), "w" to listOf(UP, RIGHT, UP, RIGHT), "z" to listOf(UP, RIGHT, RIGHT, RIGHT),
        )
        tree.forEach { (letter, path) ->
            val typed = empty.look(*path.toTypedArray())
            assertEquals(letter.uppercase(), typed.text)
            assertTrue(typed.isRoot)
        }
    }

    @Test
    fun everyLetterAndCommandIsReachableByGazeAloneAndNothingTraps() {
        val commands = setOf("@falar", "@outras-palavras", "@apagar", "@limpar", "@limpar-tudo", "@nao-limpar", "@tecla-acima")
        val letters = ('a'..'z').map { "tecla:$it" }.toSet()
        val writing = empty.accept(empty.labels(RIGHT).single()).type("me")
        listOf(writing, unloaded.type("me")).forEach { keyboard ->
            // "Outras palavras" é grupo: chegar aos itens dele é chegar nele.
            assertEquals(emptySet(), letters + commands - "@outras-palavras" - reachable(keyboard).keys)
        }
        val afterSpeaking = setOf("@falar", "@sair-do-teclado", "@apagar", "@tecla-acima")
        listOf(writing, unloaded.type("me")).map { it.tap("@falar").markSpoken() }.forEach { spoken ->
            assertEquals(emptySet(), letters + afterSpeaking - reachable(spoken).keys)
            assertDownLeadsHome(spoken)
        }
        assertEquals(emptySet(), letters + "@sair-do-teclado" - reachable(empty).keys)
        assertEquals(emptySet(), letters + "@sair-do-teclado" - reachable(unloaded).keys)
        listOf(empty, unloaded, writing, unloaded.type("me")).forEach(::assertDownLeadsHome)
    }

    /** Em todo nível, BAIXO volta um; nenhum fica sem saída nem com lado à mostra que não responde. */
    private fun assertDownLeadsHome(home: Keyboard) {
        fun visit(keyboard: Keyboard, depth: Int) {
            keyboard.regions.forEach { region ->
                val next = assertNotNull(keyboard.choose(region.direction)).keyboard
                if (next.isRoot || (region.direction == DOWN && !keyboard.isRoot)) return@forEach
                assertEquals("Voltar", next.regions.single { it.direction == DOWN }.title)
                assertEquals(keyboard.regions, next.look(DOWN).regions)
                assertEquals(keyboard.regions, next.back().regions)
                assertEquals(home.regions, next.root().regions)
                visit(next, depth + 1)
            }
        }
        visit(home, 0)
    }

    @Test
    fun everyVisibleItemAnswersToTouchFromAnyLevel() {
        fun visit(keyboard: Keyboard, seen: MutableSet<Any>) {
            if (!seen.add(keyboard.regions)) return
            keyboard.regions.forEach { region ->
                region.items.forEach { item ->
                    assertTrue(item.id.startsWith("@") || item.id.startsWith("tecla:"))
                    assertNotNull(keyboard.touch(item.id), "item à mostra sem função")
                }
                val next = assertNotNull(keyboard.choose(region.direction))
                if (next.command == null && next.keyboard.text == keyboard.text) visit(next.keyboard, seen)
            }
        }
        listOf(empty, unloaded, empty.type("me"), empty.type("xqz"), empty.type("me").tap("@falar").markSpoken()).forEach { visit(it, hashSetOf()) }
    }

    @Test
    fun unknownItemsAndCommandsWithoutTextDoNothing() {
        listOf("dor", "@voltar", "@falar", "@apagar", "@limpar", "@limpar-tudo", "@nao-limpar", "@tecla-acima", "tecla:", "tecla:ç", "tecla:ab", "@palavra:")
            .forEach { assertNull(empty.touch(it), it) }
        assertNull(empty.type("a").touch("@sair-do-teclado"))
        assertNull(empty.choose(Direction.CENTER))
        assertNull(empty.choose(Direction.UNKNOWN))
    }

    @Test
    fun doubleTouchDoesNotWriteTheWordTwice() {
        val once = empty.type("voc").accept("você")
        assertEquals("Você", once.text)
        assertNull(once.touch("@palavra:você"))
    }

    @Test
    fun acceptingAWordSeparatesItFromTheNext() {
        val keyboard = empty.type("eu").accept("eu").type("quero").accept("quero").type("jo")
        assertEquals("Eu quero jo", keyboard.text)
        assertFalse(keyboard.spoken)
    }

    @Test
    fun rightOffersTheTypedWordWhenNothingMatches() {
        val name = empty.type("xqz")
        assertEquals(listOf("xqz"), name.labels(RIGHT))
        assertEquals("Xqz", name.look(RIGHT).text)
        assertEquals(1, reachable(name).keys.count { it == "@palavra:xqz" })
        // Sem dicionário o teclado já digita; sem letras não há o que oferecer.
        assertEquals(listOf("voce"), unloaded.type("voce").labels(RIGHT))
        assertEquals(emptyList(), unloaded.labels(RIGHT))
        assertEquals("Voltar às frases", unloaded.labels(DOWN).single())
    }

    /** Só é oferecida depois de escrita inteira, e já com o acento: o que se aprende é a palavra certa. */
    @Test
    fun aSensitiveWordTypedToTheEndIsWrittenWithItsAccent() {
        assertEquals("peni", empty.type("peni").labels(RIGHT).single())
        val word = empty.type("penis").look(RIGHT)
        assertEquals("Pênis", word.text)
        assertEquals(setOf("pênis"), loadedPredictor().learn(word.text).words.keys)
        // Também quando há sugestões e ela está em "Outras palavras"; depois de aprendida, não aparece duas vezes.
        predictor.learn("penisular")
        assertTrue("@palavra:pênis" in reachable(empty.refreshed().type("penis")).keys)
        predictor.learn("pênis")
        assertEquals(setOf("@palavra:pênis", "@palavra:penisular"), reachable(empty.refreshed().type("penis")).keys.filter { it.startsWith("@palavra:") }.toSet())
    }

    @Test
    fun otherWordsHoldTheNextThreeAndTheTypedOne() {
        val keyboard = empty.type("me")
        val offered = predictor.model.suggest("me", "^", 4)
        val others = keyboard.look(DOWN, UP)
        assertEquals(listOf(offered[1]), others.labels(LEFT))
        assertEquals(listOf(offered[2]), others.labels(RIGHT))
        assertEquals(listOf(offered[3], "Limpar") + listOf("me").filter { it !in offered }, others.look(UP).regions.dropLast(1).flatMap { it.items }.map { it.label })
        assertEquals(listOf(offered[0]), keyboard.labels(RIGHT))
        assertEquals(listOf("Falar", "Outras palavras", offered[1], offered[2], "Apagar"), keyboard.labels(DOWN))
        val literal = empty.type("voc")
        assertEquals("Voc", literal.look(DOWN, UP, UP, RIGHT).text)
    }

    @Test
    fun menuWithoutTextLeavesAndNeverDeletes() {
        val menu = empty.look(DOWN)
        assertEquals(listOf("Voltar às frases"), menu.labels(LEFT))
        assertNull(menu.choose(RIGHT))
        assertEquals(KeyCommand.Leave, assertNotNull(menu.choose(LEFT)).command)
        assertTrue(assertNotNull(menu.choose(LEFT)).keyboard.isRoot)
    }

    /** Falado, tudo a 2 seleções da tela inicial: sair, repetir e apagar. Sair não mexe no texto. */
    @Test
    fun afterSpeakingLeavingRepeatingAndDeletingAreTwoLooksAway() {
        val said = empty.type("quero").accept("quero").tap("@falar")
        assertNull(said.touch("@sair-do-teclado"), "a fala ainda não acabou")
        val done = said.markSpoken()
        assertEquals(listOf("Falar", "Voltar às frases", "Apagar"), done.labels(DOWN))
        val menu = done.look(DOWN)
        assertEquals(listOf("Falar", "Voltar às frases", "Apagar"), listOf(LEFT, UP, RIGHT).map { menu.labels(it).single() })
        val left = assertNotNull(menu.choose(UP))
        assertEquals(KeyCommand.Leave, left.command)
        assertEquals(Triple("Quero", true, true), left.keyboard.let { Triple(it.text, it.spoken, it.isRoot) })
        assertEquals(KeyCommand.Speak("Quero"), assertNotNull(menu.choose(LEFT)).command)
        assertEquals("" to true, menu.look(RIGHT).let { it.text to it.isRoot })
        assertNull(done.touch("@outras-palavras"))
    }

    /** Voltou a editar, ou começou outro texto: "Outras palavras" está de volta e não se sai mais por ali. */
    @Test
    fun writingOrDeletingAfterSpeakingBringsTheOtherWordsBack() {
        val done = empty.type("quero").accept("quero").type("me").tap("@falar").markSpoken()
        listOf(done.type("m"), done.look(RIGHT), done.look(DOWN, RIGHT)).forEach { writing ->
            assertEquals("Outras palavras", writing.look(DOWN).labels(UP).first())
            assertNull(writing.touch("@sair-do-teclado"))
        }
    }

    /** A fala acaba com alguém já dentro de um nível, aberto por toque: nenhum prende. */
    @Test
    fun theSpeechMayEndInsideAnyLevel() {
        val said = empty.type("me").tap("@falar")
        for (path in listOf(listOf(DOWN), listOf(DOWN, UP), listOf(DOWN, UP, UP), listOf(DOWN, UP, UP, UP), listOf(LEFT))) {
            val inside = said.look(*path.toTypedArray()).markSpoken()
            inside.regions.forEach { assertNotNull(inside.choose(it.direction), "$path ${it.direction}") }
            val home = generateSequence(inside) { it.back() }.take(path.size + 1).last()
            assertTrue(home.isRoot)
            assertEquals(KeyCommand.Leave, assertNotNull(home.look(DOWN).choose(UP)).command)
        }
    }

    @Test
    fun deleteTakesOneLetterThenWholeWords() {
        var keyboard = empty.type("quero").accept("quero").type("ir")
        val texts = List(3) {
            keyboard = keyboard.look(DOWN, RIGHT)
            assertTrue(keyboard.isRoot)
            keyboard.text
        }
        assertEquals(listOf("Quero i", "Quero", ""), texts)
    }

    @Test
    fun clearAsksFirst() {
        val keyboard = empty.type("quero").accept("quero")
        val asking = keyboard.look(DOWN, UP, UP, UP)
        assertEquals(listOf("Limpar tudo"), asking.labels(LEFT))
        assertEquals(listOf("Não limpar"), asking.labels(RIGHT))
        assertNull(asking.choose(UP))
        assertEquals("Quero", asking.text)
        assertEquals("Quero" to true, asking.look(RIGHT).let { it.text to it.isRoot })
        assertEquals("" to true, asking.look(LEFT).let { it.text to it.isRoot })
    }

    @Test
    fun speakingCompletesTheHalfWordWithItsAccent() {
        assertEquals("Você", spoken(empty.type("voce")))
        assertEquals("Voc", spoken(empty.type("voc"))) // pela metade: fala como está
        assertEquals("Xqz", spoken(empty.type("xqz")))
        assertEquals("Voce", spoken(unloaded.type("voce")))
        val step = assertNotNull(empty.type("voce").look(DOWN).choose(LEFT))
        assertEquals(KeyCommand.Speak(step.keyboard.text), step.command)
        assertTrue(step.keyboard.isRoot)
    }

    @Test
    fun textStaysAfterSpeakingRepeatsAndThenStartsOver() {
        val said = empty.type("estou").accept("estou").type("bem").tap("@falar")
        assertFalse(said.spoken) // só vale quando a fala acaba
        val done = said.markSpoken()
        assertEquals("Estou bem" to true, done.text to done.spoken)
        val repeated = done.tap("@falar")
        assertEquals("Estou bem" to true, repeated.text to repeated.spoken)
        assertEquals("Estou bem", spoken(done))

        assertEquals("A" to false, done.type("a").let { it.text to it.spoken })
        assertEquals(empty.labels(RIGHT), done.labels(RIGHT)) // as sugestões já são as de um texto novo
        val next = done.look(RIGHT)
        assertEquals(empty.look(RIGHT).text to false, next.text to next.spoken)
        assertEquals("", empty.markSpoken().text)
        assertFalse(empty.markSpoken().spoken)
    }

    @Test
    fun deletingAfterSpeakingGoesBackToEditingOneLetterAtATime() {
        val done = empty.type("sou").accept("sou").type("voce").tap("@falar").markSpoken()
        assertEquals("Sou você", done.text)
        val editing = done.tap("@apagar")
        assertEquals("Sou voc" to false, editing.text to editing.spoken)
        assertEquals("Sou vocx", editing.type("x").text)
        // Letra tocada durante a fala, antes de ela acabar: a palavra continua em curso.
        assertEquals("Sou vocea", empty.type("sou").accept("sou").type("voce").tap("@falar").type("a").text)
    }

    @Test
    fun suggestionsFollowThePreviousWord() {
        val after = empty.type("bom").accept("bom")
        assertEquals("dia", after.labels(RIGHT).single())
        assertEquals("Bom dia", after.look(RIGHT).text)
    }

    @Test
    fun refreshedSeesTheDictionaryAndKeepsTheDraftAndTheLevel() {
        val late = WordPredictor()
        val before = GroupedKeyboard(late).type("voc").look(LEFT)
        late.loadNow()
        assertEquals(listOf("voc"), before.root().labels(RIGHT)) // imutável até pedirem
        val after = before.refreshed()
        assertEquals(before.text, after.text)
        assertEquals(before.regions, after.regions)
        assertEquals(listOf("você"), after.root().labels(RIGHT))
    }

    @Test
    fun choosingNeverChangesTheKeyboardItself() {
        val keyboard = empty.type("me")
        val regions = keyboard.regions
        reachable(keyboard)
        assertEquals("Me" to regions, keyboard.text to keyboard.regions)
    }

    /** Com palavra fechada, palavra pela metade, ou as duas: escrever e apagar continuam como se nada tivesse acontecido. */
    @Test
    fun theUnspokenTextIsRebuiltWithTheHalfWrittenWord() {
        val closed = empty.accept(empty.labels(RIGHT).single())
        for (before in listOf(closed, empty.type("agu"), closed.type("agu"))) {
            val after = assertNotNull(empty.resumed(before.unspoken))
            assertEquals(before.text, after.text)
            assertEquals(before.regions, after.regions)
            assertEquals(before.type("a").text, after.type("a").text)
            assertEquals(before.tap("@apagar").text, after.tap("@apagar").text)
            assertFalse(after.spoken)
        }
        assertEquals("", empty.unspoken)
        assertNotNull(empty.resumed(""))
        listOf("  ", " a", "a  b", "Dor", "dor\n", "x;y").forEach { assertNull(empty.resumed(it), "[$it]") }
    }

    /** Falar completa o acento antes de a voz sair: na queda no meio da fala, volta a palavra como foi digitada. */
    @Test
    fun onlyASpokenTextHasNothingToKeep() {
        val speaking = empty.type("voce").tap("@falar")
        assertEquals("voce", speaking.unspoken)
        assertEquals("", speaking.markSpoken().unspoken)
        assertEquals("voc", speaking.markSpoken().tap("@apagar").unspoken)
    }
}
