package io.github.takeshinishikawa.comunicador.core.model

/**
 * Para qual imagem a calibração vale: o neutro muda com a rotação da tela e com o quadro da câmera.
 * @property rotationDegrees rotação da tela: 0, 90, 180 ou 270.
 */
data class CalibrationKey(val rotationDegrees: Int, val frameWidth: Int, val frameHeight: Int) {
    init {
        require(rotationDegrees in ROTATIONS) { "rotação fora de $ROTATIONS" }
        require(frameWidth > 0 && frameHeight > 0) { "quadro sem tamanho" }
    }

    private companion object {
        val ROTATIONS = setOf(0, 90, 180, 270)
    }
}

/**
 * Calibração do olhar em forma de gravar: poucos números **agregados** (medianas, desvios, pose do neutro).
 *
 * **Proibido aqui (AGENTS.md §1):** quadro da câmera, ponto do rosto ou série por quadro. O teto de [MAX_VALUES] existe
 * para que nada disso caiba; não aumentar para fazer caber.
 *
 * @property schema versão da ordem de [values]; quem lê descarta o que não conhece. Quem converte é `:gaze`.
 * @property values `NaN` = desconhecido.
 */
data class StoredCalibration(val schema: Int, val values: List<Float>) {
    init {
        require(schema > 0) { "schema $schema" }
        require(values.size in 1..MAX_VALUES) { "${values.size} números (de 1 a $MAX_VALUES)" }
        require(values.none { it.isInfinite() }) { "número infinito" }
    }

    companion object {
        const val MAX_VALUES: Int = 64
    }
}
