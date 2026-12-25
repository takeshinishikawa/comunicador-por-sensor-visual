package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import kotlin.random.Random

/**
 * Teste de acerto de direção (TK-033, simplificado): [Config.perDirection] alvos de cada direção (cima, baixo,
 * esquerda, direita) em ordem embaralhada por [seed], **sem o mesmo alvo duas vezes seguidas**. Antes de cada alvo,
 * descanso no centro ([Config.restMillis]; o primeiro, [Config.firstRestMillis]). Cada alvo fica até
 * [Config.timeoutMillis].
 *
 * - **Início do alvo:** só depois do descanso **e** de centro estável por [Config.centerHoldMillis] sem interrupção.
 *   "Centro" é o `centered` que quem chama passa em [onFrame] (no laboratório, [CenterStabilityPolicy] nas **duas**
 *   variantes pontuadas: |h| e |v| calibrados < 0,35 ou no piso de ruído); sem ele, CENTRO em todas elas. Se o centro
 *   não estabilizar em [Config.maxCenterWaitMillis] depois do descanso, é uma tentativa perdida: até
 *   [Config.maxCenterAttempts] tentativas por alvo (com [Config.pauseForCenterPrompt], o teste para em
 *   [Phase.HOLD] até [resumeAfterCenterPrompt], para quem chama pedir "olhe para o centro"). Esgotadas as tentativas, o
 *   alvo é **descartado** ([discarded], [discardedByDirection]) e o teste **segue** para o próximo; nunca encerra por
 *   descartes. Alvo descartado não entra no total das variantes.
 * - **Aviso antes do alvo** (com [Config.pauseBeforeTarget]): com o centro estável, o teste para em [Phase.CUE] (alvo já
 *   conhecido em [currentTarget], tempo parado) até [beginTargetAfterCue], para quem chama falar o lado pedido; o tempo
 *   do alvo só começa no quadro seguinte.
 * - **Acerto** = a direção calibrada fica igual ao alvo, sem interrupção, por [Config.holdMillis] ("estável"); o tempo
 *   até acertar vai do aparecimento do alvo até o fim dessa confirmação (inclui [Config.holdMillis] e, antes dele, a
 *   permanência mínima do estimador).
 * - **Erro** = antes do acerto, alguma direção errada (não centro, não desconhecida) fica estável pelo mesmo
 *   [Config.holdMillis]. Conta no máximo um erro por alvo e variante (a primeira direção errada estável é guardada); o
 *   alvo pode ainda ser acertado depois.
 *
 * As duas variantes são pontuadas **sobre os mesmos quadros**; o alvo só avança quando todas as variantes pontuadas
 * acertaram ou deu o tempo (assim nenhuma variante tem o alvo cortado pela outra). Sem [scoreBlendshapes], a variante
 * de blendshapes não é acompanhada em nada (nem no centro estável).
 *
 * **Teste de movimento** ([scoreCompensated]): cada variante é lida também com compensação de pose, nos mesmos quadros e com
 * as mesmas regras (até 4 leituras). Com [Config.checkBeforeTarget], cada leitura é conferida no centro estável, **antes** de
 * o alvo ser anunciado: a que já estava na direção pedida não acerta esse alvo (um neutro deslocado acertaria sozinho).
 *
 * Tempo pelos `tsNanos` dos quadros; só contadores em RAM, nada é gravado. Uma thread por vez.
 */
