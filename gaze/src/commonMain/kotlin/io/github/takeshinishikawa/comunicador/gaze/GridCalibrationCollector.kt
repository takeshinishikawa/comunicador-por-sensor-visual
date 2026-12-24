package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags

/**
 * Ponto de calibração da grade em **frações da tela** (0…1, a partir do canto superior esquerdo, como
 * [io.github.takeshinishikawa.comunicador.core.model.ScreenPoint]). A conversão para cm fica com quem ajusta o modelo
 * ([ScreenGeometry], TK-062), para a coleta não depender do aparelho.
 */
data class GridTarget(val xFrac: Float, val yFrac: Float) {
    init {
        require(xFrac in 0f..1f && yFrac in 0f..1f) { "alvo fora da tela" }
    }

    /** O ponto no meio da tela (é nele que a coleta aprende o neutro de olho aberto). */
    val isCenter: Boolean get() = xFrac == 0.5f && yFrac == 0.5f
}

/** Sequências de calibração da grade (arquitetura §3 "Grade"; ADR-003). O **centro vem primeiro** nas duas. */
object GridLayouts {
    /** Margem padrão: os cantos ficam a 10% da borda (cobrem os centros das células de uma grade 3×4). */
    const val DEFAULT_MARGIN: Float = 0.1f

    /** 5 pontos: centro e os quatro cantos (ridge de 1º grau). */
    fun fivePoints(margin: Float = DEFAULT_MARGIN): List<GridTarget> {
        val lo = margin
        val hi = 1f - margin
        return listOf(
            GridTarget(0.5f, 0.5f),
            GridTarget(lo, lo), GridTarget(hi, lo),
            GridTarget(lo, hi), GridTarget(hi, hi),
        )
    }

    /** 9 pontos: centro e depois o resto da grade 3×3, linha a linha (permite o 2º grau, escolhido por LOO). */
    fun ninePoints(margin: Float = DEFAULT_MARGIN): List<GridTarget> {
        val levels = floatArrayOf(margin, 0.5f, 1f - margin)
        val out = ArrayList<GridTarget>(9)
        out += GridTarget(0.5f, 0.5f)
        for (y in levels) for (x in levels) if (x != 0.5f || y != 0.5f) out += GridTarget(x, y)
        return out
    }
}

/**
 * Sinais brutos usados pela grade, índices fixos em [GridPointSample.medians]. As duas variantes saem das **mesmas
 * amostras** (arquitetura §3 "Duas variantes"): [SignalVariant.IRIS_ONLY] usa só a íris; [SignalVariant.BLENDSHAPES]
 * usa a íris **e** `eyeLook*` (entrada combinada do ADR-003; a regressão pondera cada sinal).
 */
object GridSignals {
    const val H_IRIS: Int = 0
    const val V_IRIS: Int = 1
    const val H_BLEND: Int = 2
    const val V_BLEND: Int = 3
    const val COUNT: Int = 4

    private val IRIS = intArrayOf(H_IRIS, V_IRIS)
    private val BLEND = intArrayOf(H_IRIS, V_IRIS, H_BLEND, V_BLEND)

    /** Índices dos sinais da [variant] (não modifique o array devolvido). */
    fun indicesFor(variant: SignalVariant): IntArray = when (variant) {
        SignalVariant.IRIS_ONLY -> IRIS
        SignalVariant.BLENDSHAPES -> BLEND
    }

    /** Preenche [out] (tamanho ≥ [COUNT]) com os sinais de [f]; `NaN` = indisponível. Sem alocação. */
    fun read(f: FaceFeatures, out: FloatArray) {
        out[H_IRIS] = DirectionSignals.horizontal(f)
        out[V_IRIS] = DirectionSignals.verticalIris(f)
        out[H_BLEND] = DirectionSignals.horizontalBlendshapes(f)
        out[V_BLEND] = DirectionSignals.verticalBlendshapes(f)
    }
}

/**
 * Resultado de um ponto: medianas dos sinais ([GridSignals]) das amostras aceitas e quantas foram ([samples]).
 * Mediana de blendshape `NaN` se eles não cobriram a maioria das amostras do ponto.
 */
class GridPointSample(val target: GridTarget, medians: FloatArray, val samples: Int) {
    private val values = medians.copyOf(GridSignals.COUNT)

    /** Mediana do sinal [index] ([GridSignals]). */
    fun median(index: Int): Float = values[index]

    /** `true` se todos os sinais da [variant] estão disponíveis. */
    fun hasVariant(variant: SignalVariant): Boolean = GridSignals.indicesFor(variant).none { values[it].isNaN() }

    override fun toString(): String = "GridPointSample($target, ${values.contentToString()}, n=$samples)"
}

