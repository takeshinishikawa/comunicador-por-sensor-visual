package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs

/** O que falta fazer com o **celular** (nunca com a cabeça); lados de quem olha para a tela. */
enum class PhoneCue { RIGHT, LEFT, UP, DOWN, CLOSER, FARTHER, DO_NOT_TURN }

/** Para onde o celular desliza, de quem olha. */
enum class PhoneSide { RIGHT, LEFT, UP, DOWN }

/**
 * Onde o rosto está visto do celular, nas unidades e sinais de [FaceFeatures]. [headRoll] `NaN` = desconhecido (a calibração
 * não o guarda). Só em RAM.
 */
data class PhonePose(
    val faceX: Float,
    val faceY: Float,
    val distanceCm: Float,
    val headYaw: Float,
    val headPitch: Float,
    val headRoll: Float = Float.NaN,
) {
    init {
        require((faceX + faceY + distanceCm + headYaw + headPitch).isFinite() && distanceCm > 0f) { "pose inválida" }
    }

    companion object {
        /** `null` sem rosto ou com pose não finita. */
        fun of(f: FaceFeatures): PhonePose? =
            if (hasPose(f)) PhonePose(f.faceX, f.faceY, f.headZ, f.headYaw, f.headPitch, f.headRoll) else null

        /** A pose da calibração, sem roll; `null` se ela não serve ([NeutralPose.isUsable]). */
        fun of(calibration: NeutralPose?): PhonePose? =
            calibration?.takeIf { it.isUsable }?.let { PhonePose(it.faceX, it.faceY, it.headZ, it.headYaw, it.headPitch) }

        internal fun hasPose(f: FaceFeatures): Boolean =
            f.facePresent && (f.headYaw + f.headPitch + f.headZ + f.faceX + f.faceY).isFinite() && f.headZ > 0f
    }
}

/** Folgas em torno do alvo: posição em unidades de `faceX`/`faceY`, distância em fração da pedida, giro em graus. */
internal class GuideTolerance(
    val faceX: Float,
    val faceY: Float,
    val distance: Float,
    /** Giro no sentido de quem gira em vez de deslizar (só existe com deslocamento pedido). */
    val turnInstead: Float,
    /** Giro em qualquer eixo e sentido. */
    val turn: Float,
    /** Tombo; só conferido com o roll do alvo conhecido. */
    val roll: Float,
)

/** Todos os números do guia. "Encaixe" = chegou; "medida" = folga maior, para o tremor não jogar fora quem já encaixou. */
internal object GuideLimits {
    /** ~11 cm a 40 cm: meio palmo. */
    const val STAND_SHIFT = 0.224f

    /** Além disto o rosto não cabe inteiro na imagem. */
    const val MAX_FACE_X = 0.33f
    const val MAX_FACE_Y = 0.42f

    /** Suavização do contorno desenhado; as decisões usam o quadro como veio. */
    const val OUTLINE_SMOOTHING_NANOS = 80_000_000f

    val MIDDLE_FIT = GuideTolerance(0.08f, 0.08f, 0.20f, turnInstead = 15f, turn = 15f, roll = 12f)
    val MIDDLE_HOLD = GuideTolerance(0.10f, 0.10f, 0.25f, turnInstead = 17f, turn = 17f, roll = 14f)
    val STAND_FIT = GuideTolerance(0.06f, 0.12f, 0.20f, turnInstead = 6f, turn = 12f, roll = 12f)
    val STAND_HOLD = GuideTolerance(0.09f, 0.15f, 0.25f, turnInstead = 8f, turn = 14f, roll = 14f)
}

/**
 * Onde o rosto tem de aparecer: o molde ([faceX], [faceY], [distanceCm]), nunca além de |x| ≤ 0,33 e |y| ≤ 0,42.
 *
 * Perto desse limite o deslocamento pedido encolhe, e girar em vez de deslizar já pode caber nas folgas: quem mede confere depois se
 * `H − K` mudou ([HeadChange]).
 */
class GuideTarget private constructor(
    internal val reference: PhonePose,
    /** Quanto o celular vai para a direita de quem olha, em unidades de `faceX`. */
    internal val shift: Float,
    internal val fit: GuideTolerance,
    internal val hold: GuideTolerance,
) {
    // Celular para a direita: o rosto vai para a esquerda na imagem.
    val faceX: Float = (reference.faceX - shift).coerceIn(-GuideLimits.MAX_FACE_X, GuideLimits.MAX_FACE_X)
    val faceY: Float = reference.faceY.coerceIn(-GuideLimits.MAX_FACE_Y, GuideLimits.MAX_FACE_Y)
    val distanceCm: Float get() = reference.distanceCm

    companion object {
        /** De volta à posição de [calibration], com inclinação livre até 15°. */
        fun middle(calibration: PhonePose) = GuideTarget(calibration, 0f, GuideLimits.MIDDLE_FIT, GuideLimits.MIDDLE_HOLD)

        /** Meio palmo à direita de onde estava em [calibration]. */
        fun stand(calibration: PhonePose) =
            GuideTarget(calibration, GuideLimits.STAND_SHIFT, GuideLimits.STAND_FIT, GuideLimits.STAND_HOLD)
    }
}

