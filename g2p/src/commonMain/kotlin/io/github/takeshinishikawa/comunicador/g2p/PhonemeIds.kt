package io.github.takeshinishikawa.comunicador.g2p

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SafeLog

/**
 * `phoneme_id_map` de uma voz Piper (lido do `.onnx.json` do modelo): símbolo → IDs. Quase todo símbolo é 1 code point;
 * vozes do Piper ≥ 1.5 têm também *clusters* de 2 símbolos (ex.: `aɪ`, `oʊ`), casados primeiro pelo [PhonemeIdEncoder].
 * Constantes do Piper: pad `_`, bos `^`, eos `$` — precisam existir no mapa.
 */
class PiperPhonemeIdMap(map: Map<String, List<Int>>) {
    private val ids: Map<String, IntArray> = map.mapValues { it.value.toIntArray() }

    init {
        for (k in listOf(PAD, BOS, EOS)) require(k in ids) { "phoneme_id_map sem '$k'" }
        require(ids.values.all { it.isNotEmpty() }) { "phoneme_id_map com lista de IDs vazia" }
    }

    val symbols: Set<String> get() = ids.keys

    /** Maior chave do mapa, em `Char`s (1 sem clusters; 2 com os clusters do Piper 1.5). */
    val maxSymbolLength: Int = ids.keys.maxOf { it.length }

    operator fun get(symbol: String): IntArray? = ids[symbol]

    companion object {
        const val PAD = "_"
        const val BOS = "^"
        const val EOS = "$"

        /** Lê `phoneme_id_map` (e confere `phoneme_type`, se houver: precisa ser `espeak`) do texto do `.onnx.json`. */
        fun fromOnnxJson(json: String): PiperPhonemeIdMap {
            val root = MiniJson.parse(json) as? Map<*, *> ?: throw IllegalArgumentException(".onnx.json não é objeto")
            val type = root["phoneme_type"]
            require(type == null || type == "espeak") { "phoneme_type '$type' não suportado (esperado espeak)" }
            val raw = root["phoneme_id_map"] as? Map<*, *> ?: throw IllegalArgumentException("sem phoneme_id_map")
            val map = raw.entries.associate { (k, v) ->
                val list = (v as? List<*>)?.map { (it as? Long)?.toInt() ?: throw IllegalArgumentException("ID não inteiro em '$k'") }
                    ?: throw IllegalArgumentException("IDs de '$k' não são lista")
                (k as String) to list
            }
            return PiperPhonemeIdMap(map)
        }
    }
}

/** IDs para o modelo (int64, como o ONNX espera) e quantos símbolos foram descartados por não estarem no mapa. */
class EncodedPhonemes(val ids: LongArray, val unknownSymbols: Int)

/**
 * Fonemas → IDs Piper (TK-057), determinístico: `^ _ f1 _ f2 _ … fn _ $` (bos, pad depois de cada símbolo, eos —
 * o mesmo intercalado de pad do piper-phonemize). **Casamento guloso pela chave mais longa:** em cada posição tenta
 * primeiro a maior chave do mapa (ex.: o *cluster* `aɪ` do Piper 1.5, um ID só, como no treino) e só depois o code
 * point sozinho; sem clusters no mapa, cada code point é um símbolo. Espaço e pontuação também têm ID. A entrada é recomposta para NFC (vogal + U+0303 → vogal nasal pré-composta) e, se o mapa
 * não tiver a forma composta mas tiver as partes (caso do mapa padrão do Piper, com o til combinante), volta a ser
 * decomposta só para esse símbolo: NFC ou NFD na entrada dão os mesmos IDs.
 * Símbolo fora do mapa é descartado e vira evento [EventCode.G2P_UNKNOWN_PHONEME] em [log] UMA vez por símbolo
 * distinto em cada [encode] (v1 = code point, v2 = 1ª posição no texto recomposto); nunca exceção: a voz não pode
 * calar por causa de um símbolo. Sem estado mutável entre chamadas (seguro entre threads).
 */
class PhonemeIdEncoder(private val map: PiperPhonemeIdMap, private val log: SafeLog? = null) {
    private val pad = map[PiperPhonemeIdMap.PAD]!!
    private val bos = map[PiperPhonemeIdMap.BOS]!!
    private val eos = map[PiperPhonemeIdMap.EOS]!!

    fun encode(input: String): EncodedPhonemes {
        val phonemes = canonical(input)
        val reported = HashSet<Int>()
        val out = ArrayList<Long>(phonemes.length * 2 + 4)
        fun add(a: IntArray) = a.forEach { out += it.toLong() }
        add(bos); add(pad)
        var unknown = 0
        var i = 0
        while (i < phonemes.length) {
            val cluster = longestClusterAt(phonemes, i)
            if (cluster != null) {
                add(map[cluster]!!); add(pad)
                i += cluster.length
                continue
            }
            val c = phonemes[i]
            val len = if (c.isHighSurrogate() && i + 1 < phonemes.length && phonemes[i + 1].isLowSurrogate()) 2 else 1
            val symbol = phonemes.substring(i, i + len)
            val ids = map[symbol]
            if (ids == null) {
                unknown++
                val codePoint = if (len == 2) (((c.code - 0xD800) shl 10) or (phonemes[i + 1].code - 0xDC00)) + 0x10000 else c.code
                if (reported.add(codePoint)) log?.event(EventCode.G2P_UNKNOWN_PHONEME, codePoint.toLong(), i.toLong())
            } else {
                add(ids); add(pad)
            }
            i += len
        }
        add(eos)
        return EncodedPhonemes(out.toLongArray(), unknown)
    }

