package io.github.takeshinishikawa.comunicador.g2p

/**
 * Regras grafema→fonema do PT-BR (TK-055) para UMA palavra já normalizada (minúsculas, letras do português).
 *
 * Saída: fonemas no estilo IPA do inventário da voz Piper pt_BR (um símbolo por code point; nasal = vogal + U+0303;
 * acento tônico `ˈ` logo antes da vogal tônica, como nos dados de treino do Piper). Sotaque-alvo: PT-BR "geral"
 * (Sudeste), o da voz escolhida: `r` forte = [x], `r` em coda = [ɾ], `s` em coda = [s]/[z] (não chiado),
 * `t`/`d` + [i] = [tʃ]/[dʒ], `l` em coda = [w], vogais finais átonas [ɐ ɪ ʊ].
 *
 * Inventário usado: vogais `a ɐ e ɛ i ɪ o ɔ u ʊ`, nasais `ɐ̃ ẽ ĩ õ ũ`, semivogais `j w` (nasais `j̃ ʊ̃`),
 * consoantes `p b t d k ɡ f v s z ʃ ʒ m n ɲ l ʎ ɾ x` (`tʃ`/`dʒ` = 2 símbolos), tônica `ˈ`.
 *
 * O que as regras NÃO sabem (vai para o léxico, TK-056): `e`/`o` tônicos abertos sem acento gráfico ("festa",
 * "porta"), `x` = [ks]/[s]/[z] fora de `ex-` inicial, `qu`/`gu` com `u` pronunciado antes de e/i sem trema,
 * hiatos/ditongos irregulares, nasalização de "muito", estrangeirismos.
 */
object RuleTranscriber {
    /** Monossílabos e clíticos átonos: sem acento tônico. */
    private val ATONIC = setOf(
        "o", "a", "os", "as", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas", "e", "que", "se", "me",
        "te", "lhe", "lhes", "por", "com", "sem", "mas", "ou", "nem", "ao", "aos", "à", "às", "pra", "pro", "num",
    )

    private enum class Mark { NONE, ACUTE, CIRC, TILDE }

    private sealed class Seg
    private class V(val base: Char, val mark: Mark) : Seg() {
        var glide = false
        var afterH = false // "h" mudo entre vogais impede ditongo ("bahia", "saho")
    }
    private class C(val code: String) : Seg()

    fun transcribe(word: String): String {
        val segs = segment(word)
        markGlides(segs)
        val nuclei = segs.indices.filter { (segs[it] as? V)?.glide == false }
        val stressed = if (word in ATONIC) -1 else stressIndex(word, segs, nuclei)
        val vowels = arrayOfNulls<String>(segs.size)
        for (k in segs.indices) if (segs[k] is V) vowels[k] = vowel(segs, k, stressed, nuclei)
        val sb = StringBuilder()
        for (k in segs.indices) {
            when (val s = segs[k]) {
                is V -> sb.append(vowels[k])
                is C -> sb.append(consonant(segs, k, vowels))
            }
        }
        return sb.toString()
    }

    // ---------- 1. Segmentação (dígrafos, c/ç/g/q/s/x contextuais) ----------

    private fun vowelOf(c: Char): V? = when (c) {
        'a', 'à' -> V('a', Mark.NONE)
        'á' -> V('a', Mark.ACUTE)
        'â' -> V('a', Mark.CIRC)
        'ã' -> V('a', Mark.TILDE)
        'e' -> V('e', Mark.NONE)
        'é' -> V('e', Mark.ACUTE)
        'ê' -> V('e', Mark.CIRC)
        'i', 'y' -> V('i', Mark.NONE)
        'í' -> V('i', Mark.ACUTE)
        'o' -> V('o', Mark.NONE)
        'ó' -> V('o', Mark.ACUTE)
        'ô' -> V('o', Mark.CIRC)
        'õ' -> V('o', Mark.TILDE)
        'u', 'ü' -> V('u', Mark.NONE)
        'ú' -> V('u', Mark.ACUTE)
        else -> null
    }

    private fun isFront(c: Char?) = c != null && c in "eéêiíy"
    private fun isVowelLetter(c: Char?) = c != null && vowelOf(c) != null

