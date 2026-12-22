package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import kotlin.random.Random

/**
 * Teste de acerto de direção (TK-033, simplificado): [Config.perDirection] alvos de cada direção (cima, baixo,
 * esquerda, direita) em ordem embaralhada por [seed], **sem o mesmo alvo duas vezes seguidas**. Antes de cada alvo,
 * descanso no centro ([Config.restMillis]; o primeiro, [Config.firstRestMillis]). Cada alvo fica até
 * [Config.timeoutMillis].
 *
 * - **Início do alvo:** só depois do descanso **e** de CENTRO estável (todas as variantes pontuadas) por
 *   [Config.centerHoldMillis] sem interrupção. Se o centro não estabilizar em [Config.maxCenterWaitMillis] depois do
 *   descanso, o alvo é **descartado e repetido** (descanso de novo, mesmo alvo; conta em [discarded]). Com
 *   [Config.maxDiscards] descartes o teste termina como [aborted] (o centro não está confiável: recalibre).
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
 * Tempo pelos `tsNanos` dos quadros; só contadores em RAM, nada é gravado. Uma thread por vez.
 */
class DirectionAccuracyTrial(
    seed: Long,
    /** Pontua a variante com blendshapes (falso quando não há calibração dela). */
    val scoreBlendshapes: Boolean,
    private val config: Config = Config(),
) {
    data class Config(
        val perDirection: Int = 5,
        val firstRestMillis: Long = 2_000L,
        val restMillis: Long = 1_000L,
        val timeoutMillis: Long = 3_000L,
        val holdMillis: Long = 300L,
        /** CENTRO estável exigido no fim do descanso antes de mostrar o alvo. */
        val centerHoldMillis: Long = 300L,
        /** Espera extra pelo centro estável, depois do descanso, antes de descartar e repetir o alvo. */
        val maxCenterWaitMillis: Long = 3_000L,
        /** Descartes (somados no teste) que encerram o teste como [aborted]. */
        val maxDiscards: Int = 10,
    ) {
        init {
            require(perDirection >= 1) { "perDirection deve ser ≥ 1" }
            require(restMillis >= 0 && firstRestMillis >= 0) { "descanso negativo" }
            require(holdMillis in 0 until timeoutMillis) { "holdMillis deve ser menor que timeoutMillis" }
            require(centerHoldMillis >= 0 && maxCenterWaitMillis > centerHoldMillis) { "espera pelo centro inválida" }
            require(maxDiscards >= 1) { "maxDiscards deve ser ≥ 1" }
        }
    }

    enum class Phase { REST, TARGET, DONE }

    /**
     * Resultado de uma variante. [meanTimeToHitMillis] é `NaN` sem acertos. [errors] conta alvos com direção errada
     * estável antes do acerto (por direção do alvo em [errorsByDirection]); [errorsTowards] diz para que direção errada
     * o olhar foi lido (a primeira estável de cada erro).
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
    ) {
        val hitRate: Double get() = if (total == 0) Double.NaN else hits.toDouble() / total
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

    /** Alvos descartados porque o centro não ficou estável a tempo (cada um foi repetido). */
    var discarded: Int = 0
        private set

    /** `true` se o teste terminou por excesso de descartes ([Config.maxDiscards]); o resultado é parcial. */
    var aborted: Boolean = false
        private set

    /** No descanso, já passou o tempo mínimo e falta só o CENTRO estável (para a interface pedir "olhe o centro"). */
    var awaitingCenter: Boolean = false
        private set

    /** Alvo na tela: `null` no descanso (ponto apagado no centro) e no fim. */
    val currentTarget: Direction? get() = if (phase == Phase.TARGET) targets[index] else null

    private var phaseStartNanos = NONE
    private var centerRunStart = NONE

    // Estado por variante (0 = blendshapes, 1 = só íris) no alvo atual.
    private val runStart = LongArray(2) { NONE }
    private val hitAt = LongArray(2) { NONE }
    private val wrongDir = arrayOfNulls<Direction>(2)
    private val wrongRunStart = LongArray(2) { NONE }
    private val errorTowards = arrayOfNulls<Direction>(2)

    // Acumuladores por variante e direção.
    private val hits = Array(2) { IntArray(DIRECTIONS.size) }
    private val errors = Array(2) { IntArray(DIRECTIONS.size) }
    private val towards = Array(2) { IntArray(DIRECTIONS.size) }
    private val totals = IntArray(DIRECTIONS.size)
    private val timeSumMillis = LongArray(2)

    /** Um quadro: direção calibrada de cada variante (a de blendshapes é ignorada se [scoreBlendshapes] for falso). */
    fun onFrame(tsNanos: Long, blendshapes: Direction, irisOnly: Direction) {
        if (phase == Phase.DONE) return
        if (phaseStartNanos == NONE) phaseStartNanos = tsNanos
        val elapsedMillis = (tsNanos - phaseStartNanos) / 1_000_000L
        when (phase) {
            Phase.REST -> onRestFrame(tsNanos, elapsedMillis, blendshapes, irisOnly)
            Phase.TARGET -> {
                if (scoreBlendshapes) track(0, tsNanos, blendshapes)
                track(1, tsNanos, irisOnly)
                val allHit = (!scoreBlendshapes || hitAt[0] != NONE) && hitAt[1] != NONE
                if (allHit || elapsedMillis >= config.timeoutMillis) finishTarget()
            }
            Phase.DONE -> Unit
        }
    }

    private fun onRestFrame(ts: Long, elapsedMillis: Long, blendshapes: Direction, irisOnly: Direction) {
        val centered = irisOnly == Direction.CENTER && (!scoreBlendshapes || blendshapes == Direction.CENTER)
        if (!centered) {
            centerRunStart = NONE
        } else if (centerRunStart == NONE) {
            centerRunStart = ts
        }
        val rest = if (index == 0) config.firstRestMillis else config.restMillis
        val centerStable = centerRunStart != NONE && (ts - centerRunStart) / 1_000_000L >= config.centerHoldMillis
        awaitingCenter = elapsedMillis >= rest && !centerStable
        when {
            elapsedMillis >= rest && centerStable -> startTarget(ts, blendshapes, irisOnly)
            elapsedMillis >= rest + config.maxCenterWaitMillis -> {
                discarded++
                awaitingCenter = false
                centerRunStart = NONE
                phaseStartNanos = ts // descanso de novo, mesmo alvo
                if (discarded >= config.maxDiscards) {
                    aborted = true
                    phase = Phase.DONE
                }
            }
        }
    }

    private fun startTarget(ts: Long, blendshapes: Direction, irisOnly: Direction) {
        phase = Phase.TARGET
        phaseStartNanos = ts
        awaitingCenter = false
        centerRunStart = NONE
        runStart.fill(NONE)
        hitAt.fill(NONE)
        wrongDir.fill(null)
        wrongRunStart.fill(NONE)
        errorTowards.fill(null)
        if (scoreBlendshapes) track(0, ts, blendshapes)
        track(1, ts, irisOnly)
    }

    private fun track(v: Int, ts: Long, d: Direction) {
        if (hitAt[v] != NONE) return
        val target = targets[index]
        if (d == target) {
            wrongDir[v] = null
            wrongRunStart[v] = NONE
            if (runStart[v] == NONE) runStart[v] = ts
            if ((ts - runStart[v]) / 1_000_000L >= config.holdMillis) hitAt[v] = ts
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
        for (v in 0..1) {
            if (v == 0 && !scoreBlendshapes) continue
            if (hitAt[v] != NONE) {
                hits[v][di]++
                timeSumMillis[v] += (hitAt[v] - phaseStartNanos) / 1_000_000L
            }
            val wrong = errorTowards[v]
            if (wrong != null) {
                errors[v][di]++
                towards[v][DIRECTIONS.indexOf(wrong)]++
            }
        }
        index++
        phaseStartNanos = NONE
        centerRunStart = NONE
        phase = if (index >= targets.size) Phase.DONE else Phase.REST
        if (phase == Phase.DONE) index = targets.lastIndex
    }

    /** Resultados por variante pontuada (parciais enquanto não terminar ou se [aborted]). */
    fun results(): List<VariantResult> = variants.map { variant ->
        val v = if (variant == SignalVariant.BLENDSHAPES) 0 else 1
        val totalHits = hits[v].sum()
        VariantResult(
            variant = variant,
            hits = totalHits,
            total = totals.sum(),
            hitsByDirection = byDirection(hits[v]),
            totalByDirection = byDirection(totals),
            meanTimeToHitMillis = if (totalHits == 0) Double.NaN else timeSumMillis[v].toDouble() / totalHits,
            errors = errors[v].sum(),
            errorsByDirection = byDirection(errors[v]),
            errorsTowards = byDirection(towards[v]),
        )
    }

    private fun byDirection(counts: IntArray): Map<Direction, Int> =
        DIRECTIONS.withIndex().associate { (i, d) -> d to counts[i] }

    companion object {
        val DIRECTIONS: List<Direction> = listOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT)
        private const val NONE = Long.MIN_VALUE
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
