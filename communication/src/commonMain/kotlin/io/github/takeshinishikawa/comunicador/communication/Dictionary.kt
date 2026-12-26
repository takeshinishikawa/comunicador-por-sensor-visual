package io.github.takeshinishikawa.comunicador.communication

/** @property key como se digita: sem acento, ç nem hífen. @property sensitive só vira sugestão depois do 1º uso (RF-22). */
internal class Entry(val word: String, val count: Int, val sensitive: Boolean = false) {
    val key: String = typedForm(word)
}

/** O que costuma vir depois de uma palavra. @property total quantas vezes ela apareceu, com qualquer continuação. */
internal class Following(val total: Int, val next: Map<String, Int>)

/** Dicionário embutido. @property entries da mais comum para a mais rara; as sensíveis no fim. @property following por palavra anterior. */
internal class Dictionary(val entries: List<Entry>, val following: Map<String, Following>) {
    private val sensitive: Map<String, String> = entries.filter { it.sensitive }.associate { it.key to it.word }

    /** A palavra sensível que [typed] já é por inteiro, com o acento dela; `null` = nenhuma. */
    fun sensitiveSpelling(typed: String): String? = sensitive[typed]

    companion object {
        val EMPTY = Dictionary(emptyList(), emptyMap())

        /** Lê os dois TSV de `communication/data`. Leva dezenas de ms: fora da thread principal. */
        fun parse(words: String, pairs: String): Dictionary = Dictionary(
            entries = words.lineSequence().filter { it.isNotEmpty() }.map { line ->
                val fields = line.split('\t')
                Entry(fields[0], fields[1].toInt(), sensitive = fields.getOrNull(2) == "s")
            }.toList(),
            following = pairs.lineSequence().filter { it.isNotEmpty() }.associate { line ->
                val (previous, total, next) = line.split('\t')
                previous to Following(total.toInt(), next.split(' ').associate { it.substringBefore(':') to it.substringAfter(':').toInt() })
            },
        )
    }
}

/** `"você"` → `"voce"`, `"ar-condicionado"` → `"arcondicionado"`: o que as teclas conseguem escrever. */
internal fun typedForm(word: String): String = buildString(word.length) {
    for (char in word) {
        when (char) {
            in 'a'..'z' -> append(char)
            'á', 'à', 'â', 'ã', 'ä' -> append('a')
            'é', 'è', 'ê', 'ë' -> append('e')
            'í', 'ì', 'î', 'ï' -> append('i')
            'ó', 'ò', 'ô', 'õ', 'ö' -> append('o')
            'ú', 'ù', 'û', 'ü' -> append('u')
            'ç' -> append('c')
            'ñ' -> append('n')
        }
    }
}
