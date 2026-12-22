package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs

/**
 * Calibração de um eixo: mediana do sinal bruto olhando o centro da tela ([neutral]) e cada extremo do eixo
 * ([positive] = alvo à direita / em cima; [negative] = alvo à esquerda / embaixo). Só números agregados.
 *
 * O sinal normalizado ([normalize]) é `0` no neutro e `±1` no extremo calibrado do lado correspondente; cada lado tem
 * escala própria (o neutro raramente fica no meio: em retrato a câmera fica acima da tela e o "centro" já parece
 * "baixo"). Não depende da convenção de sinal do sinal bruto: se o alvo "direita" mediu menos que o neutro, a direita
 * passa a ser o lado negativo do sinal bruto.
 */
data class AxisCalibration(val neutral: Float, val positive: Float, val negative: Float) {
    /** Distância do neutro ao extremo positivo, com sinal. */
    val positiveSpan: Float get() = positive - neutral

    /** Distância do neutro ao extremo negativo, com sinal. */
    val negativeSpan: Float get() = negative - neutral

    /**
     * Lado positivo utilizável: amplitude ≥ [minSpan] e do lado oposto ao negativo (ou, se os dois extremos caíram do
     * mesmo lado do neutro, só o de maior amplitude conta).
     */
    fun positiveUsable(minSpan: Float): Boolean = usable(positiveSpan, negativeSpan, minSpan)

    /** Lado negativo utilizável (mesma regra de [positiveUsable]). */
    fun negativeUsable(minSpan: Float): Boolean = usable(negativeSpan, positiveSpan, minSpan)

    /** `true` se os dois lados são utilizáveis. */
    fun isComplete(minSpan: Float): Boolean = positiveUsable(minSpan) && negativeUsable(minSpan)

    /**
     * Sinal bruto [raw] → normalizado (`+1` = extremo positivo, `−1` = extremo negativo). Lado inutilizável → `0` (sem
     * evidência nesse sentido). `NaN` entra, `NaN` sai.
     */
    fun normalize(raw: Float, minSpan: Float): Float {
        if (raw.isNaN() || !isFinite()) return Float.NaN
        val d = raw - neutral
        val pos = positiveSpan
        val neg = negativeSpan
        return when {
            d == 0f -> 0f
            sameSign(d, pos) && positiveUsable(minSpan) -> d / pos
            sameSign(d, neg) && negativeUsable(minSpan) -> -(d / neg)
            else -> 0f
        }
    }

    fun isFinite(): Boolean = neutral.isFinite() && positive.isFinite() && negative.isFinite()

    private fun usable(span: Float, other: Float, minSpan: Float): Boolean {
        if (!isFinite() || abs(span) < minSpan) return false
        return !sameSign(span, other) || abs(span) > abs(other)
    }

    private fun sameSign(a: Float, b: Float): Boolean = (a > 0f && b > 0f) || (a < 0f && b < 0f)
}

/** Calibração de uma [SignalVariant]: os dois eixos. */
data class VariantCalibration(val horizontal: AxisCalibration, val vertical: AxisCalibration)

/**
 * Calibração do estimador de direção para **uma orientação da tela** (retrato, paisagem...): o neutro muda com a
 * posição da câmera em relação à tela, então quem guarda escolhe a calibração pela orientação atual.
 * [blendshapes] é `null` quando a coleta não teve blendshapes. O horizontal é o mesmo sinal (íris) nas duas variantes.
 */
data class DirectionCalibration(val blendshapes: VariantCalibration?, val irisOnly: VariantCalibration) {
    fun forVariant(variant: SignalVariant): VariantCalibration? = when (variant) {
        SignalVariant.BLENDSHAPES -> blendshapes
        SignalVariant.IRIS_ONLY -> irisOnly
    }
}
