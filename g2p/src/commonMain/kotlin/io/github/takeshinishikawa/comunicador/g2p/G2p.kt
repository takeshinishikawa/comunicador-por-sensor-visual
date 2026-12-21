package io.github.takeshinishikawa.comunicador.g2p

/**
 * Léxico de exceções (TK-056): palavra (minúsculas) → fonemas no inventário Piper. Tem prioridade sobre as regras.
 * O léxico padrão vem de `g2p/data/lexicon_pt_br.tsv` (versionado; embutido no build como constante).
 */
class Lexicon private constructor(private val entries: Map<String, String>) {
    val size: Int get() = entries.size

    // Chaves em NFC (acentos compostos), como o texto que sai do TextNormalizer.
    operator fun get(word: String): String? = entries[TextNormalizer.compose(word)]

    operator fun contains(word: String): Boolean = TextNormalizer.compose(word) in entries

    companion object {
        val EMPTY: Lexicon = Lexicon(emptyMap())

        /** Léxico padrão embutido. */
        val DEFAULT: Lexicon by lazy { parse(G2pData.LEXICON_PT_BR) }

        /**
         * TSV `palavra<TAB>fonemas`; `#` = comentário; linhas vazias ignoradas. A palavra é recomposta para NFC
         * ([TextNormalizer.compose]); nos fonemas, nasais pré-compostas são decompostas ([PhonemeText.decompose]). Erro de formato ou palavra repetida → [IllegalArgumentException] com a linha.
         */
        fun parse(tsv: String): Lexicon {
            val map = LinkedHashMap<String, String>()
            tsv.lineSequence().forEachIndexed { i, rawLine ->
                val line = rawLine.trimEnd()
                if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val cols = line.split('\t')
                require(cols.size == 2 && cols[0].isNotBlank() && cols[1].isNotBlank()) { "léxico, linha ${i + 1}: esperado palavra<TAB>fonemas" }
                val word = TextNormalizer.compose(cols[0].trim()).lowercase()
                require(map.put(word, PhonemeText.decompose(cols[1].trim())) == null) { "léxico, linha ${i + 1}: '$word' repetida" }
            }
            return Lexicon(map)
        }
    }
}

/**
 * G2P PT-BR próprio para a voz Piper (ADR-004): texto → fonemas (estilo IPA do inventário do modelo).
 *
 * Ordem por palavra: [sayAs] ("como se fala", grafia alternativa editável pelo cuidador, transcrita pelas regras) →
 * [lexicon] → sigla de 2–4 letras soletrada ([Token.Word.spell]) → [RuleTranscriber].
 * Saída de [phonemize]: palavras separadas por espaço, pontuação colada à palavra anterior (como no treino do Piper):
 * `"olá, tudo bem?"` → `olˈa, tˈudʊ bˈẽj̃?`. Determinístico e sem estado mutável (seguro entre threads).
 */
class G2p(
    private val lexicon: Lexicon = Lexicon.DEFAULT,
    sayAs: Map<String, String> = emptyMap(),
) {
    // Chaves em NFC e minúsculas, como as palavras que saem do TextNormalizer.
    private val sayAs: Map<String, String> = sayAs.mapKeys { TextNormalizer.compose(it.key).lowercase() }

    fun phonemize(text: String): String = phonemize(TextNormalizer.normalize(text))

    fun phonemize(tokens: List<Token>): String {
        val sb = StringBuilder()
        for (t in tokens) {
            when (t) {
                is Token.Punct -> sb.append(t.symbol)
                is Token.Word -> {
                    val ph = word(t)
                    if (ph.isEmpty()) continue
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(ph)
                }
            }
        }
        return sb.toString().trim()
    }

    /** Fonemas de uma palavra (sem espaços, exceto siglas soletradas e entradas de várias palavras). */
    fun word(token: Token.Word): String {
        val w = token.text
        sayAs[w]?.let { respelled ->
            return TextNormalizer.normalize(respelled).filterIsInstance<Token.Word>()
                .joinToString(" ") { lexicon[it.text] ?: RuleTranscriber.transcribe(it.text) }
        }
        lexicon[w]?.let { return it }
        if (token.spell) return w.mapNotNull { LETTER_NAMES[it] }.joinToString(" ")
        return RuleTranscriber.transcribe(w)
    }

    fun word(word: String): String = word(Token.Word(TextNormalizer.compose(word).lowercase()))

    companion object {
        /** Nome das letras (para soletrar siglas), no inventário Piper. */
        val LETTER_NAMES: Map<Char, String> = mapOf(
            'a' to "ˈa", 'b' to "bˈe", 'c' to "sˈe", 'd' to "dˈe", 'e' to "ˈɛ", 'f' to "ˈɛfɪ", 'g' to "ʒˈe",
            'h' to "aɡˈa", 'i' to "ˈi", 'j' to "ʒˈɔtɐ", 'k' to "kˈa", 'l' to "ˈɛlɪ", 'm' to "ˈẽmɪ", 'n' to "ˈẽnɪ",
            'o' to "ˈɔ", 'p' to "pˈe", 'q' to "kˈe", 'r' to "ˈɛxɪ", 's' to "ˈɛsɪ", 't' to "tˈe", 'u' to "ˈu",
            'v' to "vˈe", 'w' to "dˈabliʊ", 'x' to "ʃˈis", 'y' to "ˈipsilõ", 'z' to "zˈe",
            'á' to "ˈa", 'é' to "ˈɛ", 'í' to "ˈi", 'ó' to "ˈɔ", 'ú' to "ˈu", 'ç' to "sˈe",
        ).mapValues { PhonemeText.decompose(it.value) }
    }
}