/**
 * Coleta da calibração da grade (TK-061): um alvo de cada vez, na ordem de [targets] ([GridLayouts.fivePoints] ou
 * [GridLayouts.ninePoints]; 1 ponto serve à correção de deriva, TK-063). Em cada alvo descarta os primeiros
 * [Config.settleMillis] (o olho ainda está chegando), rejeita quadros por qualidade e, ao fim do alvo, guarda a
 * **mediana** de cada sinal. Alvo com menos de [Config.minSamples] amostras aceitas é refeito, até
 * [Config.maxAttemptsPerPoint] vezes; depois a coleta falha ([State.FAILED]) ou, com [Config.skipFailedPoints] (teste da
 * grade, TK-064), pula o alvo ([skipped]) e segue.
 *
 * **Pausa (voz):** o tempo do alvo só corre com quadros entregues; para falar entre alvos ou antes de uma nova
 * tentativa, quem chama simplesmente não entrega quadros e, se o alvo já tinha começado, usa [restartCurrentTarget].
 *
 * **Rejeição por qualidade** (contadores para o laboratório): sem rosto; olhos fechados ([DirectionSignals.eyesClosed]
 * — relativo ao neutro: o do **ponto central** de [targets], ou o passado em [neutralOpenness]/[neutralBlink]; antes
 * dele, ou sem centro na lista, limite fixo); baixa
 * confiança (qualquer bit de [Config.rejectFlags], padrão íris instável ou olho encoberto); íris ausente.
 *
 * Só agregados saem daqui ([result]); as amostras ficam em buffers fixos em RAM, reaproveitados a cada alvo. Tempo
 * pelos `tsNanos`. Uma thread por vez.
 */
