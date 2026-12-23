package io.github.takeshinishikawa.comunicador.g2p

/**
 * Metadados de uma voz Piper lidos do `.onnx.json` que acompanha o modelo: taxa de amostragem, escalas de inferência
 * (padrão da voz) e o `phoneme_id_map` real. Usado por `:voice` para montar a entrada do modelo; fica aqui porque
 * reaproveita o leitor JSON do mapa de fonemas.
 */
class PiperVoiceConfig(
    /** Hz do PCM que o modelo gera (`audio.sample_rate`). */
    val sampleRate: Int,
    /** `inference.noise_scale`. */
    val noiseScale: Float,
    /** `inference.length_scale` (> 1 = mais lento). */
    val lengthScale: Float,
    /** `inference.noise_w`. */
    val noiseW: Float,
    /** `num_speakers` (1 = voz de um locutor, sem entrada `sid`). */
    val numSpeakers: Int,
    val phonemeIdMap: PiperPhonemeIdMap,
) {
    init {
        require(sampleRate in 8_000..96_000) { "sample_rate fora do intervalo: $sampleRate" }
        require(lengthScale > 0f) { "length_scale precisa ser > 0" }
        require(numSpeakers >= 1) { "num_speakers precisa ser >= 1" }
    }

    companion object {
        // Padrões do Piper quando o .onnx.json não traz o bloco "inference".
        const val DEFAULT_NOISE_SCALE = 0.667f
        const val DEFAULT_LENGTH_SCALE = 1.0f
        const val DEFAULT_NOISE_W = 0.8f

        /** Lê o texto do `.onnx.json`. Erro de formato → [IllegalArgumentException]. */
        fun fromOnnxJson(json: String): PiperVoiceConfig {
            val root = MiniJson.parse(json) as? Map<*, *> ?: throw IllegalArgumentException(".onnx.json não é objeto")
            val audio = root["audio"] as? Map<*, *> ?: throw IllegalArgumentException("sem bloco audio")
            val sampleRate = (audio["sample_rate"] as? Number)?.toInt() ?: throw IllegalArgumentException("sem audio.sample_rate")
            val inference = root["inference"] as? Map<*, *> ?: emptyMap<String, Any?>()
            fun scale(key: String, default: Float): Float = (inference[key] as? Number)?.toFloat() ?: default
            return PiperVoiceConfig(
                sampleRate = sampleRate,
                noiseScale = scale("noise_scale", DEFAULT_NOISE_SCALE),
                lengthScale = scale("length_scale", DEFAULT_LENGTH_SCALE),
                noiseW = scale("noise_w", DEFAULT_NOISE_W),
                numSpeakers = (root["num_speakers"] as? Number)?.toInt() ?: 1,
                phonemeIdMap = PiperPhonemeIdMap.fromOnnxJson(json),
            )
        }
    }
}
