package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.SwitchEvent
import io.github.takeshinishikawa.comunicador.core.model.SwitchSource

/**
 * Detector de **piscada longa** (TK-035, HU-011): olhos fechados por pelo menos [Config.minHoldMillis] viram um
 * [SwitchEvent] ([SwitchSource.LONG_BLINK]) emitido **ao reabrir** (fim do gesto), com a duração do fechamento.
 *
 * - **Olho fechado** relativo à abertura e ao `eyeBlink` do neutro calibrado ([neutralOpenness]/[neutralBlink]), como
 *   [DirectionSignals.eyesClosed], **mais um piso pelo alvo de BAIXO** da calibração ([downOpenness]/[downBlink]):
 *   olhar para baixo abaixa a pálpebra e sobe `eyeBlink` sem ser piscada, então o fechamento precisa ficar claramente
 *   abaixo do BAIXO calibrado — abertura < `min(neutro × opennessRatio, BAIXO × [Config.downOpennessRatio])` **e**
 *   `eyeBlink` > `max(limiar do neutro, BAIXO + [Config.downBlinkMargin] × (1 − BAIXO))` (só o critério disponível
 *   se faltar blendshape/abertura). **Histerese:** depois de fechado, só reabre quando a abertura passa do ponto a
 *   [Config.releaseFraction] do caminho entre o limite de entrada e a referência (BAIXO, ou neutro sem BAIXO) — ou o
 *   `eyeBlink` cai na mesma proporção —, para tremulação na rampa não partir o gesto. Sem neutro, limites fixos sem
 *   histerese (olhar para baixo pode então parecer olho fechado — calibre antes).
 * - **Piscadas normais (100–400 ms) nunca disparam**: [Config.minHoldMillis] fica entre 500 e 3.000 ms (padrão 1.000 ms,
 *   a confirmar na F0).
 * - **Sem rosto** durante o fechamento cancela o gesto (não dispara ao voltar o rosto).
 * - **Reabertura curta** (até [Config.gapToleranceMillis], **desligada por padrão**) no meio do fechamento pode ser
 *   tratada como ruído do rastreador e não encerrar o gesto; com ela o evento sai [Config.gapToleranceMillis] depois da
 *   reabertura (`tsNanos` = início da reabertura). Desligada porque emenda duas piscadas lentas seguidas num falso
 *   acionamento (visto na série sintética com piscadas de 400–800 ms); ligar só se a F0 mostrar piscadas longas
 *   perdidas por tremulação do rastreador.
 * - **Fechamento longo demais** (> [Config.maxHoldMillis]) é descanso de olhos, não comando: ignorado.
 * - **Refratário:** gesto que **começa** menos de [Config.refractoryMillis] depois do último evento é ignorado.
 *
 * Tempo pelos `tsNanos` dos quadros; só contadores em RAM. Uma thread por vez; sem alocação além do evento emitido.
 */
