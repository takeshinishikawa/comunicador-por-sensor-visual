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
 *   eixo, no mesmo sentido, seguir ≥ [Config.exit].
 * - Uma direção nova (inclusive voltar ao centro) só vale depois de proposta sem interrupção por
 *   [Config.minDwellMillis] (pelos `tsNanos` dos quadros): oscilação quadro a quadro não troca a saída.
 * - Sem rosto, olhos fechados ou sinal indisponível (variante [SignalVariant.BLENDSHAPES] sem blendshapes) →
 *   [Direction.UNKNOWN] e o estado volta ao centro.
 * - Sem calibração da variante → sempre [Direction.UNKNOWN] (sinais brutos continuam em [lastRawHorizontal] e
 *   [lastRawVertical]).
 *
 * Fora deste recorte: filtros One Euro/EMA (TK-030), compensação de pose, modos 2/3 e só vertical, goldens (TK-032).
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
        /** Amplitude mínima (neutro → extremo) para um lado do eixo valer, por tipo de sinal. */
        val minSpanIris: Float = 0.005f,
        val minSpanBlendshapes: Float = 0.03f,
        /** Abertura (altura/largura) abaixo da qual o olho conta como fechado. */
        val closedOpenness: Float = 0.10f,
        /** `eyeBlink` acima do qual o olho conta como fechado. */
        val closedBlink: Float = 0.55f,
    ) {
        init {
            require(enter > 0f && exit in 0f..enter) { "exit deve ficar entre 0 e enter (> 0)" }
            require(minDwellMillis >= 0) { "minDwellMillis negativo" }
            require(minSpanIris > 0f && minSpanBlendshapes > 0f) { "amplitude mínima deve ser > 0" }
        }
    }

    private val cal: VariantCalibration? = calibration?.forVariant(variant)
    private val minSpanH = config.minSpanIris
    private val minSpanV = if (variant == SignalVariant.BLENDSHAPES) config.minSpanBlendshapes else config.minSpanIris
    private val dwellNanos = config.minDwellMillis * 1_000_000L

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
    }

    fun update(f: FaceFeatures): GazeSample {
        if (!f.facePresent) {
            lastRawHorizontal = Float.NaN
            lastRawVertical = Float.NaN
            return unknown(f)
        }
        val h = DirectionSignals.horizontal(f)
        val v = DirectionSignals.vertical(f, variant)
        lastRawHorizontal = h
        lastRawVertical = v
        val c = cal ?: return unknown(f)
        val hn = c.horizontal.normalize(h, minSpanH)
        val vn = c.vertical.normalize(v, minSpanV)
        lastNormalizedHorizontal = hn
        lastNormalizedVertical = vn
        if (DirectionSignals.eyesClosed(f, config.closedOpenness, config.closedBlink)) return unknown(f)
        if (hn.isNaN() || vn.isNaN()) return unknown(f)

        val hold = when (current) {
            Direction.RIGHT -> hn >= config.exit
            Direction.LEFT -> hn <= -config.exit
            Direction.UP -> vn >= config.exit
            Direction.DOWN -> vn <= -config.exit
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
        return GazeSample(f.tsNanos, current, confidence, f.qualityFlags)
    }

    private fun unknown(f: FaceFeatures): GazeSample {
        current = Direction.CENTER
        pending = Direction.CENTER
        if (!f.facePresent) {
            lastNormalizedHorizontal = Float.NaN
            lastNormalizedVertical = Float.NaN
        }
        return GazeSample(f.tsNanos, Direction.UNKNOWN, 0f, f.qualityFlags)
    }
}
