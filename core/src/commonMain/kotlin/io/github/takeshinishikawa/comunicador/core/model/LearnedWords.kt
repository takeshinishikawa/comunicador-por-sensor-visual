package io.github.takeshinishikawa.comunicador.core.model

/**
 * Quantas vezes a pessoa falou cada palavra escrita no teclado. Só contagens, **nunca a frase**. Imutável.
 *
 * @property words palavra em minúsculas → usos.
 * @property pairs palavra anterior ([START] = começo da frase) → próxima → usos.
 */
data class LearnedWords(
    val words: Map<String, Int> = emptyMap(),
    val pairs: Map<String, Map<String, Int>> = emptyMap(),
) {
    val isEmpty: Boolean get() = words.isEmpty() && pairs.isEmpty()

    // As mensagens e o toString não levam palavra nenhuma: podem parar em log (AGENTS.md §1).
    init {
        require(words.size <= MAX_WORDS) { "${words.size} palavras (máximo $MAX_WORDS)" }
        val pairCount = pairs.values.sumOf { it.size }
        require(pairCount <= MAX_PAIRS) { "$pairCount pares (máximo $MAX_PAIRS)" }
        require(words.all { (word, uses) -> word.isNotBlank() && uses > 0 }) { "palavra vazia ou sem uso" }
        require(pairs.all { (word, next) -> word.isNotBlank() && next.isNotEmpty() }) { "par sem palavra" }
        require(pairs.values.all { next -> next.all { (word, uses) -> word.isNotBlank() && uses > 0 } }) { "par vazio ou sem uso" }
    }

    override fun toString(): String = "LearnedWords(${words.size} palavras)"

    companion object {
        const val MAX_WORDS: Int = 1_000
        const val MAX_PAIRS: Int = 2_000
        const val START: String = "^"
    }
}
