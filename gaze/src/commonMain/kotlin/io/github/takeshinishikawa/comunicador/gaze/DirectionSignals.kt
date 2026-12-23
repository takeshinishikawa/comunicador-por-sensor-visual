package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/**
 * Variante de sinal do estimador de direção (arquitetura §3, "duas variantes"; ADR-003). As duas são calculadas sobre
 * as **mesmas amostras**, sem tempo extra de calibração.
 * - [BLENDSHAPES]: vertical por `eyeLookUp − eyeLookDown`; horizontal pelo sinal de **maior amplitude calibrada** entre
 *   a íris e `eyeLookIn/Out` ([HorizontalSource], escolhido na calibração); exige blendshapes ligados.
 * - [IRIS_ONLY]: os dois eixos pela íris normalizada; serve ao degrau sem blendshapes da escada de desempenho.
 */
enum class SignalVariant { BLENDSHAPES, IRIS_ONLY }

/** Fonte do sinal horizontal de uma variante calibrada ([VariantCalibration.horizontalSource]). */
enum class HorizontalSource { IRIS, BLENDSHAPES }

/**
 * Sinais brutos (sem calibração) usados pelo estimador e pela coleta de calibração. Sem alocação; `NaN` = indisponível.
 * Sinais **sem convenção de lado obrigatória**: a calibração guarda o valor medido em cada alvo, então um eixo com sinal
 * trocado continua funcionando (o lado "direita" é o lado do bruto em que o alvo da direita caiu).
 */
object DirectionSignals {
    /**
     * Horizontal pela íris: média de `irisLeftX`/`irisRightX`. O sentido não é garantido (depende do extrator, do
     * espelhamento e da rotação); a calibração por lado medido absorve isso, então nada aqui depende de "> 0 = direita".
     */
    fun horizontal(f: FaceFeatures): Float = mean(f.irisLeftX, f.irisRightX)

    /**
     * Horizontal por blendshapes, na convenção do ARKit (que o Face Landmarker segue): `eyeLookInLeft` e
     * `eyeLookOutRight` = olhar para a **direita** do usuário; `eyeLookOutLeft` e `eyeLookInRight` = para a esquerda.
     * `((InLeft − OutLeft) + (OutRight − InRight)) / 2`, faixa −1…1; pela convenção, > 0 = direita do usuário, mas o
     * sentido real não é garantido e não importa (a calibração por lado absorve).
     *
     * Se o modelo rotular os olhos ao contrário (direito ↔ esquerdo), o sinal inverte **inteiro**, sem os dois olhos se
     * anularem: a calibração por lado medido absorve isso. `NaN` sem blendshapes.
     */
    fun horizontalBlendshapes(f: FaceFeatures): Float {
        if (!f.hasBlendshapes) return Float.NaN
        return ((f.eyeLookInLeft - f.eyeLookOutLeft) + (f.eyeLookOutRight - f.eyeLookInRight)) / 2f
    }

    /** Horizontal da [source]. */
    fun horizontal(f: FaceFeatures, source: HorizontalSource): Float = when (source) {
        HorizontalSource.IRIS -> horizontal(f)
        HorizontalSource.BLENDSHAPES -> horizontalBlendshapes(f)
    }

    /** Vertical só pela íris: média de `irisLeftY`/`irisRightY` (sentido absorvido pela calibração por lado). */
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