class DirectionAccuracyTrial(
    seed: Long,
    /** Pontua a variante com blendshapes (falso quando não há calibração dela). */
    val scoreBlendshapes: Boolean,
    private val config: Config = Config(),
    /** Pontua também a leitura com compensação de pose de cada variante (passada em [onFrame]). */
    val scoreCompensated: Boolean = false,
) {
    data class Config(
        val perDirection: Int = 5,
        val firstRestMillis: Long = 2_000L,
        val restMillis: Long = 1_000L,
        val timeoutMillis: Long = 3_000L,
        val holdMillis: Long = 300L,
        /** CENTRO estável exigido no fim do descanso antes de mostrar o alvo. */
        val centerHoldMillis: Long = 300L,
        /** Espera extra pelo centro estável, depois do descanso, em cada tentativa. */
        val maxCenterWaitMillis: Long = 3_000L,
        /** Tentativas de centro estável por alvo antes de descartá-lo (e seguir para o próximo). */
        val maxCenterAttempts: Int = 3,
        /** Para em [Phase.HOLD] depois de cada tentativa perdida até [resumeAfterCenterPrompt] (aviso por voz). */
        val pauseForCenterPrompt: Boolean = false,
        /** Para em [Phase.CUE] antes de cada alvo até [beginTargetAfterCue] (o lado é falado antes do tempo correr). */
        val pauseBeforeTarget: Boolean = false,
        /**
         * Confere cada leitura no centro estável antes do alvo: conta as direções falsas ([VariantResult.falseCenter]) e não
         * dá acerto a quem já estava na direção pedida ([VariantResult.alreadyThere]).
         */
        val checkBeforeTarget: Boolean = false,
    ) {
        init {
            require(perDirection >= 1) { "perDirection deve ser ≥ 1" }
            require(restMillis >= 0 && firstRestMillis >= 0) { "descanso negativo" }
            require(holdMillis in 0 until timeoutMillis) { "holdMillis deve ser menor que timeoutMillis" }
            require(centerHoldMillis >= 0 && maxCenterWaitMillis > centerHoldMillis) { "espera pelo centro inválida" }
            require(maxCenterAttempts >= 1) { "maxCenterAttempts deve ser ≥ 1" }
        }
    }

    /**
     * [HOLD] = parado depois de uma tentativa de centro perdida, à espera de [resumeAfterCenterPrompt]; [CUE] = centro
     * estável, alvo escolhido, à espera de [beginTargetAfterCue].
     */
    enum class Phase { REST, HOLD, CUE, TARGET, DONE }

    /**
     * Resultado de uma variante. [meanTimeToHitMillis] é `NaN` sem acertos. [errors] conta alvos com direção errada
     * estável antes do acerto (por direção do alvo em [errorsByDirection]); [errorsTowards] diz para que direção errada
     * o olhar foi lido (a primeira estável de cada erro). [planned] = alvos previstos no teste (20), descartados
     * incluídos: [hitRateOverPlanned] conta descarte como não acerto; [hitRate] só sobre os válidos ([total]).
     */
    data class VariantResult(
        val variant: SignalVariant,
        val hits: Int,
        val total: Int,
        val hitsByDirection: Map<Direction, Int>,
        val totalByDirection: Map<Direction, Int>,
        val meanTimeToHitMillis: Double,
        val errors: Int,
        val errorsByDirection: Map<Direction, Int>,
        val errorsTowards: Map<Direction, Int>,
        val planned: Int = total,
        /** Leitura com compensação de pose ([scoreCompensated]). */
        val compensated: Boolean = false,
        /** Alvos válidos em que a leitura deu alguma direção no centro estável, antes do alvo ([Config.checkBeforeTarget]). */
        val falseCenter: Int = 0,
        /** Desses, os em que a direção falsa era a pedida: contam como não acerto. */
        val alreadyThere: Int = 0,
    ) {
        val hitRate: Double get() = if (total == 0) Double.NaN else hits.toDouble() / total

        /** Acertos sobre todos os alvos previstos (descartados contam como não acerto). */
        val hitRateOverPlanned: Double get() = if (planned == 0) Double.NaN else hits.toDouble() / planned
    }

    /** Ordem dos alvos (embaralhada, [Config.perDirection] de cada direção, sem repetição seguida). */
    val targets: List<Direction> = shuffledWithoutRepeats(config.perDirection, Random(seed))

    val variants: List<SignalVariant> =
        if (scoreBlendshapes) listOf(SignalVariant.BLENDSHAPES, SignalVariant.IRIS_ONLY) else listOf(SignalVariant.IRIS_ONLY)

    var phase: Phase = Phase.REST
        private set

    /** Índice do alvo atual (ou do próximo, no descanso). */
    var index: Int = 0
        private set

    /** Alvos descartados porque o centro não ficou estável em [Config.maxCenterAttempts] tentativas. */
    var discarded: Int = 0
        private set

    /** Tentativa de centro estável do alvo atual (1 = primeira). */
    var centerAttempt: Int = 1
        private set

    /** Alvos terminados (acertados, errados ou por tempo), sem os descartados. */
    var finishedTargets: Int = 0
        private set

    /** No descanso, já passou o tempo mínimo e falta só o CENTRO estável (para a interface pedir "olhe o centro"). */
    var awaitingCenter: Boolean = false
        private set

    /** Alvo pedido: `null` no descanso (ponto apagado no centro) e no fim; já definido em [Phase.CUE]. */
    val currentTarget: Direction? get() = if (phase == Phase.TARGET || phase == Phase.CUE) targets[index] else null

    private var phaseStartNanos = NONE
    private var centerRunStart = NONE

    // Leituras: 0 = blendshapes, 1 = só íris, 2 e 3 = as mesmas com compensação. Só as pontuadas são acompanhadas.
    private val readings: IntArray = (0 until READINGS)
        .filter { (it % 2 == 1 || scoreBlendshapes) && (it < 2 || scoreCompensated) }.toIntArray()
    private val latest = Array(READINGS) { Direction.UNKNOWN }

    // Estado por leitura no alvo atual.
    private val runStart = LongArray(READINGS) { NONE }
    private val hitAt = LongArray(READINGS) { NONE }
    private val wrongDir = arrayOfNulls<Direction>(READINGS)
    private val wrongRunStart = LongArray(READINGS) { NONE }
    private val errorTowards = arrayOfNulls<Direction>(READINGS)

    /** Direções lidas no centro estável antes do alvo, um bit por direção de [DIRECTIONS]. */
    private val before = IntArray(READINGS)

    // Acumuladores por leitura e direção.
    private val hits = Array(READINGS) { IntArray(DIRECTIONS.size) }
    private val errors = Array(READINGS) { IntArray(DIRECTIONS.size) }
    private val towards = Array(READINGS) { IntArray(DIRECTIONS.size) }
    private val falseCenters = IntArray(READINGS)
    private val alreadyThere = IntArray(READINGS)
    private val totals = IntArray(DIRECTIONS.size)
    private val discards = IntArray(DIRECTIONS.size)
    private val lastHit = BooleanArray(READINGS)

    /** Descartados por direção do alvo. */
    val discardedByDirection: Map<Direction, Int> get() = byDirection(discards)

    /** Se a [variant] acertou o último alvo terminado (para o bipe de acerto/erro). */
    fun lastHit(variant: SignalVariant): Boolean = lastHit[if (variant == SignalVariant.BLENDSHAPES) 0 else 1]

    /** Se alguma leitura acertou o último alvo terminado. */
    val anyLastHit: Boolean get() = readings.any { lastHit[it] }

    /** Recomeça o alvo atual pelo descanso (pausa ou interrupção): nada dele é contado. */
    fun restartCurrentTarget() {
        if (phase == Phase.DONE) return
        phase = Phase.REST
        centerAttempt = 1
        awaitingCenter = false
        phaseStartNanos = NONE
        centerRunStart = NONE
    }

    /** Com [Config.pauseForCenterPrompt]: retoma o descanso depois do aviso (a contagem recomeça no próximo quadro). */
    fun resumeAfterCenterPrompt() {
        if (phase != Phase.HOLD) return
        phase = Phase.REST
        phaseStartNanos = NONE
        centerRunStart = NONE
    }
    /** Com [Config.pauseBeforeTarget]: o alvo começa; o tempo dele conta a partir do próximo quadro. */
    fun beginTargetAfterCue() {
        if (phase != Phase.CUE) return
        phase = Phase.TARGET
        phaseStartNanos = NONE
        resetTargetTracking()
    }

    private val timeSumMillis = LongArray(READINGS)

    /**
     * Um quadro: direção calibrada de cada variante (a de blendshapes é ignorada se [scoreBlendshapes] for falso) e,
     * opcionalmente, se o olhar está no centro ([centered]; `null` = CENTRO em todas as variantes pontuadas).
     * [compensatedBlendshapes] e [compensatedIrisOnly] só contam com [scoreCompensated].
     */
    fun onFrame(
        tsNanos: Long,
        blendshapes: Direction,
        irisOnly: Direction,
        centered: Boolean? = null,
        compensatedBlendshapes: Direction = Direction.UNKNOWN,
        compensatedIrisOnly: Direction = Direction.UNKNOWN,
    ) {
        if (phase == Phase.DONE || phase == Phase.HOLD || phase == Phase.CUE) return
        if (phaseStartNanos == NONE) phaseStartNanos = tsNanos
        val elapsedMillis = (tsNanos - phaseStartNanos) / 1_000_000L
        latest[0] = blendshapes
        latest[1] = irisOnly
        latest[2] = compensatedBlendshapes
        latest[3] = compensatedIrisOnly
        when (phase) {
            Phase.REST -> onRestFrame(tsNanos, elapsedMillis, blendshapes, irisOnly, centered)
            Phase.TARGET -> {
                for (v in readings) track(v, tsNanos, latest[v])
                val allSettled = readings.all { hitAt[it] != NONE || wasAlreadyThere(it) }
                if (allSettled || elapsedMillis >= config.timeoutMillis) finishTarget()
            }
            Phase.DONE, Phase.HOLD, Phase.CUE -> Unit
        }
    }

    private fun onRestFrame(ts: Long, elapsedMillis: Long, blendshapes: Direction, irisOnly: Direction, centerFlag: Boolean?) {
        val centered = centerFlag
            ?: (irisOnly == Direction.CENTER && (!scoreBlendshapes || blendshapes == Direction.CENTER))
        if (!centered) {
            centerRunStart = NONE
        } else if (centerRunStart == NONE) {
            centerRunStart = ts
            before.fill(0)
        }
        if (config.checkBeforeTarget && centered) {
            for (v in readings) {
                val d = DIRECTIONS.indexOf(latest[v])
                if (d >= 0) before[v] = before[v] or (1 shl d)
            }
        }
        val rest = if (index == 0) config.firstRestMillis else config.restMillis
        val centerStable = centerRunStart != NONE && (ts - centerRunStart) / 1_000_000L >= config.centerHoldMillis
        awaitingCenter = elapsedMillis >= rest && !centerStable
        when {
            elapsedMillis >= rest && centerStable -> if (config.pauseBeforeTarget) {
                phase = Phase.CUE
                phaseStartNanos = NONE
                centerRunStart = NONE
            } else {
                startTarget(ts)
            }
            elapsedMillis >= rest + config.maxCenterWaitMillis -> {
                awaitingCenter = false
                centerRunStart = NONE
                if (centerAttempt >= config.maxCenterAttempts) {
                    discarded++
                    discards[DIRECTIONS.indexOf(targets[index])]++
                    advance()
                } else {
                    centerAttempt++
                    if (config.pauseForCenterPrompt) {
                        phase = Phase.HOLD
                        phaseStartNanos = NONE
                    } else {
                        phaseStartNanos = ts // descanso de novo, mesmo alvo
                    }
                }
            }
        }
    }

    private fun wasAlreadyThere(v: Int): Boolean = before[v] and (1 shl DIRECTIONS.indexOf(targets[index])) != 0

    private fun startTarget(ts: Long) {
        phase = Phase.TARGET
        phaseStartNanos = ts
        resetTargetTracking()
        for (v in readings) track(v, ts, latest[v])
    }

    private fun resetTargetTracking() {
        awaitingCenter = false
        centerRunStart = NONE
        runStart.fill(NONE)
        hitAt.fill(NONE)
        wrongDir.fill(null)
        wrongRunStart.fill(NONE)
        errorTowards.fill(null)
    }

    private fun track(v: Int, ts: Long, d: Direction) {
        if (hitAt[v] != NONE) return
        val target = targets[index]
        if (d == target) {
            wrongDir[v] = null
            wrongRunStart[v] = NONE
            if (runStart[v] == NONE) runStart[v] = ts
            if ((ts - runStart[v]) / 1_000_000L >= config.holdMillis && !wasAlreadyThere(v)) hitAt[v] = ts
            return
        }
        runStart[v] = NONE
        if (d !in DIRECTIONS) { // CENTRO ou desconhecida: interrompe as duas sequências, não é erro
            wrongDir[v] = null
            wrongRunStart[v] = NONE
            return
        }
        if (wrongDir[v] != d) {
            wrongDir[v] = d
            wrongRunStart[v] = ts
        }
        if (errorTowards[v] == null && (ts - wrongRunStart[v]) / 1_000_000L >= config.holdMillis) errorTowards[v] = d
    }

    private fun finishTarget() {
        val di = DIRECTIONS.indexOf(targets[index])
        totals[di]++
        for (v in readings) {
            if (before[v] != 0) falseCenters[v]++
            if (wasAlreadyThere(v)) alreadyThere[v]++
            if (hitAt[v] != NONE) {
                hits[v][di]++
                timeSumMillis[v] += (hitAt[v] - phaseStartNanos) / 1_000_000L
            }
            lastHit[v] = hitAt[v] != NONE
            val wrong = errorTowards[v]
            if (wrong != null) {
                errors[v][di]++
                towards[v][DIRECTIONS.indexOf(wrong)]++
            }
        }
        finishedTargets++
        advance()
    }

    private fun advance() {
        index++
        centerAttempt = 1
        phaseStartNanos = NONE
        centerRunStart = NONE
        phase = if (index >= targets.size) Phase.DONE else Phase.REST
        if (phase == Phase.DONE) index = targets.lastIndex
    }

    /** Resultados por variante pontuada (parciais enquanto não terminar); descartados fora do total. */
    fun results(): List<VariantResult> = readings.map { v ->
        val totalHits = hits[v].sum()
        VariantResult(
            variant = if (v % 2 == 0) SignalVariant.BLENDSHAPES else SignalVariant.IRIS_ONLY,
            hits = totalHits,
            total = totals.sum(),
            hitsByDirection = byDirection(hits[v]),
            totalByDirection = byDirection(totals),
            meanTimeToHitMillis = if (totalHits == 0) Double.NaN else timeSumMillis[v].toDouble() / totalHits,
            errors = errors[v].sum(),
            errorsByDirection = byDirection(errors[v]),
            errorsTowards = byDirection(towards[v]),
            planned = targets.size,
            compensated = v >= 2,
            falseCenter = falseCenters[v],
            alreadyThere = alreadyThere[v],
        )
    }

    private fun byDirection(counts: IntArray): Map<Direction, Int> =
        DIRECTIONS.withIndex().associate { (i, d) -> d to counts[i] }

    companion object {
        val DIRECTIONS: List<Direction> = listOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT)
        private const val NONE = Long.MIN_VALUE
        private const val READINGS = 4
        private const val MAX_SHUFFLE_ATTEMPTS = 10_000

        /**
         * [perDirection] de cada direção em ordem aleatória sem a mesma direção duas vezes seguidas: sorteio com
         * rejeição (com 4 direções em igual número, ~2 % dos sorteios servem; é feito uma vez por teste). Se nenhum
         * sorteio servir (não acontece na prática), intercala as direções em rodadas embaralhadas.
         */
        internal fun shuffledWithoutRepeats(perDirection: Int, random: Random): List<Direction> {
            val base = DIRECTIONS.flatMap { d -> List(perDirection) { d } }
            repeat(MAX_SHUFFLE_ATTEMPTS) {
                val candidate = base.shuffled(random)
                if (candidate.zipWithNext().none { (a, b) -> a == b }) return candidate
            }
            val result = ArrayList<Direction>(base.size)
            repeat(perDirection) {
                var round = DIRECTIONS.shuffled(random)
                if (result.isNotEmpty() && round.first() == result.last()) round = round.drop(1) + round.first()
                result += round
            }
            return result
        }
    }
}

