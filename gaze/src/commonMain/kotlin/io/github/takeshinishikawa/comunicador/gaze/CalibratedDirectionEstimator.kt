package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import kotlin.math.abs

/**
 * Estimador de direção **calibrado** (TK-031, recorte do L04): sinal bruto da [variant] menos o neutro, normalizado
 * pelos extremos de cada eixo ([AxisCalibration.normalize]), limiar + histerese e permanência mínima.
 *
 * - Entra numa direção quando o eixo de maior módulo normalizado passa de [Config.enter]; fica nela enquanto o mesmo
 *   eixo, no mesmo sentido, seguir ≥ [Config.exit] — salvo se o **outro** eixo passar de [Config.enter] e ficar maior
 *   que o atual (troca de eixo direta, sem passar pelo centro).
 * - Amplitude mínima de cada lado: `max(mínimo fixo, madFactor × MAD do neutro)` ([AxisCalibration.minSpanFor]); lado
 *   menor que o ruído do neutro não conta.
 * - Olho fechado relativo à abertura/`eyeBlink` do neutro calibrado ([DirectionSignals.eyesClosed]): olhar para baixo
 *   fecha parte da pálpebra e continua sendo BAIXO.
 * - Uma direção nova (inclusive voltar ao centro) só vale depois de proposta sem interrupção por
 *   [Config.minDwellMillis] (pelos `tsNanos` dos quadros): oscilação quadro a quadro não troca a saída.
 * - Sem rosto, olhos fechados ou sinal indisponível (variante [SignalVariant.BLENDSHAPES] sem blendshapes) →
 *   [Direction.UNKNOWN] e o estado volta ao centro.
 * - Sem calibração da variante → sempre [Direction.UNKNOWN] (sinais brutos continuam em [lastRawHorizontal] e
 *   [lastRawVertical]).
 *
 * - **Filtros opcionais (TK-030), desligados por padrão:** [Config.signalFilter] suaviza os sinais **normalizados**
 *   (One Euro por tempo ou EMA com rampa por amostra) antes do limiar; [Config.majorityWindow] > 0 aplica maioria em
 *   janela à direção de saída, depois da permanência mínima. Sem rosto, olho fechado ou sinal ausente zeram os dois.
 *   Com filtro, [lastNormalizedHorizontal]/[lastNormalizedVertical] mostram o valor filtrado (o que decide).
 *
 * Fora deste recorte: compensação de pose, modos 2/3 e só vertical.
 * Uma thread por vez; sem alocação além do [GazeSample] devolvido.
 */
