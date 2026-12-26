package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords

/** Contagens em construção. Nos limites de [LearnedWords] sai o menos usado e, no empate, o que não é usado há mais tempo. */
internal class LearnedCounts(start: LearnedWords) {
    // A ordem dos mapas é a do último uso: quem é usado de novo vai para o fim.
    private val words = LinkedHashMap<String, Int>()
    private val pairs = LinkedHashMap<Pair<String, String>, Int>()

    init {
        add(start)
    }

    /** O texto só é lido aqui; o que fica são contagens. */
    fun add(text: String) {
        var previous = LearnedWords.START
        text.lowercase().split(' ').filter { it.isNotEmpty() }.forEach { word ->
            words.use(word, 1)
            pairs.use(previous to word, 1)
            previous = word
        }
    }

    fun add(other: LearnedWords) {
        other.words.forEach { (word, uses) -> words.use(word, uses) }
        other.pairs.forEach { (previous, next) -> next.forEach { (word, uses) -> pairs.use(previous to word, uses) } }
    }

    fun toLearnedWords(): LearnedWords {
        words.trim(LearnedWords.MAX_WORDS)
        pairs.trim(LearnedWords.MAX_PAIRS)
        val nested = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        pairs.forEach { (pair, uses) -> nested.getOrPut(pair.first) { LinkedHashMap() }[pair.second] = uses }
        return LearnedWords(LinkedHashMap(words), nested)
    }

    private fun <K> LinkedHashMap<K, Int>.use(key: K, uses: Int) {
        val before = remove(key) ?: 0
        put(key, before + minOf(uses, MAX_USES - before))
    }

    private fun <K> LinkedHashMap<K, Int>.trim(limit: Int) {
        if (size <= limit) return
        // sortedBy é estável: no empate, o mais antigo primeiro.
        entries.sortedBy { it.value }.take(size - limit).map { it.key }.forEach { remove(it) }
    }

    companion object {
        /** Teto de cada contagem: longe do que uma pessoa usa e longe de estourar `Int` × peso. */
        const val MAX_USES: Int = 100_000
    }
}