    // Maior chave de 2+ Chars do mapa que começa em [i], ou null.
    private fun longestClusterAt(phonemes: String, i: Int): String? {
        for (len in minOf(map.maxSymbolLength, phonemes.length - i) downTo 2) {
            val candidate = phonemes.substring(i, i + len)
            if (map[candidate] != null) return candidate
        }
        return null
    }

    // NFC; vogal nasal composta que o mapa não tem, mas cujas partes tem, volta a vogal + U+0303.
    private fun canonical(input: String): String {
        val nfc = PhonemeText.compose(input)
        if (nfc.none { PhonemeText.decompositionOf(it) != null }) return nfc
        return buildString {
            for (c in nfc) {
                val parts = PhonemeText.decompositionOf(c)
                val useParts = parts != null && map[c.toString()] == null && parts.all { map[it.toString()] != null }
                if (useParts) append(parts) else append(c)
            }
        }
    }
}

/**
 * Ditongos decrescentes orais no formato da voz (ADR-004, Piper ≥ 1.5). O G2P escreve ditongos com semivogal (`aj`,
 * `ow`…, notação da regressão); vozes do Piper 1.5 foram treinadas com *clusters* de 2 símbolos e um ID só (`aɪ aʊ ɔɪ
 * eɪ oʊ`, IDs ~161–165 no `phoneme_id_map` real). [toVoiceClusters] troca vogal + semivogal **em coda** (seguida de
 * consoante, espaço, pontuação ou fim) pelo cluster, **só se o mapa da voz tiver esse cluster** (mapa sem clusters →
 * texto igual). Semivogal antes de vogal (`pɾˈajɐ`, `majˈɔɾ`) é ataque da sílaba seguinte e fica; ditongo nasal
 * (`ẽj̃`, `ɐ̃ʊ̃`) e ditongos sem cluster no mapa (`ew`, `ɛj`, `uj`…) também ficam.
 */
object PiperDiphthongs {
    /** Ditongo do G2P → cluster do Piper 1.5. */
    val CLUSTERS: Map<String, String> = mapOf(
        "aj" to "a\u026A", "aw" to "a\u028A", "\u0254j" to "\u0254\u026A", "ej" to "e\u026A", "ow" to "o\u028A",
    )

    private const val VOWELS = "aeiouɐɛɔɪʊəãẽĩõũ"
    private const val STRESS = "ˈˌ"

    fun toVoiceClusters(phonemes: String, map: PiperPhonemeIdMap): String {
        val available = CLUSTERS.filterValues { map[it] != null }
        if (available.isEmpty() || phonemes.length < 2) return phonemes
        val sb = StringBuilder(phonemes.length)
        var i = 0
        while (i < phonemes.length) {
            val cluster = if (i + 1 < phonemes.length) available[phonemes.substring(i, i + 2)] else null
            if (cluster != null && isCoda(phonemes, i + 2)) {
                sb.append(cluster)
                i += 2
            } else {
                sb.append(phonemes[i])
                i++
            }
        }
        return sb.toString()
    }

    // A semivogal que termina antes de [next] está em coda? Não se vier til (ditongo nasal) ou vogal (mesmo depois do
    // acento): aí é ataque da sílaba seguinte.
    private fun isCoda(s: String, next: Int): Boolean {
        if (next < s.length && s[next] == '\u0303') return false
        var k = next
        while (k < s.length && s[k] in STRESS) k++
        return k >= s.length || s[k] !in VOWELS
    }
}

/** Leitor JSON mínimo (objeto, lista, texto, número inteiro/decimal, true/false/null) para o `.onnx.json`. */
internal object MiniJson {
    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.ws()
        require(p.i == text.length) { "JSON: lixo após o valor (posição ${p.i})" }
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun ws() { while (i < s.length && s[i] in " \t\r\n") i++ }

        fun value(): Any? {
            ws()
            require(i < s.length) { "JSON: fim inesperado" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw IllegalArgumentException("JSON: '$c' na posição $i")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "JSON: esperado $word na posição $i" }
            i += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            ws()
            if (s.getOrNull(i) == '}') { i++; return m }
            while (true) {
                ws()
                require(s.getOrNull(i) == '"') { "JSON: chave esperada na posição $i" }
                val k = str()
                ws()
                require(s.getOrNull(i) == ':') { "JSON: ':' esperado na posição $i" }
                i++
                m[k] = value()
                ws()
                when (s.getOrNull(i)) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> throw IllegalArgumentException("JSON: ',' ou '}' esperado na posição $i")
                }
            }
        }

        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++
            ws()
            if (s.getOrNull(i) == ']') { i++; return l }
            while (true) {
                l += value()
                ws()
                when (s.getOrNull(i)) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> throw IllegalArgumentException("JSON: ',' ou ']' esperado na posição $i")
                }
            }
        }

        private fun str(): String {
            val sb = StringBuilder()
            i++
            while (true) {
                require(i < s.length) { "JSON: texto sem fim" }
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(i < s.length) { "JSON: escape sem fim" }
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(i + 4 <= s.length) { "JSON: \\u incompleto" }
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> throw IllegalArgumentException("JSON: escape \\$e inválido")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val t = s.substring(start, i)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: throw IllegalArgumentException("JSON: número '$t'")
        }
    }
}
