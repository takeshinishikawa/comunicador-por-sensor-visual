package io.github.takeshinishikawa.comunicador.core.model

/** Direção do olhar no modo direção (RF-10/11). [UNKNOWN] = sem rosto ou sinal insuficiente. */
enum class Direction { CENTER, LEFT, RIGHT, UP, DOWN, UNKNOWN }

/**
 * Saída do estimador de direção, já filtrada, para a camada de comando global e a seleção.
 * @property confidence 0…1.
 */
data class GazeSample(
    val tsNanos: Long,
    val direction: Direction,
    val confidence: Float,
    val qualityFlags: QualityFlags = QualityFlags.NONE,
) {
    init {
        require(confidence.isNaN().not() && confidence in 0f..1f) { "confidence fora de 0..1" }
    }
}

/** Ponto na tela em cm a partir do canto superior esquerdo (modo grade), com erro estimado em cm. */
data class ScreenPoint(val xCm: Float, val yCm: Float, val errorCm: Float)

/** Origem de um acionamento tipo chave. Na F0 só a piscada longa. */
enum class SwitchSource { LONG_BLINK }

/**
 * Acionamento tipo chave (varredura), emitido ao fim do gesto.
 * @property tsNanos fim do gesto; @property holdMillis duração do gesto.
 */
data class SwitchEvent(val tsNanos: Long, val source: SwitchSource, val holdMillis: Long) {
    init {
        require(holdMillis >= 0) { "holdMillis negativo" }
    }
}
