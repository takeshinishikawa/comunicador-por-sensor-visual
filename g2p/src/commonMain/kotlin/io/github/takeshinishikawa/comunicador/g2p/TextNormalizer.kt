package io.github.takeshinishikawa.comunicador.g2p

/** Unidade de texto já normalizada para o G2P. */
sealed interface Token {
    /**
     * Palavra em minúsculas, só letras (com acentos do português). [spell] = sigla de 2–4 letras escrita toda em
     * maiúsculas no texto original: soletrar, a menos que o léxico tenha a palavra.
     */
    data class Word(val text: String, val spell: Boolean = false) : Token

    /** Pausa/entonação: um de `, . ? ! ; :` (o Piper tem ID para cada um). */
    data class Punct(val symbol: Char) : Token
}

/**
 * Normalização e tokenização PT-BR (TK-054), sem dependências: minúsculas, pontuação, números 0–999 por extenso,
 * abreviações básicas e siglas.
 *
 * - Números: 0–999 por extenso (masculino: "um", "dois"); com mais de 3 algarismos ou zero à esquerda ("007"), lidos
 *   algarismo por algarismo. Separador entre algarismos: `,` → "vírgula", `.` → "ponto". `%` → "por cento".
 * - Abreviações (com ponto, sem diferença de caixa): sr., sra., srta., dr., dra., prof., profa., av., pág., tel.,
 *   obs., etc. (`etc` também sem ponto); `nº`/`n°` → "número". O ponto da abreviação não vira pausa.
 * - Hífen, apóstrofo e outros símbolos separam palavras; símbolos sem leitura (emoji, aspas, parênteses) somem.
 * - Pontuação repetida ("...", "!!") vira uma pausa só.
 * - Sigla: palavra de 2–4 letras toda em maiúsculas num texto que tem minúsculas → [Token.Word.spell]. Limitação:
 *   uma palavra comum gritada no meio do texto ("Olá, TUDO bem?") também é marcada; o léxico/"como se fala" corrige.
 *   Texto todo em maiúsculas não marca nada (é ênfase).
 * - Acentos decompostos (letra + diacrítico combinante) são recompostos para as letras do português.
 */
object TextNormalizer {
    private const val PUNCT = ",.?!;:"

    private val ABBREVIATIONS = mapOf(
        "sr" to "senhor", "sra" to "senhora", "srta" to "senhorita", "dr" to "doutor", "dra" to "doutora",
        "prof" to "professor", "profa" to "professora", "av" to "avenida", "pág" to "página", "tel" to "telefone",
        "obs" to "observação", "etc" to "etcétera",
    )

    fun normalize(text: String): List<Token> {
        val s = compose(text)
        // Texto todo em maiúsculas ("QUERO ÁGUA") é ênfase, não siglas: nada é soletrado (o léxico ainda vale).
        val shouting = s.none { it.isLowerCase() }
        val out = ArrayList<Token>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isLetter() && c != 'º' && c != 'ª' -> i = readWord(s, i, out, shouting)
                c in '0'..'9' -> i = readNumber(s, i, out)
                c in PUNCT -> {
                    if ((out.lastOrNull() as? Token.Punct)?.symbol != c) out += Token.Punct(c)
                    i++
                }
                c == '%' -> { out.addWords("por cento"); i++ }
                c == '&' -> { out.addWords("e"); i++ }
                else -> i++
            }
        }
        return out
    }

    private fun readWord(s: String, start: Int, out: MutableList<Token>, shouting: Boolean): Int {
        var j = start
        while (j < s.length && s[j].isLetter() && s[j] != 'º' && s[j] != 'ª') j++
        val raw = s.substring(start, j)
        val lower = raw.lowercase()
        val abbr = ABBREVIATIONS[lower]
        val next = s.getOrNull(j)
        when {
            lower == "n" && (next == 'º' || next == '°') -> { out.addWords("número"); j++ }
            lower == "etc" -> out.addWords(abbr!!) // o ponto fica: "etc." costuma fechar a frase
            abbr != null && next == '.' -> { out.addWords(abbr); j++ }
            else -> out += Token.Word(lower, spell = !shouting && raw.length in 2..4 && raw.all { it.isUpperCase() })
        }
        return j
    }

    private fun readNumber(s: String, start: Int, out: MutableList<Token>): Int {
        var i = start
        while (true) {
            var j = i
            while (j < s.length && s[j] in '0'..'9') j++
            val digits = s.substring(i, j)
            if (digits.length <= 3 && !(digits.length > 1 && digits[0] == '0')) {
                out.addWords(NumberWords.cardinal(digits.toInt()))
            } else {
                digits.forEach { out.addWords(NumberWords.cardinal(it - '0')) }
            }
            // "3,5" → vírgula; "1.5" → ponto (só entre algarismos).
            if (j + 1 < s.length && (s[j] == ',' || s[j] == '.') && s[j + 1] in '0'..'9') {
                out.addWords(if (s[j] == ',') "vírgula" else "ponto")
                i = j + 1
            } else {
                return j
            }
        }
    }

    private fun MutableList<Token>.addWords(words: String) {
        words.split(' ').forEach { add(Token.Word(it)) }
    }

    // Letra base + diacrítico combinante → letra composta (só as do português; os outros diacríticos são descartados).
    private val COMPOSE: Map<String, Char> = buildMap {
        fun add(pairs: String, mark: Char) {
            for (k in pairs.indices step 2) put("${pairs[k]}$mark", pairs[k + 1])
        }
        add("aáeéiíoóuúAÁEÉIÍOÓUÚ", '\u0301')
        add("aàAÀ", '\u0300')
        add("aâeêoôAÂEÊOÔ", '\u0302')
        add("aãoõAÃOÕnñNÑ", '\u0303')
        add("cçCÇ", '\u0327')
        add("uüUÜ", '\u0308')
    }

    internal fun compose(text: String): String {
        if (text.none { it in '\u0300'..'\u036F' }) return text
        val sb = StringBuilder(text.length)
        for (c in text) {
            if (c !in '\u0300'..'\u036F') {
                sb.append(c)
                continue
            }
            val composed = if (sb.isNotEmpty()) COMPOSE["${sb.last()}$c"] else null
            if (composed != null) sb.setCharAt(sb.length - 1, composed)
        }
        return sb.toString()
    }
}

/** Números cardinais 0–999 por extenso, no masculino. */
object NumberWords {
    private val UNITS = listOf(
        "zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze",
        "treze", "catorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove",
    )
    private val TENS = listOf("", "", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa")
    private val HUNDREDS = listOf(
        "", "cento", "duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos",
        "novecentos",
    )

    fun cardinal(n: Int): String {
        require(n in 0..999) { "fora de 0..999" }
        if (n < 20) return UNITS[n]
        if (n == 100) return "cem"
        val parts = ArrayList<String>(3)
        val rest = n % 100
        if (n >= 100) parts += HUNDREDS[n / 100]
        if (rest in 1..19) parts += UNITS[rest]
        if (rest >= 20) {
            parts += TENS[rest / 10]
            if (rest % 10 > 0) parts += UNITS[rest % 10]
        }
        return parts.joinToString(" e ")
    }
}