    private fun segment(w: String): MutableList<Seg> {
        val out = ArrayList<Seg>(w.length)
        var i = 0
        fun at(k: Int) = w.getOrNull(k)
        while (i < w.length) {
            val c = w[i]
            val v = vowelOf(c)
            if (v != null) {
                if (i > 0 && w[i - 1] == 'h' && out.lastOrNull() is V) v.afterH = true
                out += v; i++; continue
            }
            when (c) {
                'c' -> when {
                    at(i + 1) == 'h' -> { out += C("ʃ"); i += 2 }
                    isFront(at(i + 1)) -> { out += C("S"); i++ }
                    else -> { out += C("k"); i++ }
                }
                'ç' -> { out += C("S"); i++ }
                'g', 'q' -> {
                    val k = if (c == 'g') "ɡ" else "k"
                    val u = at(i + 1)
                    when {
                        (u == 'u' || u == 'ü') && isFront(at(i + 2)) -> {
                            out += C(k); if (u == 'ü') out += C("w"); i += 2
                        }
                        (u == 'u' || u == 'ü') && isVowelLetter(at(i + 2)) -> { out += C(k); out += C("w"); i += 2 }
                        c == 'g' && isFront(u) -> { out += C("ʒ"); i++ }
                        else -> { out += C(k); i++ }
                    }
                }
                'l' -> if (at(i + 1) == 'h') { out += C("ʎ"); i += 2 } else { out += C("l"); i++ }
                'n' -> if (at(i + 1) == 'h') { out += C("ɲ"); i += 2 } else { out += C("n"); i++ }
                'r' -> if (at(i + 1) == 'r') { out += C("R"); i += 2 } else { out += C("r"); i++ }
                's' -> when {
                    at(i + 1) == 's' -> { out += C("S"); i += 2 }
                    at(i + 1) == 'ç' -> { out += C("S"); i += 2 }
                    at(i + 1) == 'c' && isFront(at(i + 2)) -> { out += C("S"); i += 2 }
                    else -> { out += C("s"); i++ }
                }
                'x' -> if (at(i + 1) == 'c' && isFront(at(i + 2))) { out += C("S"); i += 2 } else { out += C("x"); i++ }
                'h' -> i++ // mudo
                'j' -> { out += C("ʒ"); i++ }
                'b', 'd', 'f', 'k', 'm', 'p', 't', 'v', 'w', 'z' -> { out += C(c.toString()); i++ }
                else -> i++
            }
        }
        return out
    }

    // ---------- 2. Semivogais (ditongos decrescentes e nasais ão/ãe/õe) ----------

    private fun markGlides(segs: List<Seg>) {
        for (k in 1 until segs.size) {
            val v = segs[k] as? V ?: continue
            val prev = segs[k - 1] as? V ?: continue
            if (prev.glide || v.mark != Mark.NONE || v.afterH) continue
            if (prev.mark == Mark.TILDE && (v.base == 'e' || v.base == 'o')) { v.glide = true; continue }
            if (v.base != 'i' && v.base != 'u') continue
            if (prev.base == v.base) continue // "xiita", "duunviro": hiato
            v.glide = !hiatusAfter(segs, k)
        }
    }

    /**
     * i/u depois de vogal é hiato antes de m/n em coda, nh, ou r/l/z em coda ("ainda", "rainha", "sair", "juiz"), e
     * antes de outro i/u final ("caiu", "saiu": o 1º é núcleo, o 2º semivogal).
     */
    private fun hiatusAfter(segs: List<Seg>, k: Int): Boolean {
        val nextV = segs.getOrNull(k + 1) as? V
        if (nextV != null) {
            val rest = segs.subList(k + 2, segs.size)
            return nextV.mark == Mark.NONE && (nextV.base == 'i' || nextV.base == 'u') && nextV.base != (segs[k] as V).base &&
                (rest.isEmpty() || (rest.size == 1 && isCons(rest[0], "s")))
        }
        val next = segs.getOrNull(k + 1) as? C ?: return false
        val after = segs.getOrNull(k + 2)
        val coda = after == null || after is C
        return when (next.code) {
            "ɲ" -> true
            "m", "n", "r", "l", "z" -> coda
            else -> false
        }
    }

