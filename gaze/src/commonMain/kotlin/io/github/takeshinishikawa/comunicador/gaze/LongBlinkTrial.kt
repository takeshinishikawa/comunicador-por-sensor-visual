package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.SwitchEvent
import kotlin.random.Random

/**
 * Teste de piscada longa do laboratório (TK-036): agregador puro sobre o [LongBlinkDetector].
 *
 * 1. **Natural** ([Config.naturalMillis], padrão 10 min): a pessoa usa o celular normalmente (sem piscar de propósito);
 *    todo evento é **falso acionamento**. Guarda também o histograma de duração dos fechamentos ([HISTOGRAM_EDGES_MILLIS]).
 * 2. **Intencional** ([Config.intentionalCount] pedidos): descanso aleatório entre [Config.restMinMillis] e
 *    [Config.restMaxMillis] (semente [seed]) e então o pedido ("pisque longo") por até [Config.responseWindowMillis].
 *    Acerto = evento cujo gesto **começou** depois do pedido; tempo de reação = do pedido até o evento (inclui a
 *    duração mínima do fechamento). Evento no descanso ou de gesto começado antes do pedido = falso da fase
 *    intencional. Sem acerto no prazo = perda.
 *
 * [skipNatural] e [finish] interrompem sem perder o que já foi contado ([summary] vale a qualquer momento). Tempo pelos
 * `tsNanos`; só contadores em RAM. Uma thread por vez.
 */
