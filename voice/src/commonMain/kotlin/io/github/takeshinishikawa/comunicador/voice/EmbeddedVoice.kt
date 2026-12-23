package io.github.takeshinishikawa.comunicador.voice

/**
 * Uma voz embutida (Piper medium pt_BR) empacotada no APK como asset. Os nomes dos assets são o contrato com o build
 * do app que a empacota (no lab: `lab/f0/build.gradle.kts`, que baixa com SHA-256 conferido e gera a int8).
 * [id] é estável (preferências e chave do teste cego); [label] vai para a tela.
 */
data class EmbeddedVoice(
    val id: String,
    val label: String,
    val modelAsset: String,
    val configAsset: String,
    val modelCardAsset: String,
    val int8: Boolean,
)

/**
 * Vozes embutidas do L07b (todas do `rhasspy/piper-voices`, mesmo `phoneme_id_map` de 166 entradas, `phoneme_type`
 * espeak, 22.050 Hz, 1 locutor — conferido nos `.onnx.json` — então o mesmo G2P e o mesmo runner servem às três).
 * faber fp32 é a referência (como publicada); as int8 são geradas no build por quantização dinâmica (pesos uint8).
 */
object EmbeddedVoices {
    private fun piper(name: String, int8: Boolean) = EmbeddedVoice(
        id = "$name-" + if (int8) "int8" else "fp32",
        label = "$name " + if (int8) "int8" else "fp32",
        modelAsset = "pt_BR-$name-medium" + if (int8) ".int8.onnx" else ".onnx",
        configAsset = "pt_BR-$name-medium.onnx.json",
        modelCardAsset = "pt_BR-$name-medium.MODEL_CARD.txt",
        int8 = int8,
    )

    val FABER_FP32: EmbeddedVoice = piper("faber", int8 = false)
    val FABER_INT8: EmbeddedVoice = piper("faber", int8 = true)
    val CADU_INT8: EmbeddedVoice = piper("cadu", int8 = true)
    val JEFF_INT8: EmbeddedVoice = piper("jeff", int8 = true)

    /** Ordem do seletor. */
    val ALL: List<EmbeddedVoice> = listOf(FABER_FP32, FABER_INT8, CADU_INT8, JEFF_INT8)

    /** Padrão até o teste com ouvintes decidir (TK-060): a voz já medida na F0. */
    val DEFAULT: EmbeddedVoice = FABER_FP32

    fun byId(id: String?): EmbeddedVoice = ALL.firstOrNull { it.id == id } ?: DEFAULT
}