    // ---------- 3. Tonicidade ----------

    private val PAROXYTONE_ENDINGS = listOf("a", "e", "o", "as", "es", "os", "am", "em", "ens")

    private fun stressIndex(word: String, segs: List<Seg>, nuclei: List<Int>): Int {
        if (nuclei.isEmpty()) return -1
        nuclei.firstOrNull { (segs[it] as V).mark == Mark.ACUTE || (segs[it] as V).mark == Mark.CIRC }?.let { return it }
        nuclei.firstOrNull { (segs[it] as V).mark == Mark.TILDE }?.let { return it }
        val paroxytone = PAROXYTONE_ENDINGS.any { word.endsWith(it) }
        return if (paroxytone && nuclei.size >= 2) nuclei[nuclei.size - 2] else nuclei.last()
    }

    // ---------- 4. Vogais ----------

    private fun isCons(s: Seg?, vararg codes: String) = s is C && (codes.isEmpty() || s.code in codes)

    /** Vogal seguida de m/n em coda (antes de consoante ou no fim): nasal, e o m/n some. */
    private fun nasalCoda(segs: List<Seg>, k: Int): Boolean {
        val next = segs.getOrNull(k + 1)
        if (!isCons(next, "m", "n")) return false
        val after = segs.getOrNull(k + 2)
        return after == null || after is C
    }

    /** Tônica antes de m/n/nh em ataque: nasalizada no PT-BR ("cama", "banho", "uma"). */
    private fun nasalOnsetAfter(segs: List<Seg>, k: Int): Boolean {
        val next = segs.getOrNull(k + 1)
        return isCons(next, "ɲ") || (isCons(next, "m", "n") && segs.getOrNull(k + 2) is V)
    }

    /** Última vogal núcleo, átona, seguida só de `s` (ou nada): "casa", "verde", "gatos". */
    private fun finalUnstressed(segs: List<Seg>, k: Int, stressed: Int, nuclei: List<Int>): Boolean {
        if (k == stressed || k != nuclei.lastOrNull()) return false
        val rest = segs.subList(k + 1, segs.size)
        return rest.isEmpty() || (rest.size == 1 && isCons(rest[0], "s"))
    }

    private fun endsWith(segs: List<Seg>, k: Int, vararg codes: String): Boolean =
        segs.size == k + 1 + codes.size && codes.indices.all { isCons(segs[k + 1 + it], codes[it]) }

    private fun vowel(segs: List<Seg>, k: Int, stressed: Int, nuclei: List<Int>): String {
        val v = segs[k] as V
        if (v.glide) {
            val prevNasal = (segs[k - 1] as V).mark == Mark.TILDE
            return when {
                prevNasal && (v.base == 'e' || v.base == 'i') -> "j\u0303"
                prevNasal -> "ʊ\u0303"
                v.base == 'i' -> "j"
                else -> "w"
            }
        }
        val isStressed = k == stressed
        val tone = if (isStressed) "ˈ" else ""
        // Terminações nasais: -em/-ens → [ẽj̃], -am átono → [ɐ̃ʊ̃] ("homem", "bem", "falam").
        if (v.base == 'e' && (endsWith(segs, k, "m") || endsWith(segs, k, "n", "s"))) return "${tone}e\u0303j\u0303"
        if (v.base == 'a' && !isStressed && endsWith(segs, k, "m")) return "ɐ\u0303ʊ\u0303"
        val nasal = v.mark == Mark.TILDE || nasalCoda(segs, k) || (isStressed && nasalOnsetAfter(segs, k))
        val final = finalUnstressed(segs, k, stressed, nuclei)
        // Hiato pós-tônico final ("vídeo", "óleo", "mágoa"): e/o átonos antes da última vogal viram [i]/[u].
        if (!isStressed && k > stressed && stressed >= 0 && !nasal && (v.base == 'e' || v.base == 'o') &&
            v.mark == Mark.NONE && segs.getOrNull(k + 1) is V && finalUnstressed(segs, k + 1, stressed, nuclei)
        ) return if (v.base == 'e') "i" else "u"
        val sym = when (v.base) {
            'a' -> when {
                nasal -> "ɐ\u0303"
                v.mark == Mark.CIRC || final -> "ɐ"
                else -> "a"
            }
            'e' -> when {
                nasal -> "e\u0303"
                v.mark == Mark.ACUTE -> "ɛ"
                final -> "ɪ"
                else -> "e"
            }
            'o' -> when {
                nasal -> "o\u0303"
                v.mark == Mark.ACUTE -> "ɔ"
                final -> "ʊ"
                else -> "o"
            }
            'i' -> if (nasal) "i\u0303" else "i"
            else -> if (nasal) "u\u0303" else "u"
        }
        return tone + sym
    }

