package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/**
 * Quando a pálpebra está baixa **demais para ser olhar** ([ClosedEyes]). Valores de simulação (tabela em
 * `tools/replay/AGENTS.md`), a confirmar no aparelho.
 *
 * @property downOpennessRatio fechado com a abertura abaixo de `isto × abertura no BAIXO` calibrado...
 * @property downBlinkMargin ...**ou** com o `eyeBlink` acima de `BAIXO + isto × (1 − BAIXO)`.
 * @property releaseFraction depois de fechado, reabre só a esta fração do caminho entre o limite e a referência, nos dois sinais.
 * @property longMillis fechamento mais longo que isto não é piscada: BAIXO só volta com prova de olho aberto.
 * @property againMillis fechar de novo antes disto, sem prova de olho aberto no meio, também não é piscada: é um fechamento que oscila.
 * @property proofMillis prova: a pálpebra acima da metade do caminho entre BAIXO e centro, por este tempo seguido...
 * @property raisedMillis ...ou o olhar fora de BAIXO, sem fechar, por este tempo seguido (quem tem a pálpebra caída ou cansada).
 */
data class ClosedEyesParams(
    val downOpennessRatio: Float = 0.7f,
    val downBlinkMargin: Float = 0.25f,
    val releaseFraction: Float = 0.25f,
    val longMillis: Long = 500L,
    val againMillis: Long = 400L,
    val proofMillis: Long = 100L,
    val raisedMillis: Long = 300L,
) {
    init {
        require(downOpennessRatio in 0f..1f && downBlinkMargin in 0f..1f && releaseFraction in 0f..1f) { "frações fora de 0..1" }
        require(longMillis >= 0 && againMillis >= 0 && proofMillis >= 0 && raisedMillis >= 0) { "tempo negativo" }
    }
}

/**
 * Olhos fechados para a leitura do **app**: na dúvida, fechado. Com a pálpebra baixa a íris lida desce e parece um olhar
 * forte para BAIXO; [DirectionSignals.eyesClosed] só chama de fechado se os dois olhos passarem do limite nos dois sinais, e
 * um fechamento parcial, ou visto por um sinal só, virava "Não" (A56, 26/12/2026).
 *
 * - **Um sinal basta:** a média dos dois olhos da abertura **ou** do `eyeBlink` claramente além do BAIXO calibrado, que já
 *   tem a pálpebra baixa de quem olha para baixo. **Só com a leitura vertical para BAIXO** (ou sem leitura), que é onde o
 *   fechamento vira "Não".
 * - **Fora de BAIXO** vale o critério de antes, [DirectionSignals.eyesClosed] com os dois sinais do neutro: um sinal só, em quem
 *   quase não baixa a pálpebra ou a tem mais baixa que na calibração, calava a campainha.
 * - **Sem BAIXO calibrado**, a mesma regra de um sinal só, com os limites do neutro ([EyeClosure]); sem neutro, os fixos.
 * - **Piscada:** o quadro fechado não vale, e a direção de antes segue ao reabrir.
 * - **Fechamento longo ou que oscila** ([ClosedEyesParams.longMillis], [ClosedEyesParams.againMillis]): BAIXO não vale até haver
 *   prova de olho aberto. Rosto perdido no meio não é prova.
 *
 * **Limite físico:** pálpebra parada entre o limite e a altura do BAIXO dá os mesmos sinais de olhar para baixo.
 *
 * Só escalares do último quadro e tempos, em RAM. Uma thread por vez; sem alocação.
 */
internal class ClosedEyes(calibration: DirectionCalibration?, private val params: ClosedEyesParams, private val closure: EyeClosure) {
    // Limites de fechar, de reabrir e da prova de olho aberto. `NaN` = sinal sem referência.
    private val shutOpen: Float
    private val releaseOpen: Float
    private val proofOpen: Float
    private val shutBlink: Float
    private val releaseBlink: Float
    private val proofBlink: Float

    private val neutralOpen = calibration?.neutralOpenness ?: Float.NaN
    private val neutralBlink = calibration?.neutralBlink ?: Float.NaN

