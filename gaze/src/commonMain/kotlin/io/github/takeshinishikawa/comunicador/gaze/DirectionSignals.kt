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
     * Olhos fechados: os dois `eyeBlink` acima de [closedBlink] (com blendshapes) ou as duas aberturas abaixo de
     * [closedOpenness]. Sem rosto não é "fechado": trate [FaceFeatures.facePresent] antes.
     */
    fun eyesClosed(f: FaceFeatures, closedOpenness: Float, closedBlink: Float): Boolean {
        val byBlink = f.hasBlendshapes && f.eyeBlinkLeft > closedBlink && f.eyeBlinkRight > closedBlink
        val byOpen = f.openLeft < closedOpenness && f.openRight < closedOpenness
        return byBlink || byOpen
    }

    internal fun mean(a: Float, b: Float): Float = when {
        a.isNaN() && b.isNaN() -> Float.NaN
        a.isNaN() -> b
        b.isNaN() -> a
        else -> (a + b) / 2f
    }
}
