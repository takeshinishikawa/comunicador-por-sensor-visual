package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords

/**
 * Contagens em construção. Quando passa dos limites de [LearnedWords], sai um décimo de uma vez: o menos usado e, no empate, o que
 * não é usado há mais tempo, nunca o que [add] acabou de trazer. Se saísse só o excesso, com tudo em 2 usos ou mais a palavra
 * nova seria sempre a próxima a sair; com a folga, ela tem uma centena de outras palavras novas para ser usada de novo.
 *
 * @param start o que já se sabia.
 */
internal class LearnedCounts(start: LearnedWords) {
    // A ordem dos mapas é a do último uso: quem é usado de novo vai para o fim.
    private val words = LinkedHashMap<String, Int>()
    private val pairs = LinkedHashMap<Pair<String, String>, Int>()

    private val freshWords = HashSet<String>()
    private val freshPairs = HashSet<Pair<String, String>>()

    init {
        add(start)
        freshWords.clear()
        freshPairs.clear()
    }

    /** O texto só é lido aqui; o que fica são contagens. */
    fun add(text: String) {
        var previous = LearnedWords.START
        text.lowercase().split(' ').filter { it.isNotEmpty() }.forEach { word ->
            useWord(word, 1)
            usePair(previous to word, 1)
            previous = word
        }
    }

    fun add(other: LearnedWords) {
        other.words.forEach { (word, uses) -> useWord(word, uses) }
        other.pairs.forEach { (previous, next) -> next.forEach { (word, uses) -> usePair(previous to word, uses) } }
    }

    fun toLearnedWords(): LearnedWords {
        words.trim(LearnedWords.MAX_WORDS, freshWords)
        pairs.trim(LearnedWords.MAX_PAIRS, freshPairs)
        val nested = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        pairs.forEach { (pair, uses) -> nested.getOrPut(pair.first) { LinkedHashMap() }[pair.second] = uses }
        return LearnedWords(LinkedHashMap(words), nested)
    }

    private fun useWord(word: String, uses: Int) {
        words.use(word, uses)
        freshWords += word
    }

    private fun usePair(pair: Pair<String, String>, uses: Int) {
        pairs.use(pair, uses)
        freshPairs += pair
    }

    private fun <K> LinkedHashMap<K, Int>.use(key: K, uses: Int) {
        val before = remove(key) ?: 0
        put(key, before + minOf(uses, MAX_USES - before))
    }

    private fun <K> LinkedHashMap<K, Int>.trim(limit: Int, fresh: Set<K>) {
        if (size <= limit) return
        // sortedBy é estável: no empate, o mais antigo primeiro. O de agora só sai se nem ele couber.
        entries.sortedBy { if (it.key in fresh) Int.MAX_VALUE else it.value }.take(size - limit * 9 / 10).map { it.key }.forEach { remove(it) }
    }

    companion object {
        /** Teto de cada contagem: longe do que uma pessoa usa e longe de estourar `Int` × peso. */
        const val MAX_USES: Int = 100_000
    }
}