class LongBlinkTrial(
    calibration: DirectionCalibration?,
    seed: Long,
    val config: Config = Config(),
) {
    data class Config(
        val naturalMillis: Long = 600_000L,
        val intentionalCount: Int = 10,
        val restMinMillis: Long = 3_000L,
        val restMaxMillis: Long = 6_000L,
        val responseWindowMillis: Long = 5_000L,
        val detector: LongBlinkDetector.Config = LongBlinkDetector.Config(),
    ) {
        init {
            require(naturalMillis >= 0) { "naturalMillis negativo" }
            require(intentionalCount >= 0) { "intentionalCount negativo" }
            require(restMinMillis in 0..restMaxMillis) { "descanso inválido" }
            require(responseWindowMillis > detector.minHoldMillis) { "janela de resposta menor que a piscada mínima" }
        }
    }

    enum class Phase { NATURAL, REST, CUE, DONE }

    /** Resumo exibido (nada é gravado). Taxas `NaN` quando não há base. */
    data class Summary(
        val naturalElapsedMillis: Long,
        val naturalNoFaceMillis: Long,
        val naturalFalse: Int,
        /** Falsos por 10 min de fase natural (extrapolado se a fase foi mais curta). */
        val falsePer10Min: Double,
        val closureHistogram: List<Int>,
        val cues: Int,
        val hits: Int,
        val misses: Int,
        val intentionalFalse: Int,
        val meanReactionMillis: Double,
        val minReactionMillis: Long,
        val maxReactionMillis: Long,
        val meanHoldMillis: Double,
        val cancelledByFaceLoss: Int,
        val ignoredTooLong: Int,
        val minHoldMillis: Long,
        val interrupted: Boolean,
    ) {
        val hitRate: Double get() = if (cues == 0) Double.NaN else hits.toDouble() / cues
    }

    private val detector = LongBlinkDetector(calibration, config.detector)
    private val random = Random(seed)

    var phase: Phase = if (config.naturalMillis > 0) Phase.NATURAL else Phase.REST
        private set

    /** Pedidos já mostrados (inclui o atual). */
    var cueIndex: Int = 0
        private set

    /** `true` se o último quadro foi lido como olho fechado. */
    val isClosed: Boolean get() = detector.isClosed

    private var startNanos = NONE
    private var lastNanos = NONE
    private var phaseStartNanos = NONE
    private var restNanos = 0L
    private var noFaceNanos = 0L
    private var naturalElapsedNanos = 0L
    private var naturalFalse = 0
    private val histogram = IntArray(HISTOGRAM_EDGES_MILLIS.size + 1)
    private var closuresSeen = 0
    private var hits = 0
    private var misses = 0
    private var intentionalFalse = 0
    private var reactionSum = 0L
    private var reactionMin = Long.MAX_VALUE
    private var reactionMax = Long.MIN_VALUE
    private var holdSum = 0L
    private var interrupted = false

    /** Milissegundos decorridos na fase natural (para o cronômetro). */
    fun naturalElapsedMillis(): Long = naturalElapsedNanos / NANOS_PER_MILLI

    /** Processa um quadro; devolve o evento do detector (para retorno visual), se houver. */
    fun onFrame(f: FaceFeatures): SwitchEvent? {
        if (phase == Phase.DONE) return null
        val t = f.tsNanos
        if (startNanos == NONE) {
            startNanos = t
            phaseStartNanos = t
            if (phase == Phase.REST) restNanos = drawRest()
        }
        val dt = if (lastNanos == NONE || t < lastNanos) 0L else t - lastNanos
        lastNanos = t
        val event = detector.update(f)
        if (phase == Phase.NATURAL) {
            naturalElapsedNanos = t - phaseStartNanos
            if (!f.facePresent) noFaceNanos += dt
            if (detector.closuresEnded != closuresSeen) {
                closuresSeen = detector.closuresEnded
                histogram[bin(detector.lastClosureMillis)]++
            }
            if (event != null) naturalFalse++
            if (naturalElapsedNanos >= config.naturalMillis * NANOS_PER_MILLI) startIntentional(t)
            return event
        }
        when (phase) {
            Phase.REST -> {
                if (event != null) intentionalFalse++
                if (t - phaseStartNanos >= restNanos) startCue(t)
            }
            Phase.CUE -> {
                if (event != null) {
                    val gestureStart = event.tsNanos - event.holdMillis * NANOS_PER_MILLI
                    if (gestureStart >= phaseStartNanos) {
                        val reaction = (event.tsNanos - phaseStartNanos) / NANOS_PER_MILLI
                        hits++
                        reactionSum += reaction
                        holdSum += event.holdMillis
                        if (reaction < reactionMin) reactionMin = reaction
                        if (reaction > reactionMax) reactionMax = reaction
                        nextCue(t)
                        return event
                    }
                    intentionalFalse++
                }
                if (t - phaseStartNanos >= config.responseWindowMillis * NANOS_PER_MILLI) {
                    misses++
                    nextCue(t)
                }
            }
            else -> Unit
        }
        return event
    }

    /** Encerra a fase natural agora e vai para os pedidos (o tempo natural contado até aqui vale). */
    fun skipNatural() {
        if (phase != Phase.NATURAL) return
        if (lastNanos == NONE) {
            phase = Phase.REST
            return
        }
        startIntentional(lastNanos)
    }

    /** Interrompe o teste; [summary] fica com o que foi contado. */
    fun finish() {
        if (phase != Phase.DONE) {
            interrupted = true
            phase = Phase.DONE
        }
    }

    fun summary(): Summary {
        val naturalMillis = naturalElapsedNanos / NANOS_PER_MILLI
        return Summary(
            naturalElapsedMillis = naturalMillis,
            naturalNoFaceMillis = noFaceNanos / NANOS_PER_MILLI,
            naturalFalse = naturalFalse,
            falsePer10Min = if (naturalMillis <= 0L) Double.NaN else naturalFalse * 600_000.0 / naturalMillis,
            closureHistogram = histogram.toList(),
            cues = hits + misses,
            hits = hits,
            misses = misses,
            intentionalFalse = intentionalFalse,
            meanReactionMillis = if (hits == 0) Double.NaN else reactionSum.toDouble() / hits,
            minReactionMillis = if (hits == 0) -1L else reactionMin,
            maxReactionMillis = if (hits == 0) -1L else reactionMax,
            meanHoldMillis = if (hits == 0) Double.NaN else holdSum.toDouble() / hits,
            cancelledByFaceLoss = detector.cancelledByFaceLoss,
            ignoredTooLong = detector.ignoredTooLong,
            minHoldMillis = config.detector.minHoldMillis,
            interrupted = interrupted,
        )
    }

    private fun startIntentional(t: Long) {
        if (config.intentionalCount == 0) {
            phase = Phase.DONE
            return
        }
        phase = Phase.REST
        phaseStartNanos = t
        restNanos = drawRest()
    }

    private fun startCue(t: Long) {
        phase = Phase.CUE
        phaseStartNanos = t
        cueIndex++
    }

    private fun nextCue(t: Long) {
        if (cueIndex >= config.intentionalCount) {
            phase = Phase.DONE
            return
        }
        phase = Phase.REST
        phaseStartNanos = t
        restNanos = drawRest()
    }

    private fun drawRest(): Long {
        val span = config.restMaxMillis - config.restMinMillis
        val millis = config.restMinMillis + if (span == 0L) 0L else random.nextLong(span + 1)
        return millis * NANOS_PER_MILLI
    }

    private fun bin(millis: Long): Int {
        for (i in EDGES.indices) if (millis < EDGES[i]) return i
        return EDGES.size
    }

    companion object {
        /** Limites das faixas do histograma de duração (ms): <100, 100–200, 200–400, 400–700, 700–1000, ≥1000. */
        val HISTOGRAM_EDGES_MILLIS: List<Long> = listOf(100L, 200L, 400L, 700L, 1_000L)
        private val EDGES: LongArray = HISTOGRAM_EDGES_MILLIS.toLongArray()
        private const val NONE = Long.MIN_VALUE
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
