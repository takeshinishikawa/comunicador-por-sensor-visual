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
 * - Sem rosto ou sinal indisponível (variante [SignalVariant.BLENDSHAPES] sem blendshapes) → [Direction.UNKNOWN] e o
 *   estado volta ao centro.
 * - **Olhos fechados** → [Direction.UNKNOWN], mas o estado é **congelado**, não zerado: filtros, janela de maioria e
 *   direção atual ficam como estavam antes da piscada (só a troca pendente é cancelada) e o tempo dos filtros não
 *   anda durante o fechamento (ao reabrir, o One Euro vê um Δt de um quadro). Assim o 1º quadro depois da piscada, com
 *   a pálpebra ainda baixando (o que puxa o vertical para BAIXO), é suavizado pelo estado anterior em vez de virar
 *   semente do filtro. Fechamento (ou qualquer intervalo entre quadros filtrados) acima de
 *   [Config.filterFreezeMaxMillis] zera tudo, como a perda de rosto.
 * - Sem calibração da variante → sempre [Direction.UNKNOWN] (sinais brutos continuam em [lastRawHorizontal] e
 *   [lastRawVertical]).
 *
 * - **Filtros opcionais (TK-030), desligados por padrão:** [Config.signalFilter] suaviza os sinais **normalizados**
 *   (One Euro por tempo ou EMA com rampa por amostra) antes do limiar; [Config.majorityWindow] > 0 aplica maioria em
 *   janela à direção de saída, depois da permanência mínima (soma latência, ver [MajorityWindow]). Sem rosto, sinal
 *   ausente ou intervalo > [Config.filterFreezeMaxMillis] zeram os dois; olho fechado os congela.
 *   Com filtro, [lastNormalizedHorizontal]/[lastNormalizedVertical] mostram o valor filtrado (o que decide).
 *
 * - **Compensação de pose opcional (TK-222), desligada por padrão:** [Config.poseCompensation] desconta do sinal bruto o
 *   deslocamento do neutro causado pela mudança de ângulo da cabeça, posição do rosto e distância desde a calibração
 *   ([PoseCompensation]). Exige [DirectionCalibration.neutralPose]; sem ela, a saída é a de sempre. Zera e congela junto
 *   com os filtros.
 *
 * - **Centro refeito em repouso, opcional (TK-082), desligado por padrão:** [Config.restCentering] desconta o descanso torto do
 *   vertical ([RestCentering]); só enfraquece o sinal. Atravessa piscada e perda curta de rosto; ausência longa
 *   ([RestCenteringParams.forgetMillis]) e [reset] o apagam.
 *
 * - **Olho fechado na dúvida, opcional (TK-224), desligado por padrão:** [Config.closedEyes] troca o critério de cima pelo de
 *   [ClosedEyes]: com a leitura para BAIXO, um sinal só basta e um fechamento longo pede prova de olho aberto.
 *
 * - **Só vertical:** com o horizontal da calibração desligado ([AxisCalibration.isOff]), ESQUERDA e DIREITA nunca saem, por mais que o
 *   olho ande para os lados.
 *
 * Fora deste recorte: só horizontal.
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
        /**
         * Olho fechado congela o estado (filtros, maioria, direção); fechamento ou intervalo entre quadros filtrados
         * acima disto zera (o estado antigo já não representa o olhar).
         */
        val filterFreezeMaxMillis: Long = 300L,
        /** Corrige o neutro pela mudança de pose desde a calibração (TK-222); `false` = saída idêntica à sem compensação. */
        val poseCompensation: Boolean = false,
        val poseParams: PoseCompensationParams = PoseCompensationParams(),
        /** Refaz o centro vertical com o olhar em repouso; `null` = saída idêntica à sem isto. */
        val restCentering: RestCenteringParams? = null,
        /** Olho fechado na dúvida, pelo BAIXO calibrado; `null` = só [closure], saída idêntica à sem isto. */
        val closedEyes: ClosedEyesParams? = null,
    ) {
        init {
            require(enter > 0f && exit in 0f..enter) { "exit deve ficar entre 0 e enter (> 0)" }
            require(minDwellMillis >= 0) { "minDwellMillis negativo" }
            require(minSpanIris > 0f && minSpanBlendshapes > 0f) { "amplitude mínima deve ser > 0" }
            require(madFactor >= 0f) { "madFactor negativo" }
            require(majorityWindow >= 0) { "majorityWindow negativo" }
            require(filterFreezeMaxMillis >= 0) { "filterFreezeMaxMillis negativo" }
        }
    }

    private val cal: VariantCalibration? = calibration?.forVariant(variant)
    private val neutralOpenness = calibration?.neutralOpenness ?: Float.NaN
    private val neutralBlink = calibration?.neutralBlink ?: Float.NaN

    /** Fonte do sinal horizontal (íris, ou `eyeLookIn/Out` se a calibração da variante escolheu). */
    val horizontalSource: HorizontalSource = cal?.horizontalSource ?: HorizontalSource.IRIS

    /** Amplitude mínima efetiva do eixo horizontal (fixa pela fonte ou pela MAD do neutro). */
    val minSpanHorizontal: Float = DirectionCalibration.minSpanBase(horizontalSource, config).let { base ->
        cal?.horizontal?.minSpanFor(base, config.madFactor) ?: base
    }

    /** Amplitude mínima efetiva do eixo vertical da [variant]. */
    val minSpanVertical: Float = minSpanVerticalBase(variant, config).let { base ->
        cal?.vertical?.minSpanFor(base, config.madFactor) ?: base
    }
    /** Neutro (sinal bruto olhando o centro) e MAD dele, por eixo da [variant]; `NaN` sem calibração ou sem MAD. */
    val neutralHorizontal: Float = cal?.horizontal?.neutral ?: Float.NaN
    val neutralMadHorizontal: Float = cal?.horizontal?.neutralMad ?: Float.NaN
    val neutralVertical: Float = cal?.vertical?.neutral ?: Float.NaN
    val neutralMadVertical: Float = cal?.vertical?.neutralMad ?: Float.NaN

    private val minSpanH = minSpanHorizontal
    private val minSpanV = minSpanVertical
    private val dwellNanos = config.minDwellMillis * 1_000_000L
    private val euroH = OneEuroFilter(config.oneEuro)
    private val euroV = OneEuroFilter(config.oneEuro)
    private val emaH = RampedEma(config.ema)
    private val emaV = RampedEma(config.ema)
    private val majority: MajorityWindow? = if (config.majorityWindow > 0) MajorityWindow(config.majorityWindow) else null
    private val pose: PoseCompensation? =
        if (config.poseCompensation && calibration != null) PoseCompensation(calibration, variant, config) else null
    private val rest: RestCentering? = config.restCentering?.let(::RestCentering)
    private val restForgetNanos = (config.restCentering?.forgetMillis ?: 0L) * 1_000_000L
    private var lastRestNanos = NONE
    private val closedEyes: ClosedEyes? = config.closedEyes?.let { ClosedEyes(calibration, it, config.closure) }
    private val freezeMaxNanos = config.filterFreezeMaxMillis * 1_000_000L

    // Congelamento na piscada: tempo real do último quadro filtrado, intervalo típico entre quadros e o quanto o tempo
    // dos filtros está atrasado em relação ao real (tempo de olho fechado descontado).
    private var lastFilteredNanos = NONE
    private var frameNanos = DEFAULT_FRAME_NANOS
    private var filterOffsetNanos = 0L
    private var frozen = false

    /** `true` se a compensação de pose está ligada e a calibração tem a pose do neutro. */
    val compensatesPose: Boolean = config.poseCompensation && cal != null && calibration?.neutralPose?.isUsable == true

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

    /** O vertical antes de [Config.restCentering]: distância do centro **calibrado**. Igual ao normalizado sem ela e sem filtro. */
    var lastVerticalFromCalibration: Float = Float.NaN
        private set

    /**
     * Deslocamento do neutro **previsto** pela compensação no último quadro, na escala do sinal normalizado (> 0 = direita
     * ou cima): o que foi descontado. `0` com a compensação desligada, sem pose do neutro ou logo depois de zerar; também
     * para um lado FRACO, que não tem escala (o desconto no sinal bruto continua valendo).
     */
    val lastPoseShiftHorizontal: Float get() = normalizedShift(cal?.horizontal, pose?.shiftHorizontal, minSpanH)
    val lastPoseShiftVertical: Float get() = normalizedShift(cal?.vertical, pose?.shiftVertical, minSpanV)

    private fun normalizedShift(axis: AxisCalibration?, shift: Float?, minSpan: Float): Float =
        if (axis == null || shift == null || shift == 0f) 0f else axis.normalize(axis.neutral + shift, minSpan)

    fun reset() {
        current = Direction.CENTER
        pending = Direction.CENTER
        lastRawHorizontal = Float.NaN
        lastRawVertical = Float.NaN
        lastNormalizedHorizontal = Float.NaN
        lastNormalizedVertical = Float.NaN
        lastVerticalFromCalibration = Float.NaN
        lastEyesClosed = false
        closedEyes?.reset()
        rest?.reset()
        lastRestNanos = NONE
        resetFilters()
    }

    fun update(f: FaceFeatures): GazeSample {
        if (!f.facePresent) {
            lastRawHorizontal = Float.NaN
            lastRawVertical = Float.NaN
            lastEyesClosed = false
            return unknown(f)
        }
        val h = DirectionSignals.horizontal(f, horizontalSource)
        val v = DirectionSignals.vertical(f, variant)
        lastRawHorizontal = h
        lastRawVertical = v
        val plainClosed = closedEyes == null && DirectionSignals.eyesClosed(f, config.closure, neutralOpenness, neutralBlink)
        lastEyesClosed = plainClosed
        val c = cal ?: return unknown(f)
        var hRaw = c.horizontal.normalize(h - (pose?.shiftHorizontal ?: 0f), minSpanH)
        var vRaw = c.vertical.normalize(v - (pose?.shiftVertical ?: 0f), minSpanV)
        lastNormalizedHorizontal = hRaw
        lastNormalizedVertical = rest?.correct(vRaw) ?: vRaw
        lastVerticalFromCalibration = vRaw
        val closed = closedEyes?.update(f, looksDown = !(vRaw > -config.enter), mayBeDown = !(vRaw > -config.exit))
            ?: plainClosed
        lastEyesClosed = closed
        if (closed) {
            freeze()
            return GazeSample(f.tsNanos, Direction.UNKNOWN, 0f, f.qualityFlags)
        }
        if (hRaw.isNaN() || vRaw.isNaN()) return unknown(f)
        val filterTs = resumeFilterClock(f.tsNanos)
        if (pose != null) { // depois do relógio: uma lacuna longa zera também a pose suavizada
            pose.update(f, filterTs)
            hRaw = c.horizontal.normalize(h - pose.shiftHorizontal, minSpanH)
            vRaw = c.vertical.normalize(v - pose.shiftVertical, minSpanV)
        }
        lastVerticalFromCalibration = vRaw
        if (rest != null) {
            val gap = if (lastRestNanos == NONE) 0L else f.tsNanos - lastRestNanos
            lastRestNanos = f.tsNanos
            if (gap > restForgetNanos) rest.reset()
            val dt = gap.coerceIn(0L, MAX_FRAME_NANOS)
            if (abs(hRaw) < config.enter) rest.update(vRaw, dt)
            vRaw = rest.correct(vRaw)
        }
        val hn: Float
        val vn: Float
        when (config.signalFilter) {
            SignalFilter.NONE -> { hn = hRaw; vn = vRaw }
            SignalFilter.ONE_EURO -> { hn = euroH.filter(hRaw, filterTs); vn = euroV.filter(vRaw, filterTs) }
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
        pose?.reset()
        lastFilteredNanos = NONE
        filterOffsetNanos = 0L
        frozen = false
    }

    /** Olho fechado: mantém filtros, maioria e direção atual; só cancela a troca pendente. */
    private fun freeze() {
        frozen = true
        pending = current
    }

    /**
     * Relógio dos filtros para o quadro em [tsNanos]: depois de uma piscada, desconta o tempo de olho fechado (o filtro
     * vê um Δt de um quadro típico); intervalo acima de [Config.filterFreezeMaxMillis] zera o estado.
     */
    private fun resumeFilterClock(tsNanos: Long): Long {
        if (lastFilteredNanos != NONE) {
            val gap = tsNanos - lastFilteredNanos
            if (gap > freezeMaxNanos) {
                resetFilters()
                current = Direction.CENTER
                pending = Direction.CENTER
            } else if (frozen) {
                if (gap > frameNanos) filterOffsetNanos += gap - frameNanos
            } else if (gap in 1L..MAX_FRAME_NANOS) {
                frameNanos = gap
            }
        }
        frozen = false
        lastFilteredNanos = tsNanos
        return tsNanos - filterOffsetNanos
    }

    private fun unknown(f: FaceFeatures): GazeSample {
        current = Direction.CENTER
        pending = Direction.CENTER
        resetFilters()
        if (!f.facePresent) {
            lastNormalizedHorizontal = Float.NaN
            lastNormalizedVertical = Float.NaN
            lastVerticalFromCalibration = Float.NaN
        }
        return GazeSample(f.tsNanos, Direction.UNKNOWN, 0f, f.qualityFlags)
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        private const val DEFAULT_FRAME_NANOS = 1_000_000_000L / 30
        private const val MAX_FRAME_NANOS = 100_000_000L

        /** Amplitude mínima fixa do eixo vertical da [variant]. */
        fun minSpanVerticalBase(variant: SignalVariant, config: Config = Config()): Float =
            if (variant == SignalVariant.BLENDSHAPES) config.minSpanBlendshapes else config.minSpanIris
    }
}

/** Filtro dos sinais normalizados do [CalibratedDirectionEstimator] (TK-030). */
enum class SignalFilter { NONE, ONE_EURO, EMA }
