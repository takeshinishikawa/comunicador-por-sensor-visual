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
data class AxisCalibration(
    val neutral: Float,
    val positive: Float,
    val negative: Float,
    /**
     * Desvio absoluto mediano (MAD) do sinal bruto olhando o centro: o ruído do neutro. `NaN` = desconhecido (só o
     * mínimo fixo vale, ver [minSpanFor]).
     */
    val neutralMad: Float = Float.NaN,
) {
    /**
     * Amplitude mínima efetiva de um lado: `max(base, madFactor × MAD do neutro)`. Um lado menor que o ruído do neutro
     * não distingue o extremo do centro (o ruído sozinho daria direção falsa). Sem MAD conhecido → [base].
     */
    fun minSpanFor(base: Float, madFactor: Float = DEFAULT_MAD_FACTOR): Float =
        if (neutralMad.isFinite() && neutralMad > 0f) maxOf(base, madFactor * neutralMad) else base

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

    companion object {
        /** Fator sobre a MAD do neutro para a amplitude mínima de um lado (≈ 2 desvios-padrão de ruído gaussiano). */
        const val DEFAULT_MAD_FACTOR: Float = 3f
    }
}

/** Calibração de uma [SignalVariant]: os dois eixos. */
data class VariantCalibration(val horizontal: AxisCalibration, val vertical: AxisCalibration)

/**
 * Calibração do estimador de direção para **uma orientação da tela** (retrato, paisagem...): o neutro muda com a
 * posição da câmera em relação à tela, então quem guarda escolhe a calibração pela orientação atual.
 * [blendshapes] é `null` quando a coleta não teve blendshapes. O horizontal é o mesmo sinal (íris) nas duas variantes.
 *
 * [neutralOpenness] (mediana da abertura média dos dois olhos) e [neutralBlink] (mediana do `eyeBlink` médio) no
 * centro servem de referência para "olho fechado" relativo ([DirectionSignals.eyesClosed]): olhar para baixo abaixa a
 * pálpebra e sobe `eyeBlink` sem ser piscada. `NaN` = desconhecido (vale o limite fixo).
 *
 * [downOpenness]/[downBlink]: as mesmas medianas no alvo de **baixo** — o quanto a pálpebra cai só por olhar para
 * baixo. O [LongBlinkDetector] usa como piso: fechamento precisa ficar claramente abaixo disso. `NaN` = desconhecido
 * (calibração antiga ou sem amostras; vale só o neutro).
 */
data class DirectionCalibration(
    val blendshapes: VariantCalibration?,
    val irisOnly: VariantCalibration,
    val neutralOpenness: Float = Float.NaN,
    val neutralBlink: Float = Float.NaN,
    val downOpenness: Float = Float.NaN,
    val downBlink: Float = Float.NaN,
) {
    fun forVariant(variant: SignalVariant): VariantCalibration? = when (variant) {
        SignalVariant.BLENDSHAPES -> blendshapes
        SignalVariant.IRIS_ONLY -> irisOnly
    }
}
