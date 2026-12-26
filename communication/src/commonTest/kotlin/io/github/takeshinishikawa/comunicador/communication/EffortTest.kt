package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A medida que decide o teclado: quantas seleções do olhar custa cada palavra, com o teclado, o previsor e o dicionário de
 * verdade, para quem aceita a sugestão sempre que ela sai mais barata. As frases de teste nunca entram no dicionário (o gerador
 * recusa). Subiu? Descubra por quê antes de mexer no teto.
 */
class EffortTest {
    private val sentences = KeyboardTestData.FRASES_TESTE.lines().filter { it.isNotBlank() }.map { it.split(' ') }

    // Sem dicionário o teclado só oferece a palavra digitada: é o "sem sugestão".
    private val withoutSuggestions = GroupedKeyboard(WordPredictor())
    private val withSuggestions = GroupedKeyboard(loadedPredictor())
    private val frequent = KeyboardData.PALAVRAS_PT_BR.lineSequence().map { it.substringBefore('\t') }
        .filter { it.length >= 2 }.take(1_000).toList()

    /** Custo de cada letra na tela inicial: não depende do que está escrito. */
    private val letterCost: Map<Char, Int> = reachable(withSuggestions).entries
        .filter { it.key.startsWith(GroupedKeyboard.KEY) }.associate { it.key.last() to it.value.selections }

    /** Menor número de seleções para fechar [word] a partir de [from]. */
    private fun cost(from: Keyboard, word: String): Int {
        val key = typedForm(word)
        var typed = 0
        var best = Int.MAX_VALUE
        var keyboard = from
        for (i in 0..key.length) {
            val offers = reachable(keyboard)
            val accepted = offers[GroupedKeyboard.WORD + word] ?: offers[GroupedKeyboard.WORD + key].takeIf { i == key.length }
            accepted?.let { best = minOf(best, typed + it.selections) }
            if (i < key.length) {
                typed += letterCost.getValue(key[i])
                keyboard = keyboard.tap(GroupedKeyboard.KEY + key[i])
            }
        }
        return best
    }

    private fun perWord(start: Keyboard): Double {
        val total = sentences.sumOf { sentence ->
            var keyboard = start
            val words = sentence.sumOf { word ->
                cost(keyboard, word).also {
                    keyboard = keyboard.touch(GroupedKeyboard.WORD + word)?.keyboard ?: keyboard.type(typedForm(word)).let { typed ->
                        typed.touch(GroupedKeyboard.WORD + word)?.keyboard ?: typed.accept(typedForm(word))
                    }
                }
            }
            words + reachable(keyboard).getValue(GroupedKeyboard.SPEAK.id).selections
        }
        return total.toDouble() / sentences.sumOf { it.size }
    }

    @Test
    fun theFirstSuggestionIsOneSelectionAway() {
        val offers = reachable(withSuggestions.type("qu")).filterKeys { it.startsWith(GroupedKeyboard.WORD) }
        assertEquals(listOf(1, 3, 3, 4, 4), offers.values.map { it.selections }.sorted()) // 4 sugestões e a palavra digitada
        assertEquals(1, reachable(withSuggestions.type("xqz")).getValue(GroupedKeyboard.WORD + "xqz").selections)
    }

    @Test
    fun averageLetterCostsAtMostThreePointTwo() {
        assertEquals(('a'..'z').toSet(), letterCost.keys)
        val counts = HashMap<Char, Int>()
        KeyboardData.PALAVRAS_PT_BR.lineSequence().filter { it.isNotEmpty() }.forEach { line ->
            val (word, count) = line.split('\t')
            typedForm(word).forEach { counts[it] = (counts[it] ?: 0) + count.toInt() }
        }
        val average = counts.entries.sumOf { it.value.toDouble() * letterCost.getValue(it.key) } / counts.values.sum()
        println("Seleções por letra: ${average.shown()}")
        assertTrue(average <= 3.2, "$average")
    }

    @Test
    fun suggestionsHalveTheEffortPerWord() {
        val without = perWord(withoutSuggestions)
        val with = perWord(withSuggestions)
        println("Seleções por palavra, contando Falar: ${without.shown()} sem sugestão, ${with.shown()} com")
        assertTrue(without <= 15.3, "$without")
        assertTrue(with <= 8.05, "$with")
    }

    /** Falado um texto, o que muda para escrever a 1ª palavra do seguinte, sem limpar antes. */
    @Test
    fun afterSpeakingTheFirstWordCostsAlmostTheSameAsOnAnEmptyKeyboard() {
        val spoken = withSuggestions.type("eu").accept("eu").tap(GroupedKeyboard.SPEAK.id).markSpoken()
        val pairs = sentences.map { cost(withSuggestions, it.first()) to cost(spoken, it.first()) }
        val empty = pairs.map { it.first }.average()
        val after = pairs.map { it.second }.average()
        println("Seleções na 1ª palavra (${pairs.size} frases): ${empty.shown()} com o teclado vazio, ${after.shown()} depois de falar; mudou em ${pairs.count { it.first != it.second }}, no máximo +${pairs.maxOf { it.second - it.first }}")
        assertTrue(after - empty <= 0.3, "$empty -> $after")
    }

    @Test
    fun longFrequentWordsSaveAtLeastTwoSelections() {
        val long = frequent.filter { it.length >= 6 }
        val saved = long.map { cost(withoutSuggestions, it) - cost(withSuggestions, it) }
        println("Economia nas ${long.size} palavras de 6+ letras: média ${saved.average().shown()}, menor ${saved.min()}")
        assertTrue(saved.average() >= 11.4, "${saved.average()}")
        assertTrue(saved.min() >= 2, "${saved.min()}")
    }

    private fun Double.shown(): String = ((this * 100).roundToInt() / 100.0).toString()
}