class CalibratedDirectionEstimator(
    calibration: DirectionCalibration?,
    val variant: SignalVariant,
    private val config: Config = Config(),
) {
    /** Parâmetros (frações do extremo calibrado; valores de partida para o laboratório). */
    data class Config(
        val enter: Float = 0.5f,
        val exit: Float = 0.3f,
        val minDwellMillis: Long = 150L,
        /**
         * Amplitude mínima fixa (neutro → extremo) para um lado do eixo valer, por tipo de sinal; com MAD do neutro na
         * calibração vale `max(fixo, madFactor × MAD)`.
         */
        val minSpanIris: Float = 0.005f,
        val minSpanBlendshapes: Float = 0.03f,
        val madFactor: Float = AxisCalibration.DEFAULT_MAD_FACTOR,
        /** Critério de olho fechado (relativo ao neutro calibrado; fixo sem referência). */
        val closure: EyeClosure = EyeClosure(),
        /** Filtro dos sinais normalizados (TK-030); [SignalFilter.NONE] = comportamento sem filtro. */
        val signalFilter: SignalFilter = SignalFilter.NONE,
        val oneEuro: OneEuroFilter.Params = OneEuroFilter.Params(),
        val ema: RampedEma.Params = RampedEma.Params(),
        /** Tamanho da janela de maioria na direção de saída (quadros); 0 = desligada. */
        val majorityWindow: Int = 0,
    ) {
        init {
            require(enter > 0f && exit in 0f..enter) { "exit deve ficar entre 0 e enter (> 0)" }
            require(minDwellMillis >= 0) { "minDwellMillis negativo" }
            require(minSpanIris > 0f && minSpanBlendshapes > 0f) { "amplitude mínima deve ser > 0" }
            require(madFactor >= 0f) { "madFactor negativo" }
            require(majorityWindow >= 0) { "majorityWindow negativo" }
        }
    }

    private val cal: VariantCalibration? = calibration?.forVariant(variant)
    private val neutralOpenness = calibration?.neutralOpenness ?: Float.NaN
    private val neutralBlink = calibration?.neutralBlink ?: Float.NaN

    /** Amplitude mínima efetiva do eixo horizontal (fixa ou pela MAD do neutro). */
    val minSpanHorizontal: Float = cal?.horizontal?.minSpanFor(config.minSpanIris, config.madFactor) ?: config.minSpanIris

    /** Amplitude mínima efetiva do eixo vertical da [variant]. */
    val minSpanVertical: Float = minSpanVerticalBase(variant, config).let { base ->
        cal?.vertical?.minSpanFor(base, config.madFactor) ?: base
    }
    private val minSpanH = minSpanHorizontal
    private val minSpanV = minSpanVertical
    private val dwellNanos = config.minDwellMillis * 1_000_000L
    private val euroH = OneEuroFilter(config.oneEuro)
    private val euroV = OneEuroFilter(config.oneEuro)
    private val emaH = RampedEma(config.ema)
    private val emaV = RampedEma(config.ema)
    private val majority: MajorityWindow? = if (config.majorityWindow > 0) MajorityWindow(config.majorityWindow) else null

    /** `true` se há calibração para a [variant]. */
    val isCalibrated: Boolean get() = cal != null

    private var current: Direction = Direction.CENTER
    private var pending: Direction = Direction.CENTER
    private var pendingSinceNanos: Long = 0L

    /** Últimos sinais (para exibir no laboratório); `NaN` se indisponíveis. */
    var lastRawHorizontal: Float = Float.NaN
        private set
    var lastRawVertical: Float = Float.NaN
        private set
    var lastNormalizedHorizontal: Float = Float.NaN
        private set
    var lastNormalizedVertical: Float = Float.NaN
        private set

    fun reset() {
        current = Direction.CENTER
        pending = Direction.CENTER
        lastRawHorizontal = Float.NaN
        lastRawVertical = Float.NaN
        lastNormalizedHorizontal = Float.NaN
        lastNormalizedVertical = Float.NaN
        lastEyesClosed = false
        resetFilters()
    }

    fun update(f: FaceFeatures): GazeSample {
        if (!f.facePresent) {
            lastRawHorizontal = Float.NaN
            lastRawVertical = Float.NaN
            lastEyesClosed = false
            return unknown(f)
        }
        val h = DirectionSignals.horizontal(f)
        val v = DirectionSignals.vertical(f, variant)
        lastRawHorizontal = h
        lastRawVertical = v
        val closed = DirectionSignals.eyesClosed(f, config.closure, neutralOpenness, neutralBlink)
        lastEyesClosed = closed
        val c = cal ?: return unknown(f)
        val hRaw = c.horizontal.normalize(h, minSpanH)
        val vRaw = c.vertical.normalize(v, minSpanV)
        lastNormalizedHorizontal = hRaw
        lastNormalizedVertical = vRaw
        if (closed) return unknown(f)
        if (hRaw.isNaN() || vRaw.isNaN()) return unknown(f)
        val hn: Float
        val vn: Float
        when (config.signalFilter) {
            SignalFilter.NONE -> { hn = hRaw; vn = vRaw }
            SignalFilter.ONE_EURO -> { hn = euroH.filter(hRaw, f.tsNanos); vn = euroV.filter(vRaw, f.tsNanos) }
            SignalFilter.EMA -> { hn = emaH.filter(hRaw); vn = emaV.filter(vRaw) }
        }
        lastNormalizedHorizontal = hn
        lastNormalizedVertical = vn

        // Histerese: fica na direção atual enquanto o eixo dela seguir ≥ saída, a menos que o outro eixo passe da
        // entrada e fique maior (aí a troca de eixo é liberada).
        val hold = when (current) {
            Direction.RIGHT -> hn >= config.exit && !(abs(vn) >= config.enter && abs(vn) > abs(hn))
            Direction.LEFT -> hn <= -config.exit && !(abs(vn) >= config.enter && abs(vn) > abs(hn))
            Direction.UP -> vn >= config.exit && !(abs(hn) >= config.enter && abs(hn) > abs(vn))
            Direction.DOWN -> vn <= -config.exit && !(abs(hn) >= config.enter && abs(hn) > abs(vn))
            else -> false
        }
        val proposed = if (hold) {
            current
        } else {
            when {
                abs(hn) >= abs(vn) && abs(hn) >= config.enter -> if (hn > 0f) Direction.RIGHT else Direction.LEFT
                abs(vn) > abs(hn) && abs(vn) >= config.enter -> if (vn > 0f) Direction.UP else Direction.DOWN
                else -> Direction.CENTER
            }
        }
        if (proposed == current) {
            pending = current
        } else {
            if (proposed != pending) {
                pending = proposed
                pendingSinceNanos = f.tsNanos
            }
            if (f.tsNanos - pendingSinceNanos >= dwellNanos) current = proposed
        }

        val magnitude = maxOf(abs(hn), abs(vn))
        val confidence = if (current == Direction.CENTER) {
            (1f - magnitude / config.enter).coerceIn(0f, 1f)
        } else {
            magnitude.coerceIn(0f, 1f)
        }
        val out = majority?.update(current) ?: current
        return GazeSample(f.tsNanos, out, confidence, f.qualityFlags)
    }

    /** `true` se o último quadro foi lido como olho fechado (para o painel do laboratório). */
    var lastEyesClosed: Boolean = false
        private set

    private fun resetFilters() {
        euroH.reset()
        euroV.reset()
        emaH.reset()
        emaV.reset()
        majority?.reset()
    }

    private fun unknown(f: FaceFeatures): GazeSample {
        current = Direction.CENTER
        pending = Direction.CENTER
        resetFilters()
        if (!f.facePresent) {
            lastNormalizedHorizontal = Float.NaN
            lastNormalizedVertical = Float.NaN
        }
        return GazeSample(f.tsNanos, Direction.UNKNOWN, 0f, f.qualityFlags)
    }

    companion object {
        /** Amplitude mínima fixa do eixo vertical da [variant]. */
        fun minSpanVerticalBase(variant: SignalVariant, config: Config = Config()): Float =
            if (variant == SignalVariant.BLENDSHAPES) config.minSpanBlendshapes else config.minSpanIris
    }
}

/** Filtro dos sinais normalizados do [CalibratedDirectionEstimator] (TK-030). */
enum class SignalFilter { NONE, ONE_EURO, EMA }
