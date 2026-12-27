package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.core.model.ScreenPoint
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt

/** Ângulo da cabeça em relação à direção da câmera (`H − K`, [PoseCompensation.headFromCamera]) nos dois eixos, em radianos. */
internal class HeadAngles(val horizontal: Float, val vertical: Float) {
    companion object {
        fun of(pose: NeutralPose?): HeadAngles? = pose?.takeIf { it.isUsable }?.let {
            HeadAngles(PoseCompensation.headFromCamera(it.headYaw, it.faceX), PoseCompensation.headFromCamera(it.headPitch, it.faceY))
        }

        /** Mediana por eixo dos pontos com pose; `null` se nenhum tiver. */
        fun medianOf(samples: List<GridPointSample>): HeadAngles? {
            val all = samples.mapNotNull { of(it.pose) }
            if (all.isEmpty()) return null
            return HeadAngles(
                medianOf(FloatArray(all.size) { all[it].horizontal }),
                medianOf(FloatArray(all.size) { all[it].vertical }),
            )
        }
    }
}

/**
 * Efeito da cabeça na íris **desta pessoa** (TK-227): por eixo, quanto a íris lida anda por radiano de `H − K` com o olhar no
 * mesmo ponto. Só a inclinação: o centro dos quadros em que foi aprendida fica de fora, para não recentrar de carona.
 *
 * **Sinais** (conferidos em `FaceFeatureExtractor`, KDoc de [FaceFeatures]): yaw e `faceX` > 0 = direita do usuário, pitch e
 * `faceY` > 0 = cima, íris idem. Rosto à direita na imagem = câmera à esquerda do olho: `K = −atan(face)`, e
 * `H − K = H + atan(face)`. O meio dos cantos do olho fica à frente do centro de rotação, então cabeça à direita leva a íris
 * lida para a esquerda: espera-se inclinação negativa, e razão cabeça/olhar perto de −0,6 (0,20/0,35 da [PoseCompensationParams]).
 */
class HeadEffect(val horizontalPerRadian: Float, val verticalPerRadian: Float) {
    /** [sample] como seria lido com a cabeça em [neutral]; `null` sem pose ou sem íris. */
    internal fun correct(sample: GridPointSample, neutral: HeadAngles): GridPointSample? {
        val head = HeadAngles.of(sample.pose) ?: return null
        if (!sample.hasVariant(SignalVariant.IRIS_ONLY)) return null
        return sample.withIris(
            sample.median(GridSignals.H_IRIS) - horizontalPerRadian * (head.horizontal - neutral.horizontal),
            sample.median(GridSignals.V_IRIS) - verticalPerRadian * (head.vertical - neutral.vertical),
        )
    }
}

/**
 * Quadros de quem olha um **ponto fixo da tela** com o celular em vários lugares, para os lados e para cima e para baixo, sem girar nem
 * inclinar (girado junto com o rosto, `H − K` não muda e não há o que aprender). Rejeita pelos critérios de
 * [GridCalibrationCollector] e também sem pose. Com [hasEnough], [effect] dá o [HeadEffect] por mínimos quadrados com
 * intercepto próprio; sem isso é `null` ("não medida"), nunca uma inclinação enorme.
 *
 * Buffers de tamanho fixo, só em RAM ([clear] esvazia); cheio, ignora o resto. Uma thread por vez; [onFrame] e as leituras de
 * variação não alocam.
 */
