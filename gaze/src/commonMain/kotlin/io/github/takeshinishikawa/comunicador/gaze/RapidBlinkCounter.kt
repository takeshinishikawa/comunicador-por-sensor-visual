package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures

/** As duas regras em teste no Lab (TK-242): quantas piscadas rápidas seguidas formam o gesto. */
enum class BlinkRule(val blinks: Int) { THREE(3), FOUR(4) }

/** Série confirmada: [startNanos] = começo do 1º fechamento; [confirmedNanos] = quadro que completou o tempo sem piscar depois dela. */
data class RapidBlinkSeries(val rule: BlinkRule, val startNanos: Long, val confirmedNanos: Long)

/**
 * Conta séries de 3 e de 4 piscadas rápidas, as duas regras ao mesmo tempo, sobre os fechamentos do [LongBlinkDetector] (que decide
 * sozinho o que é olho fechado).
 *
 * - Série = fechamentos de até [Config.maxClosureMillis], com [Config.quietMillis] de olho aberto **antes e depois**, e a janela do
 *   começo do 1º ao começo do último dentro do limite da regra. Só o total decide: 4 não contam como 3, e 5 não contam.
 * - Fechamento longo, rosto perdido ou buraco de mais de [Config.maxFrameGapMillis] entre quadros (pode esconder uma piscada) cancela a
 *   série, e o tempo sem piscar recomeça.
 * - Quem completa o tempo sem piscar é um quadro de olho **aberto**: fechado nessa hora, a série continua aberta.
 * - Quadro repetido ou atrasado é ignorado, também para o detector.
 *
 * As durações têm a precisão de um quadro. Tempo por `tsNanos`; só contadores em RAM. Uma thread por vez.
 */
class RapidBlinkCounter(private val detector: LongBlinkDetector, val config: Config = Config()) {
    constructor(calibration: DirectionCalibration?, config: Config = Config()) : this(LongBlinkDetector(calibration), config)

    /** Valores escritos antes do teste (01/01/2027): não se reajustam depois do resultado. */
    data class Config(
        val maxClosureMillis: Long = 400L,
        val quietMillis: Long = 1_000L,
        val threeWindowMillis: Long = 1_500L,
        val fourWindowMillis: Long = 2_000L,
        val maxFrameGapMillis: Long = 300L,
    ) {
        init {
            require(maxClosureMillis > 0 && quietMillis > 0 && maxFrameGapMillis > 0) { "tempos devem ser positivos" }
            require(threeWindowMillis in 1..fourWindowMillis) { "janelas inválidas" }
        }

        fun windowMillis(rule: BlinkRule): Long = if (rule == BlinkRule.THREE) threeWindowMillis else fourWindowMillis
    }

    init {
        require(detector.config.gapToleranceMillis == 0L) { "emendar fechamentos juntaria duas piscadas rápidas" }
    }

    private var lastNanos = NONE
    private var closedSince = NONE
    private var openSince = NONE

    /** Já houve olho aberto pelo tempo pedido: o próximo fechamento pode abrir uma série. */
    private var armed = false
    private var count = 0
    private var firstStart = NONE
    private var lastStart = NONE

    /** Há uma série começada, ainda sem decisão. */
    val inSeries: Boolean get() = count > 0

    /** Fechamentos vistos até reabrir, de qualquer duração, em série ou não. */
    var closures: Int = 0
        private set

    /** Começo e duração do último deles. */
    var lastClosureStartNanos: Long = NONE
        private set
    val lastClosureMillis: Long get() = detector.lastClosureMillis

    /** Processa um quadro; devolve a série quando ela se confirma. */
    fun update(f: FaceFeatures): RapidBlinkSeries? {
        val t = f.tsNanos
        if (lastNanos != NONE && t <= lastNanos) return null
        val gap = lastNanos != NONE && t - lastNanos > config.maxFrameGapMillis * MILLI
        lastNanos = t
        val endedBefore = detector.closuresEnded
        detector.update(f)
        if (!f.facePresent || gap) {
            cancel()
            openSince = NONE
        }
        if (!f.facePresent) {
            closedSince = NONE
            return null
        }
        if (detector.isClosed) {
            if (closedSince == NONE) onClosed(t)
            openSince = NONE
            return null
        }
        if (detector.closuresEnded != endedBefore) {
            closures++
            lastClosureStartNanos = closedSince
            if (detector.lastClosureMillis > config.maxClosureMillis) cancel()
        }
        closedSince = NONE
        if (openSince == NONE) openSince = t
        if (t - openSince < config.quietMillis * MILLI) return null
        val series = confirmed(t)
        count = 0
        armed = true
        return series
    }

    private fun onClosed(t: Long) {
        closedSince = t
        if (armed) {
            firstStart = t
            count = 1
        } else if (count > 0) {
            count++
        }
        lastStart = t
        armed = false
    }

    private fun confirmed(t: Long): RapidBlinkSeries? {
        val rule = BlinkRule.entries.firstOrNull { it.blinks == count } ?: return null
        if (lastStart - firstStart > config.windowMillis(rule) * MILLI) return null
        return RapidBlinkSeries(rule, firstStart, t)
    }

    private fun cancel() {
        count = 0
        armed = false
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val MILLI = 1_000_000L
    }
}
