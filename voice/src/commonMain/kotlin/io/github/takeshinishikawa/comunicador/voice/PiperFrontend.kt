package io.github.takeshinishikawa.comunicador.voice

import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.g2p.G2p
import io.github.takeshinishikawa.comunicador.g2p.PhonemeIdEncoder
import io.github.takeshinishikawa.comunicador.g2p.PiperDiphthongs
import io.github.takeshinishikawa.comunicador.g2p.PiperVoiceConfig

/**
 * Entrada de uma execução do modelo Piper (VITS), no formato que o `.onnx` espera:
 * `input` int64 `[1, n]` = [ids], `input_lengths` int64 `[1]` = `n`, `scales` float `[3]` =
 * `noise_scale, length_scale, noise_w`. [unknownSymbols] = fonemas descartados por não estarem no mapa da voz.
 */
class PiperTensors(val ids: LongArray, val scales: FloatArray, val unknownSymbols: Int) {
    val inputShape: LongArray get() = longArrayOf(1L, ids.size.toLong())
    val inputLengths: LongArray get() = longArrayOf(ids.size.toLong())
}

/**
 * Texto → tensores do Piper, uma entrada por frase (TK-049): G2P de `:g2p` → fonemas (ditongos no formato da voz) → divisão por frase
 * (`.`, `!`, `?`) → IDs pelo `phoneme_id_map` **real** do `.onnx.json` empacotado ([config]). Sintetizar por frase
 * antecipa a 1ª sílaba de textos longos. Sem estado mutável (seguro entre threads).
 */
class PiperFrontend(
    private val config: PiperVoiceConfig,
    private val g2p: G2p = G2p(),
    log: SafeLog? = null,
) {
    private val encoder = PhonemeIdEncoder(config.phonemeIdMap, log)

    /**
     * Fonemas do texto inteiro, no formato da voz: os do G2P com os ditongos em coda trocados pelos *clusters* do
     * Piper 1.5 que o mapa da voz tiver ([PiperDiphthongs]); o encoder os casa como um símbolo (chave mais longa).
     */
    fun phonemize(text: String): String = PiperDiphthongs.toVoiceClusters(g2p.phonemize(text), config.phonemeIdMap)

    /**
     * Uma entrada por frase. [rate] = velocidade da fala (1 = a da voz; 1,3 = 30 % mais rápida): divide o
     * `length_scale` da voz (duração dos fonemas), sem mexer no timbre.
     */
    fun sentences(text: String, rate: Float = 1f): List<PiperTensors> = splitSentences(phonemize(text)).map { encode(it, rate) }

    fun encode(phonemes: String, rate: Float = 1f): PiperTensors {
        require(rate in MIN_RATE..MAX_RATE) { "velocidade fora de $MIN_RATE…$MAX_RATE" }
        val encoded = encoder.encode(phonemes)
        return PiperTensors(
            ids = encoded.ids,
            scales = floatArrayOf(config.noiseScale, config.lengthScale / rate, config.noiseW),
            unknownSymbols = encoded.unknownSymbols,
        )
    }

    companion object {
        private const val SENTENCE_END = ".!?"

        /** Faixa aceita de velocidade da fala ([sentences]). */
        const val MIN_RATE: Float = 0.5f
        const val MAX_RATE: Float = 2.5f

        /**
         * Divide o texto de fonemas depois de `.`, `!` ou `?` (sequências como `?!` ou `...` ficam juntas) seguidos de
         * espaço ou fim. A pontuação fica na frase (o Piper a usa na entonação). Trechos só com pontuação somem.
         */
        fun splitSentences(phonemes: String): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            var i = 0
            while (i < phonemes.length) {
                val c = phonemes[i]
                sb.append(c)
                val endsHere = c in SENTENCE_END &&
                    (i + 1 == phonemes.length || phonemes[i + 1] == ' ')
                if (endsHere) flush(sb, out)
                i++
            }
            flush(sb, out)
            return out
        }

        private fun flush(sb: StringBuilder, out: MutableList<String>) {
            val s = sb.toString().trim()
            sb.clear()
            if (s.any { it != ' ' && it !in ".,!?;:" }) out += s
        }
    }
}

/** Medidas da última fala do motor embutido (só números; para o painel do lab). */
data class SynthesisStats(
    val sentences: Int,
    /** ms da chamada até a 1ª amostra audível (cabeça de reprodução). */
    val firstAudioMillis: Long,
    /** ms de inferência da 1ª frase. */
    val firstSentenceSynthMillis: Long,
    /** ms de inferência somados. */
    val synthMillis: Long,
    /** ms de áudio gerado (sem as pausas entre frases). */
    val audioMillis: Long,
    /** síntese / áudio. */
    val rtf: Double,
    val unknownSymbols: Int,
    val threads: Int,
)
