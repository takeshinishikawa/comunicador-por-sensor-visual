package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords

/**
 * Dicionário + aprendizado, imutável. A nota de uma palavra é `λ·P(palavra | anterior) + (1−λ)·P(palavra)`, com
 * `λ = total/(total + 20)`: quanto mais o dicionário conhece a anterior, mais ela manda.
 *
 * **O que a pessoa usa** entra em dois lugares:
 * - na contagem da palavra, [WORD_USE] por uso (vale em qualquer situação);
 * - no par: cada uso depois da mesma palavra soma [PAIR_USE] × a maior nota sem pares aprendidos entre as que casam com o
 *   digitado. É uma fração da líder, e não um número fixo, porque os totais vão de 3 a 48 mil: um peso que vira a lista depois
 *   de "geladeira" não mexe nada no começo da frase. Com 0,4, três usos (1,2) passam qualquer palavra não aprendida ali, e
 *   um uso sozinho só passa a líder se já estava a 60% dela.
 */
internal class Model(private val dictionary: Dictionary, private val learned: LearnedWords) {
    private val candidates: List<Entry> = buildList {
        val left = learned.words.toMutableMap()
        dictionary.entries.forEach { entry ->
            val uses = left.remove(entry.word)
            when {
                uses != null -> add(Entry(entry.word, entry.count + uses * WORD_USE))
                !entry.sensitive -> add(entry)
            }
        }
        left.forEach { (word, uses) -> add(Entry(word, uses * WORD_USE)) }
    }
    private val total: Double = candidates.sumOf { it.count.toDouble() }

    /** Até [limit] palavras que começam com [typed], a mais provável depois de [previous] primeiro. */
    fun suggest(typed: String, previous: String, limit: Int): List<String> =
        ranked(candidates.filter { it.key.startsWith(typed) }, previous, limit)

    /** [typed] com o acento mais provável, se ele é uma palavra inteira; senão, como está. */
    fun complete(typed: String, previous: String): String =
        ranked(candidates.filter { it.key == typed }, previous, 1).firstOrNull()
            ?: literal(typed)

    /** A palavra como a pessoa a digitou. A sensível, nunca sugerida, sai com o acento: é assim que ela será aprendida. */
    fun literal(typed: String): String = dictionary.sensitiveSpelling(typed) ?: typed

    private fun ranked(matches: List<Entry>, previous: String, limit: Int): List<String> {
        val following = dictionary.following[previous]
        val trust = following?.let { it.total / (it.total + 20.0) } ?: 0.0
        val scores = DoubleArray(matches.size) { i ->
            val entry = matches[i]
            val alone = (1 - trust) * entry.count / total
            if (following == null) alone else alone + trust * (following.next[entry.word] ?: 0) / following.total
        }
        learned.pairs[previous]?.let { mine ->
            val leader = scores.maxOrNull() ?: 0.0
            matches.forEachIndexed { i, entry -> mine[entry.word]?.let { scores[i] += PAIR_USE * leader * it } }
        }
        val best = ArrayList<Int>(limit + 1) // só os primeiros: ordenar 5.000 a cada escolha custaria mais que tudo
        for (i in scores.indices) {
            var at = best.size
            while (at > 0 && scores[i] > scores[best[at - 1]]) at--
            if (at < limit) {
                best.add(at, i)
                if (best.size > limit) best.removeAt(limit)
            }
        }
        return best.map { matches[it].word }
    }

    companion object {
        /** Um quinto do que o gerador do dicionário soma a uma palavra de todo dia (`TIER_WEIGHT[3]`, 300): cinco usos a igualam. */
        const val WORD_USE: Int = 60
        const val PAIR_USE: Double = 0.4
    }
}