/**
 * "Olhar no centro" para o início de cada alvo do [DirectionAccuracyTrial]: sinal **calibrado** (0 no neutro, ±1 no
 * extremo) com |h| e |v| abaixo de [threshold]. Mais tolerante que exigir a direção CENTRO (que sai só abaixo da
 * saída da histerese) e relativo à calibração de cada pessoa. Sinal ausente (`NaN`) não é centro.
 *
 * **Piso de ruído** ([isCentered] com o estimador): um eixo também conta como centro quando o sinal bruto fica a menos
 * de [noiseMads] × MAD do neutro calibrado. Sem o piso, um lado calibrado **estreito** (amplitude entre 3 e ~9 MAD; a
 * calibração aceita lado a partir de 3 MAD) faz o próprio ruído do neutro passar de [threshold] em boa parte dos
 * quadros (com 3 MAD, ~metade), e 300 ms seguidos de centro nos 4 sinais (2 variantes × 2 eixos) quase nunca
 * acontecem: o roteiro só pedia "olhe para o centro". Com amplitude ≥ [noiseMads] / [threshold] MAD (≈ 8,6) o piso não
 * muda nada. O piso só relaxa o **início** do alvo; acerto e erro continuam pela direção calibrada (limiar 0,5).
 * Olho fechado ([CalibratedDirectionEstimator.lastEyesClosed]) ou sem rosto nunca é centro, com ou sem piso: o sinal
 * normalizado segue preenchido com o olho fechado e o bruto pode cair perto do neutro.
 */
