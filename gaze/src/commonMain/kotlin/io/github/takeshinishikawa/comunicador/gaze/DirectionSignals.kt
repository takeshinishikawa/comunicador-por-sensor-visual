package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/**
 * Variante de sinal do estimador de direção (arquitetura §3, "duas variantes"; ADR-003). As duas são calculadas sobre
 * as **mesmas amostras**, sem tempo extra de calibração.
 * - [BLENDSHAPES]: vertical por `eyeLookUp − eyeLookDown`; exige blendshapes ligados.
 * - [IRIS_ONLY]: vertical pela íris normalizada; serve ao degrau sem blendshapes da escada de desempenho.
 *
 * O horizontal é a íris nas duas: o lado "Left/Right" dos blendshapes `eyeLookIn/Out` ainda não foi conferido no
 * aparelho, e a variante só muda o eixo vertical (o de maior risco, R1).
 */
enum class SignalVariant { BLENDSHAPES, IRIS_ONLY }

/**
 * Sinais brutos (sem calibração) usados pelo estimador e pela coleta de calibração. Sem alocação; `NaN` = indisponível.
 * Sinais **sem convenção de lado obrigatória**: a calibração guarda o valor medido em cada alvo, então um eixo com sinal
 * trocado continua funcionando.
 */
object DirectionSignals {
    /** Horizontal: média de `irisLeftX`/`irisRightX` (> 0 = direita do usuário pelo extrator). */
    fun horizontal(f: FaceFeatures): Float = mean(f.irisLeftX, f.irisRightX)

    /** Vertical só pela íris: média de `irisLeftY`/`irisRightY` (> 0 = para cima pelo extrator). */
    fun verticalIris(f: FaceFeatures): Float = mean(f.irisLeftY, f.irisRightY)

    /** Vertical por blendshapes: `(eyeLookUp L+R − eyeLookDown L+R) / 2`; `NaN` sem blendshapes. */
    fun verticalBlendshapes(f: FaceFeatures): Float {
        if (!f.hasBlendshapes) return Float.NaN
        val v = ((f.eyeLookUpLeft + f.eyeLookUpRight) - (f.eyeLookDownLeft + f.eyeLookDownRight)) / 2f
        return v // NaN se algum blendshape for NaN
    }

    /** Vertical da [variant]. */
    fun vertical(f: FaceFeatures, variant: SignalVariant): Float = when (variant) {
        SignalVariant.BLENDSHAPES -> verticalBlendshapes(f)
        SignalVariant.IRIS_ONLY -> verticalIris(f)
    }

    /**
     * Olhos fechados segundo [closure].
     *
     * - **Com referência do neutro calibrado** ([neutralOpenness] e/ou [neutralBlink] finitos): olhar para baixo abaixa
     *   a pálpebra e sobe `eyeBlink` sem ser piscada, então o critério é relativo ao centro. Com as duas referências e
     *   os dois sinais: fechado só se as duas aberturas ficarem abaixo de `opennessRatio × neutro` **e** os dois
     *   `eyeBlink` acima de [EyeClosure.blinkThreshold]. Só com uma delas (sem blendshapes, ou abertura `NaN`), vale a
     *   que houver.
     * - **Sem referência** (sem calibração): limites fixos — os dois `eyeBlink` acima de [EyeClosure.fixedBlink] ou as
     *   duas aberturas abaixo de [EyeClosure.fixedOpenness].
     *
     * Sem rosto não é "fechado": trate [FaceFeatures.facePresent] antes.
     */
    fun eyesClosed(
        f: FaceFeatures,
        closure: EyeClosure = EyeClosure(),
        neutralOpenness: Float = Float.NaN,
        neutralBlink: Float = Float.NaN,
    ): Boolean {
        val hasBlink = f.hasBlendshapes && !f.eyeBlinkLeft.isNaN() && !f.eyeBlinkRight.isNaN()
        val hasOpen = !f.openLeft.isNaN() && !f.openRight.isNaN()
        val relOpen = hasOpen && neutralOpenness.isFinite() && neutralOpenness > 0f
        val relBlink = hasBlink && neutralBlink.isFinite()
        if (!relOpen && !relBlink) {
            val byBlink = hasBlink && f.eyeBlinkLeft > closure.fixedBlink && f.eyeBlinkRight > closure.fixedBlink
            val byOpen = hasOpen && f.openLeft < closure.fixedOpenness && f.openRight < closure.fixedOpenness
            return byBlink || byOpen
        }
        val openLimit = closure.opennessRatio * neutralOpenness
        val byOpen = relOpen && f.openLeft < openLimit && f.openRight < openLimit
        val blinkLimit = closure.blinkThreshold(neutralBlink)
        val byBlink = relBlink && f.eyeBlinkLeft > blinkLimit && f.eyeBlinkRight > blinkLimit
        return when {
            relOpen && relBlink -> byOpen && byBlink
            relOpen -> byOpen
            else -> byBlink
        }
    }

    internal fun mean(a: Float, b: Float): Float = when {
        a.isNaN() && b.isNaN() -> Float.NaN
        a.isNaN() -> b
        b.isNaN() -> a
        else -> (a + b) / 2f
    }
}

/**
 * Critério de "olho fechado" ([DirectionSignals.eyesClosed]).
 * - [fixedOpenness]/[fixedBlink]: limites fixos, só sem referência do neutro (antes de calibrar e no alvo central da
 *   coleta).
 * - [opennessRatio]: com neutro, abertura abaixo de `opennessRatio × abertura do neutro` conta como fechando.
 * - [blinkRelative]: com neutro, `eyeBlink` acima de `neutro + blinkRelative × (1 − neutro)` conta como fechando.
 */
data class EyeClosure(
    val fixedOpenness: Float = 0.10f,
    val fixedBlink: Float = 0.55f,
    val opennessRatio: Float = 0.5f,
    val blinkRelative: Float = 0.6f,
) {
    init {
        require(opennessRatio in 0f..1f && blinkRelative in 0f..1f) { "razões devem ficar entre 0 e 1" }
    }

    /** Limiar de `eyeBlink` relativo ao [neutralBlink] calibrado. */
    fun blinkThreshold(neutralBlink: Float): Float = neutralBlink + blinkRelative * (1f - neutralBlink)
}
