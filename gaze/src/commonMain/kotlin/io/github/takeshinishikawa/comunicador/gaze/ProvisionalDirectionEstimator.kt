package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import kotlin.math.abs

/**
 * **PROVISÓRIO (só para o esqueleto andante do L03; substituído no L04 por estimador calibrado com filtros).**
 * Direção do olhar SEM calibração: limiar + histerese sobre [FaceFeatures]. Mantenha a cabeça parada e de frente.
 *
 * Sinais (escolhidos pelo que não depende de convenção de lado):
 * - Horizontal ([lastHorizontal]): média de `irisLeftX`/`irisRightX` (anatômica no extrator; > 0 = direita do
 *   usuário). Os blendshapes `eyeLookIn/Out` não entram porque o lado "Left/Right" deles não foi conferido no aparelho.
 * - Vertical ([lastVertical]): com blendshapes, `(eyeLookUp L+R − eyeLookDown L+R) / 2` (simétrico, sem lado); sem
 *   blendshapes, média de `irisLeftY`/`irisRightY` com limiares próprios. > 0 = para cima.
 *
 * Histerese: entra numa direção quando o sinal normalizado pelo limiar de entrada passa de 1 (vence o eixo de maior
 * módulo); fica nela enquanto o sinal do mesmo eixo e sinal ficar acima do limiar de saída. Olhos fechados ou sem rosto
 * → [Direction.UNKNOWN] e volta ao centro. Uma thread por vez; sem alocação além do [GazeSample] devolvido.
 */
class ProvisionalDirectionEstimator(private val config: Config = Config()) {
    /** Limiares (sem calibração; valores de partida para o laboratório). */
    data class Config(
        val horizontalEnter: Float = 0.08f,
        val horizontalExit: Float = 0.05f,
        val verticalEnter: Float = 0.25f,
        val verticalExit: Float = 0.15f,
        val verticalIrisEnter: Float = 0.06f,
        val verticalIrisExit: Float = 0.04f,
        /** Abertura (altura/largura) abaixo da qual o olho conta como fechado. */
        val closedOpenness: Float = 0.10f,
        /** `eyeBlink` acima do qual o olho conta como fechado. */
        val closedBlink: Float = 0.55f,
    ) {
        init {
            require(horizontalExit in 0f..horizontalEnter) { "horizontalExit deve ficar entre 0 e horizontalEnter" }
            require(verticalExit in 0f..verticalEnter) { "verticalExit deve ficar entre 0 e verticalEnter" }
            require(verticalIrisExit in 0f..verticalIrisEnter) { "verticalIrisExit deve ficar entre 0 e verticalIrisEnter" }
        }
    }

    private var current: Direction = Direction.CENTER

    /** Último sinal horizontal usado (`NaN` se indisponível); para exibir no laboratório. */
    var lastHorizontal: Float = Float.NaN
        private set

    /** Último sinal vertical usado (`NaN` se indisponível); para exibir no laboratório. */
    var lastVertical: Float = Float.NaN
        private set

    fun reset() {
        current = Direction.CENTER
        lastHorizontal = Float.NaN
        lastVertical = Float.NaN
    }

    fun update(f: FaceFeatures): GazeSample {
        if (!f.facePresent) return unknown(f)
        val h = mean(f.irisLeftX, f.irisRightX)
        val useBlend = f.hasBlendshapes && !f.eyeLookUpLeft.isNaN() && !f.eyeLookDownLeft.isNaN() &&
            !f.eyeLookUpRight.isNaN() && !f.eyeLookDownRight.isNaN()
        val v = if (useBlend) {
            ((f.eyeLookUpLeft + f.eyeLookUpRight) - (f.eyeLookDownLeft + f.eyeLookDownRight)) / 2f
        } else {
            mean(f.irisLeftY, f.irisRightY)
        }
        lastHorizontal = h
        lastVertical = v
        if (eyesClosed(f)) return unknown(f)
        if (h.isNaN() && v.isNaN()) return unknown(f)

        val vEnter = if (useBlend) config.verticalEnter else config.verticalIrisEnter
        val vExit = if (useBlend) config.verticalExit else config.verticalIrisExit
        val hn = if (h.isNaN()) 0f else h / config.horizontalEnter
        val vn = if (v.isNaN()) 0f else v / vEnter

        // Fica na direção atual enquanto o eixo dela segue acima do limiar de saída, no mesmo sentido.
        val hold = when (current) {
            Direction.RIGHT -> !h.isNaN() && h >= config.horizontalExit
            Direction.LEFT -> !h.isNaN() && h <= -config.horizontalExit
            Direction.UP -> !v.isNaN() && v >= vExit
            Direction.DOWN -> !v.isNaN() && v <= -vExit
            else -> false
        }
        if (!hold) {
            current = when {
                abs(hn) >= abs(vn) && abs(hn) >= 1f -> if (hn > 0f) Direction.RIGHT else Direction.LEFT
                abs(vn) > abs(hn) && abs(vn) >= 1f -> if (vn > 0f) Direction.UP else Direction.DOWN
                else -> Direction.CENTER
            }
        }
        val magnitude = maxOf(abs(hn), abs(vn))
        val confidence = if (current == Direction.CENTER) {
            (1f - magnitude).coerceIn(0f, 1f)
        } else {
            (magnitude / 2f).coerceIn(0f, 1f)
        }
        return GazeSample(f.tsNanos, current, confidence, f.qualityFlags)
    }

    private fun eyesClosed(f: FaceFeatures): Boolean {
        val byBlink = f.hasBlendshapes && f.eyeBlinkLeft > config.closedBlink && f.eyeBlinkRight > config.closedBlink
        val byOpen = f.openLeft < config.closedOpenness && f.openRight < config.closedOpenness
        return byBlink || byOpen
    }

    private fun unknown(f: FaceFeatures): GazeSample {
        current = Direction.CENTER
        return GazeSample(f.tsNanos, Direction.UNKNOWN, 0f, f.qualityFlags)
    }

    private fun mean(a: Float, b: Float): Float = when {
        a.isNaN() && b.isNaN() -> Float.NaN
        a.isNaN() -> b
        b.isNaN() -> a
        else -> (a + b) / 2f
    }
}