class CenterStabilityPolicy(val threshold: Float = DEFAULT_THRESHOLD, val noiseMads: Float = DEFAULT_NOISE_MADS) {
    init {
        require(threshold > 0f) { "limiar deve ser > 0" }
        require(noiseMads >= 0f) { "piso de ruído negativo" }
    }

    /** Só pelo sinal calibrado (sem piso de ruído). */
    fun isCentered(horizontal: Float, vertical: Float): Boolean =
        !horizontal.isNaN() && !vertical.isNaN() && kotlin.math.abs(horizontal) < threshold && kotlin.math.abs(vertical) < threshold

    /** Pelo último quadro do [estimator]: cada eixo pelo sinal calibrado **ou** pelo piso de ruído. */
    fun isCentered(estimator: CalibratedDirectionEstimator): Boolean =
        horizontalCentered(estimator) && verticalCentered(estimator)

    fun horizontalCentered(e: CalibratedDirectionEstimator): Boolean =
        !e.lastEyesClosed && axisCentered(e.lastNormalizedHorizontal, e.lastRawHorizontal, e.neutralHorizontal, e.neutralMadHorizontal)

    fun verticalCentered(e: CalibratedDirectionEstimator): Boolean =
        !e.lastEyesClosed && axisCentered(e.lastNormalizedVertical, e.lastRawVertical, e.neutralVertical, e.neutralMadVertical)

    private fun axisCentered(normalized: Float, raw: Float, neutral: Float, mad: Float): Boolean {
        if (normalized.isNaN()) return false
        if (kotlin.math.abs(normalized) < threshold) return true
        return noiseMads > 0f && mad.isFinite() && mad > 0f && !raw.isNaN() && kotlin.math.abs(raw - neutral) < noiseMads * mad
    }

    companion object {
        const val DEFAULT_THRESHOLD: Float = 0.35f

        /**
         * Mesmo fator que define "ruído" na calibração (lado com menos de 3 MAD não vale): desvio do neutro abaixo disso
         * não distingue o olhar do centro. ≈ 2 σ de ruído gaussiano (MAD ≈ 0,67 σ): ~95 % dos quadros do neutro passam.
         */
        const val DEFAULT_NOISE_MADS: Float = AxisCalibration.DEFAULT_MAD_FACTOR
    }
}