class GridCalibrationCollector(
    val targets: List<GridTarget>,
    private val config: Config = Config(),
    neutralOpenness: Float = Float.NaN,
    neutralBlink: Float = Float.NaN,
) {
    data class Config(
        val pointMillis: Long = 1_500L,
        /** Início de cada alvo descartado (sacada + estabilização). */
        val settleMillis: Long = 300L,
        val minSamples: Int = 8,
        val maxAttemptsPerPoint: Int = 3,
        val closure: EyeClosure = EyeClosure(),
        /** Quadro com qualquer um destes bits é rejeitado por baixa confiança. */
        val rejectFlags: QualityFlags = QualityFlags.IRIS_UNRELIABLE + QualityFlags.EYE_OCCLUDED,
        /** Alvo sem amostras depois das tentativas é pulado ([skipped]) em vez de derrubar a coleta. */
        val skipFailedPoints: Boolean = false,
        /** Capacidade do buffer por alvo (amostras acima disso são ignoradas). */
        val capacity: Int = 256,
    ) {
        init {
            require(settleMillis in 0 until pointMillis) { "settleMillis deve ser menor que pointMillis" }
            require(minSamples >= 1 && maxAttemptsPerPoint >= 1 && capacity >= minSamples) { "parâmetros inválidos" }
        }
    }

    enum class State { RUNNING, DONE, FAILED }

    init {
        require(targets.isNotEmpty()) { "sem alvos" }
    }

    var state: State = State.RUNNING
        private set

    /** Índice do alvo atual em [targets]. */
    var pointIndex: Int = 0
        private set

    /** Tentativa atual do alvo (1 = primeira). */
    var attempt: Int = 1
        private set

    /** Fração do alvo atual já decorrida (0…1), para a interface. */
    var progress: Float = 0f
        private set

    /** Alvo atual (`null` quando terminou). */
    val currentTarget: GridTarget? get() = if (state == State.RUNNING) targets[pointIndex] else null

    /** Um [GridPointSample] por alvo colhido, na ordem de [targets] (só em [State.DONE]; sem os [skipped]). */
    var result: List<GridPointSample>? = null
        private set

    /** Referência de olho aberto (mediana da abertura no centro, ou a recebida); `NaN` se não houver. */
    var neutralOpenness: Float = neutralOpenness
        private set

    /** Referência de `eyeBlink` no centro (ou a recebida); `NaN` se não houver. */
    var neutralBlink: Float = neutralBlink
        private set

    var rejectedNoFace: Int = 0
        private set
    var rejectedEyesClosed: Int = 0
        private set
    var rejectedLowConfidence: Int = 0
        private set

    private val skippedIndices = ArrayList<Int>()

    /** Índices (em [targets]) dos alvos pulados ([Config.skipFailedPoints]). */
    val skipped: List<Int> get() = skippedIndices

    /** Alvos pulados em sequência até agora (zera a cada alvo colhido). */
    var consecutiveSkips: Int = 0
        private set

    /** Amostras já colhidas (mesmo antes do fim), na ordem de [targets], sem os [skipped]. */
    val collected: List<GridPointSample> get() = done

    /** `true` se o último quadro entregue virou amostra do alvo atual. */
    var lastFrameAccepted: Boolean = false
        private set

    /** Alvo onde se aprende o neutro: o ponto central (−1 = não aprende: neutro recebido ou lista sem centro). */
    private val neutralIndex =
        if (neutralOpenness.isNaN() && neutralBlink.isNaN()) targets.indexOfFirst { it.isCenter } else -1
    private val signals = FloatArray(GridSignals.COUNT)
    private val buffers = Array(GridSignals.COUNT) { FloatArray(config.capacity) }
    private val counts = IntArray(GridSignals.COUNT)
    private val opens = FloatArray(config.capacity)
    private val blinks = FloatArray(config.capacity)
    private var nOpen = 0
    private var nBlink = 0
    private var stepStartNanos = Long.MIN_VALUE
    private val done = ArrayList<GridPointSample>(targets.size)

    /** Recomeça o alvo atual do zero, sem gastar tentativa (pausa no meio do alvo). */
    fun restartCurrentTarget() {
        if (state == State.RUNNING) restartPoint()
    }

    fun onFrame(f: FaceFeatures) {
        lastFrameAccepted = false
        if (state != State.RUNNING) return
        val ts = f.tsNanos
        if (stepStartNanos == Long.MIN_VALUE) stepStartNanos = ts
        val elapsed = (ts - stepStartNanos) / 1_000_000L
        progress = (elapsed.toFloat() / config.pointMillis).coerceIn(0f, 1f)
        if (elapsed >= config.pointMillis) {
            finishPoint()
            return
        }
        if (elapsed < config.settleMillis) return
        if (!f.facePresent) {
            rejectedNoFace++
            return
        }
        if ((f.qualityFlags.bits and config.rejectFlags.bits) != 0) {
            rejectedLowConfidence++
            return
        }
        if (DirectionSignals.eyesClosed(f, config.closure, neutralOpenness, neutralBlink)) {
            rejectedEyesClosed++
            return
        }
        GridSignals.read(f, signals)
        if (signals[GridSignals.H_IRIS].isNaN() || signals[GridSignals.V_IRIS].isNaN()) {
            rejectedLowConfidence++ // íris é obrigatória (as duas variantes a usam)
            return
        }
        for (i in 0 until GridSignals.COUNT) {
            val v = signals[i]
            if (!v.isNaN() && counts[i] < config.capacity) buffers[i][counts[i]++] = v
        }
        lastFrameAccepted = true
        if (pointIndex == neutralIndex) {
            val open = DirectionSignals.mean(f.openLeft, f.openRight)
            if (!open.isNaN() && nOpen < config.capacity) opens[nOpen++] = open
            if (f.hasBlendshapes) {
                val blink = DirectionSignals.mean(f.eyeBlinkLeft, f.eyeBlinkRight)
                if (!blink.isNaN() && nBlink < config.capacity) blinks[nBlink++] = blink
            }
        }
    }

    private fun finishPoint() {
        val n = counts[GridSignals.H_IRIS]
        if (n < config.minSamples) {
            if (attempt < config.maxAttemptsPerPoint) {
                attempt++
                restartPoint()
            } else if (config.skipFailedPoints) {
                skippedIndices += pointIndex
                consecutiveSkips++
                nextPoint()
            } else {
                state = State.FAILED
            }
            return
        }
        val medians = FloatArray(GridSignals.COUNT)
        for (i in 0 until GridSignals.COUNT) {
            val k = counts[i]
            val enough = if (i == GridSignals.H_IRIS || i == GridSignals.V_IRIS) k > 0 else k >= config.minSamples && k * 2 >= n
            medians[i] = if (enough) median(buffers[i], k) else Float.NaN
        }
        done += GridPointSample(targets[pointIndex], medians, n)
        consecutiveSkips = 0
        if (pointIndex == neutralIndex) {
            if (nOpen >= config.minSamples) neutralOpenness = median(opens, nOpen)
            if (nBlink >= config.minSamples) neutralBlink = median(blinks, nBlink)
        }
        nextPoint()
    }

    private fun nextPoint() {
        if (pointIndex == targets.lastIndex) {
            result = done.toList()
            state = State.DONE
            progress = 1f
        } else {
            pointIndex++
            attempt = 1
            restartPoint()
        }
    }

    private fun restartPoint() {
        counts.fill(0)
        nOpen = 0
        nBlink = 0
        progress = 0f
        stepStartNanos = Long.MIN_VALUE
    }

    private fun median(values: FloatArray, n: Int): Float {
        val sorted = values.copyOf(n)
        sorted.sort()
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2f
    }
}
