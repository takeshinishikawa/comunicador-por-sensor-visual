package io.github.takeshinishikawa.comunicador.gaze

/**
 * Saída esperada de [DirectionGoldenTest] (gerador sintético v1). Trechos `<letra><início em ms>`: C centro, L esquerda,
 * R direita, U cima, D baixo, ? desconhecido. Atualizar só com justificativa no PR.
 */
internal object DirectionGoldens {
    val values: Map<String, String> = mapOf(
        "sustained.raw.BLENDSHAPES" to
            "C0 ?900 C1066 U1666 ?3133 C3333 D4666 C6166 L7666 ?9133 C9500 R10666 C12166 U13666 ?13733 C13933 U14100",
        "sustained.raw.IRIS_ONLY" to
            "C0 ?900 C1066 U1666 ?3133 C3333 D4666 C6166 L7666 ?9133 C9500 R10666 C12166 U13666 ?13733 C13933 U14100",
        "sustained.filtered.BLENDSHAPES" to
            "C0 ?900 C1066 U1766 ?3133 C3333 D4766 C6266 L7733 ?9133 C9500 R10766 C12266 ?13733 C13933 U14166",
        "sustained.filtered.IRIS_ONLY" to
            "C0 ?900 C1066 U1766 ?3133 C3333 D4766 C6266 L7733 ?9133 C9500 R10766 C12266 ?13733 C13933 U14166",
        "saccades.raw.BLENDSHAPES" to
            "C0 D10133 C10333 D14833 C15033 L16133 C16333",
        "saccades.raw.IRIS_ONLY" to
            "C0 D10133 C10333 D14833 C15033 L16133 C16333",
        "saccades.filtered.BLENDSHAPES" to
            "C0 D10233 C10466 D14933 C15166 L16233 C16466",
        "saccades.filtered.IRIS_ONLY" to
            "C0 D10233 C10466 D14933 C15166 L16233 C16466",
        "face_loss.raw.BLENDSHAPES" to
            "C0 R166 ?333 C833 R1000 C3166 L4666 C7666 U9166 ?12033 C12533 D13666 ?14333 C14833",
        "face_loss.raw.IRIS_ONLY" to
            "C0 R166 ?333 C833 R1000 C3166 L4666 C7666 U9166 ?12033 C12533 D13666 ?14333 C14833",
        "face_loss.filtered.BLENDSHAPES" to
            "C0 R233 ?333 C833 R1066 C3266 L4766 C7800 U9266 ?12033 C12533 D13766 ?14333 C14833",
        "face_loss.filtered.IRIS_ONLY" to
            "C0 R233 ?333 C833 R1066 C3266 L4766 C7800 U9266 ?12033 C12533 D13766 ?14333 C14833",
        "down_blinks.raw.BLENDSHAPES" to
            "C0 D1666 ?2800 C3000 D3166 ?4866 C5000 D5166 ?6100 C6300 ?6333 C6533 D6700 ?6933 C7200 D7366 ?7966 C8200 ?8233 C8366 D8533 ?9333 C9533 D9700 C10666 ?10833 C10966",
        "down_blinks.raw.IRIS_ONLY" to
            "C0 D1666 ?2800 C3000 D3166 ?4866 C5000 D5166 ?6100 C6300 ?6333 C6533 D6700 ?6933 C7200 D7366 ?7966 C8200 ?8233 C8366 D8533 ?9333 C9533 D9700 C10666 ?10833 C10966",
        "down_blinks.filtered.BLENDSHAPES" to
            "C0 D1766 ?2800 C3000 D3233 ?4866 C5000 D5233 ?6100 C6300 ?6333 C6533 D6766 ?6933 C7200 D7433 ?7966 C8200 ?8233 C8366 D8600 ?9333 C9533 D9766 C10800 ?10833 C10966",
        "down_blinks.filtered.IRIS_ONLY" to
            "C0 D1766 ?2800 C3000 D3233 ?4866 C5000 D5233 ?6100 C6300 ?6333 C6533 D6766 ?6933 C7200 D7433 ?7966 C8200 ?8233 C8366 D8600 ?9333 C9533 D9766 C10800 ?10833 C10966",
        "no_blendshapes.raw.BLENDSHAPES" to
            "?0",
        "no_blendshapes.raw.IRIS_ONLY" to
            "C0 L1666 ?2966 C3166 R3333 ?4433 C4766 ?4833 C5033 U5200 D6166 C7666",
        "no_blendshapes.filtered.BLENDSHAPES" to
            "?0",
        "no_blendshapes.filtered.IRIS_ONLY" to
            "C0 L1766 ?2966 C3166 R3400 ?4433 C4766 ?4833 C5033 U5266 D6266 C7766",
    )
}