class HeadMotion(
    private val neutralOpenness: Float = Float.NaN,
    private val neutralBlink: Float = Float.NaN,
    private val config: Config = Config(),
) {
    data class Config(
        val closure: EyeClosure = EyeClosure(),
        val rejectFlags: QualityFlags = QualityFlags.IRIS_UNRELIABLE + QualityFlags.EYE_OCCLUDED,
        /** Variação mínima de `H − K` (p10 a p90), nos **dois** eixos, e quadros mínimos. */
        val minSpanDegrees: Float = 6f,
        val minFrames: Int = 60,
        /** Tempo aceito mínimo ([acceptedMillis]); quem conduz a etapa diz quanto exige. */
        val minMillis: Long = 0L,
        /** ~34 s a 30 quadros por segundo. */
        val capacity: Int = 1_024,
    ) {
        init {
            require(minSpanDegrees > 0f && minFrames >= 3 && capacity >= minFrames) { "parâmetros inválidos" }
        }
    }

    private val headH = FloatArray(config.capacity)
    private val headV = FloatArray(config.capacity)
    private val irisH = FloatArray(config.capacity)
    private val irisV = FloatArray(config.capacity)
    private val millis = IntArray(config.capacity)
    private val sorted = FloatArray(config.capacity)
    private var firstNanos = NONE
    private var lastNanos = NONE

    /** Onde entra o primeiro quadro em [millis]: `0`, ou depois do que [append] juntou. */
    private var startMillis = 0

    var accepted: Int = 0
        private set
    var rejected: Int = 0
        private set

    /** Soma dos intervalos que terminam num quadro aceito; um buraco na câmera conta no máximo 100 ms. */
    var acceptedMillis: Long = 0L
        private set

    /** Variação p10–p90 de `H − K`, em graus; `0` sem quadros. */
    val horizontalSpanDegrees: Float get() = span(headH) { true }
    val verticalSpanDegrees: Float get() = span(headV) { true }

    val minMillis: Long get() = config.minMillis

    /** Variou o bastante nos dois eixos, sem olhar por quanto tempo. */
    val hasSpan: Boolean get() = horizontalSpanDegrees >= config.minSpanDegrees && verticalSpanDegrees >= config.minSpanDegrees

    val hasEnough: Boolean get() = accepted >= config.minFrames && acceptedMillis >= config.minMillis && hasSpan

    /** Um quadro; `true` = aceito. */
    fun onFrame(f: FaceFeatures): Boolean {
        val gap = if (lastNanos == NONE) 0L else ((f.tsNanos - lastNanos) / NANOS_PER_MILLI).coerceIn(0L, MAX_GAP_MILLIS)
        lastNanos = f.tsNanos
        if (accepted == config.capacity) return false
        val h = DirectionSignals.horizontal(f)
        val v = DirectionSignals.verticalIris(f)
        val headOnH = PoseCompensation.headFromCamera(f.headYaw, f.faceX)
        val headOnV = PoseCompensation.headFromCamera(f.headPitch, f.faceY)
        if (!f.facePresent || (f.qualityFlags.bits and config.rejectFlags.bits) != 0 ||
            DirectionSignals.eyesClosed(f, config.closure, neutralOpenness, neutralBlink) || !(h + v + headOnH + headOnV).isFinite()
        ) {
            rejected++
            return false
        }
        if (firstNanos == NONE) {
            firstNanos = f.tsNanos
            startMillis = nextBlockMillis()
        }
        headH[accepted] = headOnH
        headV[accepted] = headOnV
        irisH[accepted] = h
        irisV[accepted] = v
        millis[accepted] = startMillis + ((f.tsNanos - firstNanos) / NANOS_PER_MILLI).toInt()
        accepted++
        acceptedMillis += gap
        return true
    }

    fun clear() {
        accepted = 0
        rejected = 0
        acceptedMillis = 0L
        firstNanos = NONE
        lastNanos = NONE
    }

    /**
     * Junta no fim os quadros de [other], uma posição medida à parte: só entra a que ficou completa, e a jogada fora não deixa
     * nada aqui. O intervalo entre as duas não é tempo aceito, e [other] começa num bloco novo de [errorWhileMoving], para nenhum
     * bloco misturar posições; com ≥ 1 s, cada posição fica nas duas metades. Não cabe inteira: `false`, e nada entra.
     */
    fun append(other: HeadMotion): Boolean {
        if (accepted + other.accepted > config.capacity) return false
        val start = nextBlockMillis()
        other.headH.copyInto(headH, accepted, 0, other.accepted)
        other.headV.copyInto(headV, accepted, 0, other.accepted)
        other.irisH.copyInto(irisH, accepted, 0, other.accepted)
        other.irisV.copyInto(irisV, accepted, 0, other.accepted)
        for (i in 0 until other.accepted) millis[accepted + i] = start + other.millis[i]
        accepted += other.accepted
        rejected += other.rejected
        acceptedMillis += other.acceptedMillis
        firstNanos = NONE
        lastNanos = NONE
        return true
    }

    private fun nextBlockMillis(): Int = if (accepted == 0) 0 else (millis[accepted - 1] / BLOCK_MILLIS + 1) * BLOCK_MILLIS

    fun effect(): HeadEffect? = if (hasEnough) learn { true } else null

    /**
     * Quanto a leitura erra (cm) o ponto fixo [target] com o celular andando: média, por bloco de 0,5 s, da distância entre o
     * alvo e a previsão **média do bloco** (assim o tremor por quadro não esconde o efeito). O "depois" aprende nos blocos pares
     * e mede nos ímpares, e o contrário. Blocos alternados porque o roteiro anda primeiro num eixo e depois no outro.
     *
     * @param reader leitor da tela para um [HeadEffect] (`null` = leitura de hoje).
     * @param neutral `H − K` da calibração.
     * @return `null` se a leitura não puder ser feita ou se uma das metades não variar nos dois eixos.
     */
    internal fun errorWhileMoving(
        target: GridTarget,
        screen: ScreenGeometry,
        neutral: HeadAngles,
        reader: (HeadEffect?) -> ((GridPointSample) -> ScreenPoint?)?,
    ): MovingError? {
        if (!hasEnough) return null
        val today = reader(null) ?: return null
        var before = 0.0
        var after = 0.0
        for (learned in 0..1) {
            val measured = 1 - learned
            for (head in arrayOf(headH, headV)) if (span(head) { half(it) == learned } < config.minSpanDegrees / 2f) return null
            val effect = learn { half(it) == learned } ?: return null
            val corrected = reader(effect) ?: return null
            before += meanError(target, screen, measured, neutral, null, today) ?: return null
            after += meanError(target, screen, measured, neutral, effect, corrected) ?: return null
        }
        return MovingError((before / 2).toFloat(), (after / 2).toFloat())
    }

    private fun meanError(
        target: GridTarget, screen: ScreenGeometry, half: Int, neutral: HeadAngles, effect: HeadEffect?,
        read: (GridPointSample) -> ScreenPoint?,
    ): Double? {
        val blocks = (0 until accepted).filter { half(it) == half }.groupBy { millis[it] / BLOCK_MILLIS }.values.filter { it.size >= MIN_BLOCK_FRAMES }
        if (blocks.isEmpty()) return null
        return blocks.map { block ->
            var x = 0.0
            var y = 0.0
            for (i in block) {
                val dh = effect?.let { it.horizontalPerRadian * (headH[i] - neutral.horizontal) } ?: 0f
                val dv = effect?.let { it.verticalPerRadian * (headV[i] - neutral.vertical) } ?: 0f
                val p = read(GridPointSample(target, floatArrayOf(irisH[i] - dh, irisV[i] - dv, Float.NaN, Float.NaN), 1)) ?: return null
                x += p.xCm
                y += p.yCm
            }
            hypot(x / block.size - screen.xCm(target.xFrac), y / block.size - screen.yCm(target.yFrac))
        }.average()
    }

    private fun half(i: Int): Int = millis[i] / BLOCK_MILLIS % 2

    private inline fun learn(use: (Int) -> Boolean): HeadEffect? {
        val frames = (0 until accepted).filter(use)
        val h = LineFit.of(frames.size, { headH[frames[it]].toDouble() }, { irisH[frames[it]].toDouble() }) ?: return null
        val v = LineFit.of(frames.size, { headV[frames[it]].toDouble() }, { irisV[frames[it]].toDouble() }) ?: return null
        return HeadEffect(h.slope.toFloat(), v.slope.toFloat())
    }

    private inline fun span(values: FloatArray, use: (Int) -> Boolean): Float {
        var n = 0
        for (i in 0 until accepted) if (use(i)) sorted[n++] = values[i]
        if (n == 0) return 0f
        sorted.sort(0, n)
        return (quantile(n, 0.9f) - quantile(n, 0.1f)) * DEGREES
    }

    private fun quantile(n: Int, q: Float): Float {
        val at = q * (n - 1)
        val i = at.toInt()
        return if (i + 1 >= n) sorted[n - 1] else sorted[i] + (at - i) * (sorted[i + 1] - sorted[i])
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val NANOS_PER_MILLI = 1_000_000L
        const val MAX_GAP_MILLIS = 100L
        const val BLOCK_MILLIS = 500
        const val MIN_BLOCK_FRAMES = 5
        const val DEGREES = (180.0 / PI).toFloat()
    }
}

/** Erro (cm) no ponto fixo com o celular andando, sem e com o [HeadEffect] aprendido na outra metade dos quadros. */
data class MovingError(val beforeCm: Float, val afterCm: Float)

/** Reta por mínimos quadrados; [spread] = desvio padrão do que sobra dela (n − 2; `NaN` com menos de 3 pontos). */
internal class LineFit private constructor(val slope: Double, val spread: Double) {
    companion object {
        /** `null` se [x] não varia. */
        inline fun of(n: Int, x: (Int) -> Double, y: (Int) -> Double): LineFit? {
            var mx = 0.0
            var my = 0.0
            for (i in 0 until n) {
                mx += x(i) / n
                my += y(i) / n
            }
            var xx = 0.0
            var xy = 0.0
            var yy = 0.0
            for (i in 0 until n) {
                val dx = x(i) - mx
                val dy = y(i) - my
                xx += dx * dx
                xy += dx * dy
                yy += dy * dy
            }
            if (!(xx > 1e-12)) return null
            val slope = xy / xx
            return make(slope, if (n < 3) Double.NaN else sqrt((yy - slope * xy).coerceAtLeast(0.0) / (n - 2)))
        }

        fun make(slope: Double, spread: Double) = LineFit(slope, spread)
    }
}