    // ---------- 5. Consoantes ----------

    private val VOICED = setOf("b", "d", "ɡ", "v", "ʒ", "m", "n", "l", "r", "R", "ɲ", "ʎ", "z")

    private fun startsWithI(s: String?): Boolean {
        val t = s?.removePrefix("ˈ") ?: return false
        return t.startsWith("i") || t.startsWith("ɪ")
    }

    private fun consonant(segs: List<Seg>, k: Int, vowels: Array<String?>): String {
        val c = (segs[k] as C).code
        val prev = segs.getOrNull(k - 1)
        val next = segs.getOrNull(k + 1)
        val nextVowel = if (next is V) vowels[k + 1] else null
        return when (c) {
            "t" -> if (startsWithI(nextVowel)) "tʃ" else "t"
            "d" -> if (startsWithI(nextVowel)) "dʒ" else "d"
            "S" -> "s"
            "s" -> when {
                k == 0 -> "s"
                next is V -> if (prev is V) "z" else "s"
                next == null -> "s"
                else -> if ((next as C).code in VOICED) "z" else "s"
            }
            "z" -> when {
                next == null -> "s"
                next is C -> if (next.code in VOICED) "z" else "s"
                else -> "z"
            }
            "r" -> when {
                k == 0 -> "x"
                prev is C && prev.code in setOf("n", "l", "s", "z") -> "x"
                else -> "ɾ"
            }
            "R" -> "x"
            "l" -> if (prev is V && (next == null || next is C)) "w" else "l"
            "m", "n" -> if (next is V || prev !is V) c else "" // coda: a vogal anterior já saiu nasal
            "x" -> when {
                k == 1 && prev is V && prev.base == 'e' -> if (next is V) "z" else "s" // ex- inicial
                else -> "ʃ"
            }
            else -> c
        }
    }
}

/** Texto de fonemas no formato do Piper: um símbolo por code point, nasal decomposta (vogal + U+0303, como NFD). */
object PhonemeText {
    private val PRECOMPOSED = mapOf('ã' to "a\u0303", 'ẽ' to "e\u0303", 'ĩ' to "i\u0303", 'õ' to "o\u0303", 'ũ' to "u\u0303")

    private val COMPOSED: Map<String, Char> = PRECOMPOSED.entries.associate { (k, v) -> v to k }

    /** Decompõe vogais nasais pré-compostas (`õ` → `o` + U+0303); o resto fica igual. */
    fun decompose(s: String): String =
        if (s.none { it in PRECOMPOSED }) s else buildString { s.forEach { c -> append(PRECOMPOSED[c] ?: c) } }

    /** Recompõe (NFC) vogal + U+0303 em vogal nasal pré-composta (`o` + U+0303 → `õ`); `ɐ̃` não tem forma composta. */
    fun compose(s: String): String {
        if ('\u0303' !in s) return s
        val sb = StringBuilder(s.length)
        for (c in s) {
            val composed = if (c == '\u0303' && sb.isNotEmpty()) COMPOSED["${sb.last()}$c"] else null
            if (composed != null) sb.setCharAt(sb.length - 1, composed) else sb.append(c)
        }
        return sb.toString()
    }

    /** Decomposição de uma vogal nasal pré-composta, ou null. */
    fun decompositionOf(c: Char): String? = PRECOMPOSED[c]
}
