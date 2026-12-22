package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import kotlin.random.Random

/**
 * Teste de acerto de direção (TK-033, simplificado): [Config.perDirection] alvos de cada direção (cima, baixo,
 * esquerda, direita) em ordem embaralhada por [seed]. Antes de cada alvo, descanso no centro ([Config.restMillis]; o
 * primeiro, [Config.firstRestMillis]). Cada alvo fica até [Config.timeoutMillis].
 *
 * **Acerto** = a direção calibrada fica igual ao alvo, sem interrupção, por [Config.holdMillis] ("estável"); o tempo até
 * acertar vai do aparecimento do alvo até o fim dessa confirmação (inclui [Config.holdMillis]). As duas variantes são
 * pontuadas **sobre os mesmos quadros**; o alvo só avança quando todas as variantes pontuadas acertaram ou deu o tempo
 * (assim nenhuma variante tem o alvo cortado pela outra).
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
    ) {
        init {
            require(perDirection >= 1) { "perDirection deve ser ≥ 1" }
            require(restMillis >= 0 && firstRestMillis >= 0) { "descanso negativo" }
            require(holdMillis in 0 until timeoutMillis) { "holdMillis deve ser menor que timeoutMillis" }
        }
    }

    enum class Phase { REST, TARGET, DONE }

    /** Resultado de uma variante. [meanTimeToHitMillis] é `NaN` sem acertos. */
    data class VariantResult(
        val variant: SignalVariant,
        val hits: Int,
        val total: Int,
        val hitsByDirection: Map<Direction, Int>,
        val totalByDirection: Map<Direction, Int>,
        val meanTimeToHitMillis: Double,
    ) {
        val hitRate: Double get() = if (total == 0) Double.NaN else hits.toDouble() / total
    }

    /** Ordem dos alvos (embaralhada, [Config.perDirection] de cada direção). */
    val targets: List<Direction> = DIRECTIONS.flatMap { d -> List(config.perDirection) { d } }.shuffled(Random(seed))

    val variants: List<SignalVariant> =
        if (scoreBlendshapes) listOf(SignalVariant.BLENDSHAPES, SignalVariant.IRIS_ONLY) else listOf(SignalVariant.IRIS_ONLY)

    var phase: Phase = Phase.REST
        private set

    /** Índice do alvo atual (ou do próximo, no descanso). */
    var index: Int = 0
        private set

    /** Alvo na tela: `null` no descanso (ponto apagado no centro) e no fim. */
    val currentTarget: Direction? get() = if (phase == Phase.TARGET) targets[index] else null

    private var phaseStartNanos = Long.MIN_VALUE
    private val runStart = LongArray(2) { NONE }
    private val hitAt = LongArray(2) { NONE }

    // Acumuladores por variante (0 = blendshapes, 1 = só íris) e direção.
    private val hits = Array(2) { IntArray(DIRECTIONS.size) }
    private val totals = IntArray(DIRECTIONS.size)
    private val timeSumMillis = LongArray(2)

    /** Um quadro: direção calibrada de cada variante (a de blendshapes é ignorada se [scoreBlendshapes] for falso). */
    fun onFrame(tsNanos: Long, blendshapes: Direction, irisOnly: Direction) {
        if (phase == Phase.DONE) return
        if (phaseStartNanos == Long.MIN_VALUE) phaseStartNanos = tsNanos
        val elapsedMillis = (tsNanos - phaseStartNanos) / 1_000_000L
        when (phase) {
            Phase.REST -> {
                val rest = if (index == 0) config.firstRestMillis else config.restMillis
                if (elapsedMillis >= rest) {
                    phase = Phase.TARGET
                    phaseStartNanos = tsNanos
                    runStart.fill(NONE)
                    hitAt.fill(NONE)
                    track(0, tsNanos, blendshapes)
                    track(1, tsNanos, irisOnly)
                }
            }
            Phase.TARGET -> {
                if (scoreBlendshapes) track(0, tsNanos, blendshapes)
                track(1, tsNanos, irisOnly)
                val allHit = (!scoreBlendshapes || hitAt[0] != NONE) && hitAt[1] != NONE
                if (allHit || elapsedMillis >= config.timeoutMillis) finishTarget()
            }
            Phase.DONE -> Unit
        }
    }

    private fun track(v: Int, ts: Long, d: Direction) {
        if (hitAt[v] != NONE) return
        if (d != targets[index]) {
            runStart[v] = NONE
            return
        }
        if (runStart[v] == NONE) runStart[v] = ts
        if ((ts - runStart[v]) / 1_000_000L >= config.holdMillis) hitAt[v] = ts
    }

    private fun finishTarget() {
        val di = DIRECTIONS.indexOf(targets[index])
        totals[di]++
        for (v in 0..1) {
            if (hitAt[v] != NONE) {
                hits[v][di]++
                timeSumMillis[v] += (hitAt[v] - phaseStartNanos) / 1_000_000L
            }
        }
        index++
        phaseStartNanos = Long.MIN_VALUE
        phase = if (index >= targets.size) Phase.DONE else Phase.REST
        if (phase == Phase.DONE) index = targets.lastIndex
    }

    /** Resultados por variante pontuada (parciais enquanto não terminar). */
    fun results(): List<VariantResult> = variants.map { variant ->
        val v = if (variant == SignalVariant.BLENDSHAPES) 0 else 1
        val totalHits = hits[v].sum()
        VariantResult(
            variant = variant,
            hits = totalHits,
            total = totals.sum(),
            hitsByDirection = DIRECTIONS.withIndex().associate { (i, d) -> d to hits[v][i] },
            totalByDirection = DIRECTIONS.withIndex().associate { (i, d) -> d to totals[i] },
            meanTimeToHitMillis = if (totalHits == 0) Double.NaN else timeSumMillis[v].toDouble() / totalHits,
        )
    }

    companion object {
        val DIRECTIONS: List<Direction> = listOf(Direction.UP, Direction.DOWN, Direction.LEFT, Direction.RIGHT)
        private const val NONE = Long.MIN_VALUE
    }
}