class LongBlinkDetector(
    private val neutralOpenness: Float = Float.NaN,
    private val neutralBlink: Float = Float.NaN,
    val config: Config = Config(),
    private val downOpenness: Float = Float.NaN,
    private val downBlink: Float = Float.NaN,
) {
    /** Usa as referências de olho fechado (neutro e BAIXO) da [calibration] (limites fixos se `null`). */
    constructor(calibration: DirectionCalibration?, config: Config = Config()) : this(
        calibration?.neutralOpenness ?: Float.NaN,
        calibration?.neutralBlink ?: Float.NaN,
        config,
        calibration?.downOpenness ?: Float.NaN,
        calibration?.downBlink ?: Float.NaN,
    )

    data class Config(
        /** Duração mínima do fechamento (500–3.000 ms; padrão 1.000 ms — **confirmar na F0**, TK-037). */
        val minHoldMillis: Long = 1_000L,
        /** Fechamento acima disto é descanso, não comando. */
        val maxHoldMillis: Long = 5_000L,
        /** Reabertura até este tempo no meio do fechamento não encerra o gesto (0 = desligado). */
        val gapToleranceMillis: Long = 0L,
        val refractoryMillis: Long = 1_000L,
        val closure: EyeClosure = EyeClosure(),
        /** Com BAIXO calibrado, abertura precisa ficar abaixo de `BAIXO × isto` para contar como fechada. */
        val downOpennessRatio: Float = 0.6f,
        /** Com BAIXO calibrado, `eyeBlink` precisa passar de `BAIXO + isto × (1 − BAIXO)`. */
        val downBlinkMargin: Float = 0.3f,
        /**
         * Histerese: fração do caminho entre o limite de entrada e a referência em que o olho volta a contar aberto.
         * Pequena de propósito: com 0,5, uma piscada olhando mais fundo para baixo que o BAIXO calibrado ficava "presa"
         * fechada e virava piscada longa (série sintética com pálpebra caída).
         */
        val releaseFraction: Float = 0.25f,
    ) {
        init {
            require(minHoldMillis in MIN_HOLD_RANGE) { "minHoldMillis fora de 500..3000" }
            require(maxHoldMillis > minHoldMillis) { "maxHoldMillis deve ser maior que minHoldMillis" }
            require(gapToleranceMillis in 0L..200L) { "gapToleranceMillis fora de 0..200" }
            require(refractoryMillis >= 0) { "refractoryMillis negativo" }
            require(downOpennessRatio in 0f..1f && downBlinkMargin in 0f..1f) { "piso do BAIXO fora de 0..1" }
            require(releaseFraction in 0f..1f) { "releaseFraction fora de 0..1" }
        }
    }

    private val minHoldNanos = config.minHoldMillis * NANOS_PER_MILLI
    private val maxHoldNanos = config.maxHoldMillis * NANOS_PER_MILLI
    private val gapNanos = config.gapToleranceMillis * NANOS_PER_MILLI
    private val refractoryNanos = config.refractoryMillis * NANOS_PER_MILLI

    // Limites de olho fechado (calculados uma vez). NaN = critério indisponível nesta calibração.
    private val relOpen = neutralOpenness.isFinite() && neutralOpenness > 0f
    private val relBlink = neutralBlink.isFinite()
    private val enterOpen: Float
    private val enterBlink: Float
    private val releaseOpen: Float
    private val releaseBlink: Float

    init {
        val c = config.closure
        val f = config.releaseFraction
        if (relOpen) {
            val hasDown = downOpenness.isFinite() && downOpenness > 0f
            val byNeutral = c.opennessRatio * neutralOpenness
            enterOpen = if (hasDown) minOf(byNeutral, config.downOpennessRatio * downOpenness) else byNeutral
            val ref = if (hasDown) downOpenness else neutralOpenness
            releaseOpen = enterOpen + f * (ref - enterOpen).coerceAtLeast(0f)
        } else {
            enterOpen = Float.NaN
            releaseOpen = Float.NaN
        }
        if (relBlink) {
            val hasDown = downBlink.isFinite()
            val byNeutral = c.blinkThreshold(neutralBlink)
            enterBlink = if (hasDown) maxOf(byNeutral, downBlink + config.downBlinkMargin * (1f - downBlink)) else byNeutral
            val ref = if (hasDown) downBlink else neutralBlink
            releaseBlink = enterBlink - f * (enterBlink - ref).coerceAtLeast(0f)
        } else {
            enterBlink = Float.NaN
            releaseBlink = Float.NaN
        }
    }

    private var closedStart = NONE
    private var openSince = NONE
    private var lastEventNanos = NONE

    /** `true` se o último quadro foi lido como olho fechado (para a interface). */
    var isClosed: Boolean = false
        private set

    /** Fechamentos encerrados (qualquer duração, sem os cancelados por perda de rosto). */
    var closuresEnded: Int = 0
        private set

    /** Duração do último fechamento encerrado, em ms (−1 antes do primeiro). */
    var lastClosureMillis: Long = -1L
        private set

    /** Gestos cancelados por perda de rosto durante o fechamento. */
    var cancelledByFaceLoss: Int = 0
        private set

    /** Gestos longos o bastante ignorados pelo refratário. */
    var ignoredRefractory: Int = 0
        private set

    /** Fechamentos acima de [Config.maxHoldMillis] (descanso) ignorados. */
    var ignoredTooLong: Int = 0
        private set

    fun reset() {
        closedStart = NONE
        openSince = NONE
        lastEventNanos = NONE
        isClosed = false
    }

    /** Duração do fechamento em curso até [nowNanos], em ms (0 se aberto). */
    fun currentHoldMillis(nowNanos: Long): Long =
        if (closedStart == NONE || openSince != NONE) 0L else (nowNanos - closedStart) / NANOS_PER_MILLI

    /** Processa um quadro; devolve o evento quando um gesto termina válido, senão `null`. */
    fun update(f: FaceFeatures): SwitchEvent? {
        if (!f.facePresent) {
            if (closedStart != NONE) cancelledByFaceLoss++
            closedStart = NONE
            openSince = NONE
            isClosed = false
            return null
        }
        val closed = eyesClosed(f, wasClosed = closedStart != NONE && openSince == NONE)
        isClosed = closed
        if (closed) {
            if (closedStart == NONE) closedStart = f.tsNanos
            openSince = NONE
            return null
        }
        if (closedStart == NONE) return null
        if (openSince == NONE) openSince = f.tsNanos
        if (f.tsNanos - openSince < gapNanos) return null
        return finishClosure()
    }

    /** Olho fechado com o piso do BAIXO e histerese ([wasClosed] = limites de reabertura). */
    private fun eyesClosed(f: FaceFeatures, wasClosed: Boolean): Boolean {
        if (!relOpen && !relBlink) return DirectionSignals.eyesClosed(f, config.closure)
        val hasOpen = relOpen && !f.openLeft.isNaN() && !f.openRight.isNaN()
        val hasBlink = relBlink && f.hasBlendshapes && !f.eyeBlinkLeft.isNaN() && !f.eyeBlinkRight.isNaN()
        val openLimit = if (wasClosed) releaseOpen else enterOpen
        val blinkLimit = if (wasClosed) releaseBlink else enterBlink
        val byOpen = hasOpen && f.openLeft < openLimit && f.openRight < openLimit
        val byBlink = hasBlink && f.eyeBlinkLeft > blinkLimit && f.eyeBlinkRight > blinkLimit
        return when {
            hasOpen && hasBlink -> byOpen && byBlink
            hasOpen -> byOpen
            hasBlink -> byBlink
            else -> DirectionSignals.eyesClosed(f, config.closure)
        }
    }

    private fun finishClosure(): SwitchEvent? {
        val start = closedStart
        val end = openSince
        closedStart = NONE
        openSince = NONE
        val hold = end - start
        closuresEnded++
        lastClosureMillis = hold / NANOS_PER_MILLI
        if (hold < minHoldNanos) return null
        if (hold > maxHoldNanos) {
            ignoredTooLong++
            return null
        }
        if (lastEventNanos != NONE && start - lastEventNanos < refractoryNanos) {
            ignoredRefractory++
            return null
        }
        lastEventNanos = end
        return SwitchEvent(end, SwitchSource.LONG_BLINK, hold / NANOS_PER_MILLI)
    }

    companion object {
        /** Faixa configurável da duração mínima (spec: 500–3.000 ms). */
        val MIN_HOLD_RANGE: LongRange = 500L..3_000L
        private const val NONE = Long.MIN_VALUE
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