    init {
        val open = calibration?.neutralOpenness?.takeIf { it > 0f } ?: Float.NaN
        val downOpen = minOf(open, calibration?.downOpenness?.takeIf { it > 0f } ?: Float.NaN) // NaN se faltar um
        shutOpen = if (downOpen.isNaN()) closure.opennessRatio * open else params.downOpennessRatio * downOpen
        val openRef = if (downOpen.isNaN()) open else downOpen
        releaseOpen = between(shutOpen, openRef, params.releaseFraction)
        proofOpen = between(openRef, open, 0.5f)

        val blink = calibration?.neutralBlink ?: Float.NaN
        val downBlink = maxOf(blink, calibration?.downBlink ?: Float.NaN)
        shutBlink = if (downBlink.isNaN()) closure.blinkThreshold(blink) else downBlink + params.downBlinkMargin * (1f - downBlink)
        val blinkRef = if (downBlink.isNaN()) blink else downBlink
        releaseBlink = between(shutBlink, blinkRef, params.releaseFraction)
        proofBlink = between(blinkRef, blink, 0.5f)
    }

    private var shut = false
    private var shutSince = NONE
    private var reopenedAt = NONE
    private var proven = true
    private var doubtful = false
    private var liftedSince = NONE
    private var raisedSince = NONE

    fun reset() {
        shut = false
        shutSince = NONE
        reopenedAt = NONE
        proven = true
        doubtful = false
        liftedSince = NONE
        raisedSince = NONE
    }

    /**
     * Um quadro com rosto.
     * @param looksDown a posição lida passa do limiar de entrar em BAIXO, ou não há posição.
     * @param mayBeDown passa do limiar de **ficar** em BAIXO, mais perto do centro, ou não há posição.
     * @return `true` = não serve como olhar.
     */
    fun update(f: FaceFeatures, looksDown: Boolean, mayBeDown: Boolean): Boolean {
        val ts = f.tsNanos
        val open = DirectionSignals.mean(f.openLeft, f.openRight)
        val blink = if (f.hasBlendshapes) DirectionSignals.mean(f.eyeBlinkLeft, f.eyeBlinkRight) else Float.NaN
        val closed = if (mayBeDown) isShut(f, open, blink) else DirectionSignals.eyesClosed(f, closure, neutralOpen, neutralBlink)
        if (closed) {
            if (!shut) {
                shut = true
                shutSince = ts
                if (!proven && ts - reopenedAt < params.againMillis * NANOS_PER_MILLI) doubtful = true
            }
            if (ts - shutSince > params.longMillis * NANOS_PER_MILLI) doubtful = true
            liftedSince = NONE
            raisedSince = NONE
            return true
        }
        if (shut) {
            shut = false
            reopenedAt = ts
            proven = false
        }
        if (proven) return false
        // Comparação com NaN é falsa: sinal ausente não impede a prova do outro.
        val lifted = !(open < proofOpen) && !(blink > proofBlink)
        liftedSince = if (!lifted) NONE else if (liftedSince == NONE) ts else liftedSince
        raisedSince = if (looksDown) NONE else if (raisedSince == NONE) ts else raisedSince
        if (lasted(liftedSince, ts, params.proofMillis) || lasted(raisedSince, ts, params.raisedMillis)) {
            proven = true
            doubtful = false
        }
        return doubtful && mayBeDown
    }

    private fun isShut(f: FaceFeatures, open: Float, blink: Float): Boolean {
        val byOpen = !open.isNaN() && !shutOpen.isNaN()
        val byBlink = !blink.isNaN() && !shutBlink.isNaN()
        if (!byOpen && !byBlink) return DirectionSignals.eyesClosed(f, closure)
        return (byOpen && open < if (shut) releaseOpen else shutOpen) || (byBlink && blink > if (shut) releaseBlink else shutBlink)
    }

    private fun lasted(since: Long, now: Long, millis: Long) = since != NONE && now - since >= millis * NANOS_PER_MILLI

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val NANOS_PER_MILLI = 1_000_000L

        fun between(from: Float, to: Float, fraction: Float) = from + fraction * (to - from)
    }
}