/**
 * Guia quem leva o celular até [target] (TK-231): a cada quadro, quanto falta e para onde o **celular** anda, com a cabeça
 * parada. Só a conta: tempo parado, limites, falas, bipe e desenho são de quem usa. Um objeto por alvo.
 *
 * **Girar não é deslizar:** os dois movem o rosto na imagem, mas girar muda junto o ângulo da cabeça (`H − K` não muda). Celular
 * girado em vez de levado para a direita faz o yaw **subir** enquanto `faceX` cai.
 *
 * Sem alocação por quadro; uma thread por vez.
 */
class PhoneGuide(val target: GuideTarget) {
    /** Contorno do rosto para desenhar, levemente suavizado; `NaN` sem rosto. */
    var outlineX: Float = Float.NaN
        private set
    var outlineY: Float = Float.NaN
        private set
    var outlineDistanceCm: Float = Float.NaN
        private set

    /** `false` sem rosto ou com pose não finita: nada encaixa e não há orientação. */
    var seesFace: Boolean = false
        private set

    /** A maior falta em relação à folga do encaixe, com distância e giro: ≤ 1 = encaixou; infinito sem rosto. */
    var error: Float = Float.POSITIVE_INFINITY
        private set

    /** Chegou ao alvo neste quadro. */
    val fits: Boolean get() = error <= 1f

    /** Ainda serve para medir: folga maior que a do encaixe. */
    var holds: Boolean = false
        private set

    /** Girou ou tombou o celular além da folga do encaixe. */
    var turned: Boolean = false
        private set

    /** A maior falta, ou [PhoneCue.DO_NOT_TURN], que vem antes de todas; `null` encaixado ou sem rosto. */
    var cue: PhoneCue? = null
        private set

    private var lastNanos = 0L

    fun update(f: FaceFeatures) {
        val rollKnown = target.reference.headRoll.isFinite()
        if (!PhonePose.hasPose(f) || (rollKnown && !f.headRoll.isFinite())) {
            seesFace = false
            outlineX = Float.NaN
            outlineY = Float.NaN
            outlineDistanceCm = Float.NaN
            error = Float.POSITIVE_INFINITY
            holds = false
            turned = false
            cue = null
            return
        }
        draw(f)
        val fit = target.fit
        val x = (f.faceX - target.faceX) / fit.faceX
        val y = (f.faceY - target.faceY) / fit.faceY
        val z = (f.headZ / target.distanceCm - 1f) / fit.distance
        val turn = turnError(f, fit)
        error = maxOf(placeError(f, fit), turn)
        holds = maxOf(placeError(f, target.hold), turnError(f, target.hold)) <= 1f
        turned = turn > 1f
        cue = when {
            turned -> PhoneCue.DO_NOT_TURN
            fits -> null
            abs(z) >= abs(x) && abs(z) >= abs(y) -> if (z > 0f) PhoneCue.CLOSER else PhoneCue.FARTHER
            abs(x) >= abs(y) -> if (x > 0f) PhoneCue.RIGHT else PhoneCue.LEFT
            else -> if (y > 0f) PhoneCue.UP else PhoneCue.DOWN
        }
    }

    private fun placeError(f: FaceFeatures, t: GuideTolerance): Float = maxOf(
        abs(f.faceX - target.faceX) / t.faceX, abs(f.faceY - target.faceY) / t.faceY, abs(f.headZ / target.distanceCm - 1f) / t.distance,
    )

    private fun turnError(f: FaceFeatures, t: GuideTolerance): Float {
        val r = target.reference
        val yaw = f.headYaw - r.headYaw
        val pitch = f.headPitch - r.headPitch
        val instead = if (target.shift > 0f) yaw else 0f
        val roll = if (r.headRoll.isFinite()) abs(f.headRoll - r.headRoll) / t.roll else 0f
        return maxOf(maxOf(abs(yaw), abs(pitch)) / t.turn, instead / t.turnInstead, roll)
    }

    private fun draw(f: FaceFeatures) {
        val dt = (f.tsNanos - lastNanos).coerceAtLeast(0L).toFloat()
        val alpha = dt / (GuideLimits.OUTLINE_SMOOTHING_NANOS + dt)
        if (!seesFace) { // começa ou recomeça onde o rosto está
            outlineX = f.faceX
            outlineY = f.faceY
            outlineDistanceCm = f.headZ
        }
        outlineX += alpha * (f.faceX - outlineX)
        outlineY += alpha * (f.faceY - outlineY)
        outlineDistanceCm += alpha * (f.headZ - outlineDistanceCm)
        seesFace = true
        lastNanos = f.tsNanos
    }
}
