package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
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

    /**
     * Eixo **desligado de propósito** ([off], modo só vertical): não lê lado nenhum nem conta em distância ou deriva. Sem campo
     * próprio, para caber no que já se grava: extremos iguais ao neutro e sem MAD. Um eixo medido sempre tem MAD, então um lado
     * fraco, mesmo sem movimento nenhum, nunca passa por desligado.
     */
    val isOff: Boolean get() = isFinite() && positive == neutral && negative == neutral && neutralMad.isNaN()

    fun isFinite(): Boolean = neutral.isFinite() && positive.isFinite() && negative.isFinite()

    private fun usable(span: Float, other: Float, minSpan: Float): Boolean {
        if (!isFinite() || abs(span) < minSpan) return false
        return !sameSign(span, other) || abs(span) > abs(other)
    }

    private fun sameSign(a: Float, b: Float): Boolean = (a > 0f && b > 0f) || (a < 0f && b < 0f)

    companion object {
        /** Fator sobre a MAD do neutro para a amplitude mínima de um lado (≈ 2 desvios-padrão de ruído gaussiano). */
        const val DEFAULT_MAD_FACTOR: Float = 3f

        /** Eixo desligado ([isOff]) com o centro em [neutral]. */
        fun off(neutral: Float): AxisCalibration = AxisCalibration(neutral, positive = neutral, negative = neutral)
    }
}

/**
 * Calibração de uma [SignalVariant]: os dois eixos. [horizontalSource] diz de que sinal bruto é o [horizontal] (íris ou
 * `eyeLookIn/Out`); a variante só íris é sempre [HorizontalSource.IRIS].
 */
data class VariantCalibration(
    val horizontal: AxisCalibration,
    val vertical: AxisCalibration,
    val horizontalSource: HorizontalSource = HorizontalSource.IRIS,
)

/**
 * Calibração do estimador de direção para **uma orientação da tela** (retrato, paisagem...): o neutro muda com a
 * posição da câmera em relação à tela, então quem guarda escolhe a calibração pela orientação atual.
 * [blendshapes] é `null` quando a coleta não teve blendshapes. O horizontal da variante só íris é a íris; o da variante
 * com blendshapes é o de **maior amplitude calibrada** entre a íris e `eyeLookIn/Out` ([chooseHorizontal]).
 * [horizontalBlendshapes] guarda o eixo `eyeLookIn/Out` medido (escolhido ou não), para o laboratório; `null` sem
 * blendshapes ou em calibração antiga.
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
    val horizontalBlendshapes: AxisCalibration? = null,
    /** Pose da cabeça no alvo do centro (TK-222); `null` = desconhecida (calibração antiga): sem compensação de pose. */
    val neutralPose: NeutralPose? = null,
) {
    fun forVariant(variant: SignalVariant): VariantCalibration? = when (variant) {
        SignalVariant.BLENDSHAPES -> blendshapes
        SignalVariant.IRIS_ONLY -> irisOnly
    }

    /**
     * A mesma calibração para o modo só vertical, com o horizontal desligado ([AxisCalibration.isOff]) em todos os sinais. Serve para
     * ligar o modo sem calibrar de novo quando CIMA e BAIXO são fortes ([CalibrationGuide.isUsable]).
     */
    fun verticalOnly(): DirectionCalibration = copy(
        blendshapes = blendshapes?.let { it.copy(horizontal = AxisCalibration.off(it.horizontal.neutral)) },
        irisOnly = irisOnly.copy(horizontal = AxisCalibration.off(irisOnly.horizontal.neutral)),
        horizontalBlendshapes = horizontalBlendshapes?.let { AxisCalibration.off(it.neutral) },
    )

    /** Variante principal: blendshapes quando calibrada, senão só íris. */
    val primaryVariant: SignalVariant get() = if (blendshapes != null) SignalVariant.BLENDSHAPES else SignalVariant.IRIS_ONLY

    /**
     * Lados (CIMA, BAIXO, ESQUERDA, DIREITA) que a **variante principal** não reconhece: amplitude abaixo do mínimo
     * efetivo ([AxisCalibration.minSpanFor] com a base do sinal usado). Vazio = calibração completa. Quem coleta refaz
     * esses lados em vez de aceitar.
     */
    fun weakSides(config: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config()): Set<Direction> =
        weakSides(primaryVariant, config)

    /** Lados que a [variant] não reconhece (mesma regra); vazio se a variante não foi calibrada. */
    fun weakSides(variant: SignalVariant, config: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config()): Set<Direction> {
        val cal = forVariant(variant) ?: return emptySet()
        val out = LinkedHashSet<Direction>(4)
        val h = cal.horizontal
        val hMin = h.minSpanFor(minSpanBase(cal.horizontalSource, config), config.madFactor)
        val v = cal.vertical
        val vMin = v.minSpanFor(CalibratedDirectionEstimator.minSpanVerticalBase(variant, config), config.madFactor)
        if (!v.positiveUsable(vMin)) out += Direction.UP
        if (!v.negativeUsable(vMin)) out += Direction.DOWN
        if (!h.negativeUsable(hMin)) out += Direction.LEFT
        if (!h.positiveUsable(hMin)) out += Direction.RIGHT
        return out
    }

    companion object {
        /** Amplitude mínima fixa de um lado para o sinal horizontal da [source]. */
        fun minSpanBase(source: HorizontalSource, config: CalibratedDirectionEstimator.Config): Float =
            if (source == HorizontalSource.BLENDSHAPES) config.minSpanBlendshapes else config.minSpanIris

        /**
         * Qualidade de um eixo: o **menor** dos dois lados, em múltiplos da amplitude mínima efetiva (0 se os extremos
         * caíram do mesmo lado do neutro ou faltam números). Compara sinais de unidades diferentes (íris × blendshape).
         */
        fun axisQuality(axis: AxisCalibration?, base: Float, madFactor: Float = AxisCalibration.DEFAULT_MAD_FACTOR): Float {
            if (axis == null || !axis.isFinite()) return 0f
            val pos = axis.positiveSpan
            val neg = axis.negativeSpan
            if (!((pos > 0f && neg < 0f) || (pos < 0f && neg > 0f))) return 0f
            return minOf(abs(pos), abs(neg)) / axis.minSpanFor(base, madFactor)
        }

        /**
         * Horizontal da variante com blendshapes: o de maior [axisQuality] entre a íris e `eyeLookIn/Out` (empate ou
         * blendshapes ausentes → íris).
         */
        fun chooseHorizontal(
            iris: AxisCalibration,
            blendshapes: AxisCalibration?,
            config: CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(),
        ): Pair<AxisCalibration, HorizontalSource> {
            val qIris = axisQuality(iris, config.minSpanIris, config.madFactor)
            val qBlend = axisQuality(blendshapes, config.minSpanBlendshapes, config.madFactor)
            return if (blendshapes != null && qBlend > qIris) blendshapes to HorizontalSource.BLENDSHAPES else iris to HorizontalSource.IRIS
        }
    }
}
