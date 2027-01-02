package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs

/** O que falta arrumar antes de calibrar, na ordem em que se diz: uma coisa por vez. */
enum class Placement(val text: String) {
    WAITING("Ponha o celular de frente para o rosto, a 35 a 50 cm."),
    DARK("Está escuro. Acenda uma luz de frente para o rosto."),
    NO_FACE("Não vejo o rosto. Ponha o celular de frente para a pessoa."),
    FAR("Longe demais. Aproxime o celular do rosto."),
    NEAR("Perto demais. Afaste o celular do rosto."),
    OFF_CENTER("Ponha o celular na frente do rosto."),
    LOW(PhoneAdvice.LOW.text),
    HIGH(PhoneAdvice.HIGH.text),
    ASIDE(PhoneAdvice.ASIDE.text),
    CROOKED(PhoneAdvice.CROOKED.text),
    GOOD("Posição boa."),
}

/**
 * Como o celular está posto, **antes** de haver calibração (TK-181): só orienta, nunca impede. Lê de [FaceFeatures] apenas se há rosto, a
 * distância, o lugar na imagem e o ângulo; o ângulo passa por [PhoneAdvice], a mesma regra que a calibração usa para reclamar.
 *
 * A orientação não pisca: cada limite tem folga para sair, e só troca com [HOLD_MILLIS] contra a atual, descontado o tempo a favor dela:
 * o tremor na beira do limite não a segura nem a derruba.
 * Os números são **provisórios**: a distância é estimada e ninguém a conferiu com régua. Só em RAM; uma thread por vez.
 */
class PhonePlacement {
    var current: Placement = Placement.WAITING
        private set

    /** Para onde levar o **celular**, de quem olha; só em [Placement.OFF_CENTER]. */
    var arrow: PhoneSide? = null
        private set

    /** O rosto na tela espelhada, suavizado; `null` sem rosto. */
    val outline: FaceOval? get() = if (seesFace) FaceOval.of(x, y, z) else null

    private var seesFace = false
    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var yaw = 0f
    private var pitch = 0f
    private var roll = 0f
    private var lastFrameAt = NEVER

    /** Há quanto tempo os quadros discordam de [current]. */
    private var against = 0L

    /** @param lux a luz que chega ao celular; `NaN` = não se sabe, e aí não se fala de luz. */
    fun onFrame(f: FaceFeatures, lux: Float, nowNanos: Long) {
        onTick(nowNanos)
        val dt = if (lastFrameAt == NEVER) 0L else nowNanos - lastFrameAt
        follow(f, dt.toFloat())
        lastFrameAt = nowNanos
        val now = judge(lux)
        against = if (now == current) (against - dt).coerceAtLeast(0L) else against + dt
        if (against >= HOLD_MILLIS * NANOS_PER_MILLI) {
            current = now
            against = 0L
        }
        arrow = if (current == Placement.OFF_CENTER) side() else null
    }

    /** Câmera que parou de mandar quadros não deixa orientação velha. */
    fun onTick(nowNanos: Long) {
        if (lastFrameAt != NEVER && nowNanos - lastFrameAt >= STALE_MILLIS * NANOS_PER_MILLI) reset()
    }

    fun reset() {
        current = Placement.WAITING
        arrow = null
        seesFace = false
        lastFrameAt = NEVER
        against = 0L
    }

    private fun follow(f: FaceFeatures, dt: Float) {
        if (!PhonePose.hasPose(f)) { // sem a posição do rosto a calibração também falha
            seesFace = false
            return
        }
        // Rosto que chega ou volta começa onde está.
        val share = if (seesFace) dt / (SMOOTHING_NANOS + dt) else 1f
        x = near(x, f.faceX, share)
        y = near(y, f.faceY, share)
        z = near(z, f.headZ, share)
        yaw = near(yaw, f.headYaw, share)
        pitch = near(pitch, f.headPitch, share)
        roll = near(roll, f.headRoll, share)
        seesFace = true
    }

    /** O tombo pode faltar num quadro e voltar no outro. */
    private fun near(from: Float, to: Float, share: Float) = if (from.isNaN() || share == 1f) to else from + share * (to - from)

    private fun judge(lux: Float): Placement {
        val dark = lux < if (current == Placement.DARK) LIGHT_LUX else DARK_LUX // NaN nunca é
        if (!seesFace) return if (dark) Placement.DARK else Placement.NO_FACE
        val away = maxOf(abs(x), abs(y))
        return when {
            z > if (current == Placement.FAR) FAR_BACK_CM else FAR_CM -> Placement.FAR
            z < if (current == Placement.NEAR) NEAR_BACK_CM else NEAR_CM -> Placement.NEAR
            away > if (current == Placement.OFF_CENTER) CENTER_BACK else CENTER -> Placement.OFF_CENTER
            else -> angle() ?: if (dark) Placement.DARK else Placement.GOOD
        }
    }

    /** Entra no limite da calibração e, já avisando, só sai bem abaixo dele: nunca mais frouxo que ela. */
    private fun angle(): Placement? {
        val warning = current in ANGLES
        val strict = if (warning) PhoneAdvice.LIMIT_DEGREES / ANGLE_BACK_DEGREES else 1f
        return when (PhoneAdvice.of(yaw * strict, pitch * strict, roll * strict)) {
            PhoneAdvice.LOW -> Placement.LOW
            PhoneAdvice.HIGH -> Placement.HIGH
            PhoneAdvice.ASIDE -> Placement.ASIDE
            PhoneAdvice.CROOKED -> Placement.CROOKED
            null -> null
        }
    }

    /** O celular vai para o lado em que o rosto aparece. Perto da diagonal, a seta fica no eixo em que já está. */
    private fun side(): PhoneSide? {
        if (!seesFace || maxOf(abs(x), abs(y)) <= CENTER_BACK) return arrow
        val stay = when (arrow) {
            null -> 0f
            PhoneSide.LEFT, PhoneSide.RIGHT -> AXIS_SLACK
            PhoneSide.UP, PhoneSide.DOWN -> -AXIS_SLACK
        }
        return if (abs(x) + stay >= abs(y)) (if (x > 0f) PhoneSide.RIGHT else PhoneSide.LEFT) else if (y > 0f) PhoneSide.UP else PhoneSide.DOWN
    }

    companion object {
        /** Onde o rosto deve aparecer: no meio, entre 35 e 50 cm. */
        val MOLD: FaceOval = FaceOval.of(0f, 0f, 42f)

        // 55 e 30, e não 50 e 35: mesmo lendo 20% a menos, a 70 cm ainda pede para aproximar.
        const val FAR_CM = 55f
        const val FAR_BACK_CM = 52f
        const val NEAR_CM = 30f
        const val NEAR_BACK_CM = 32f

        /** Em unidades de `faceX`/`faceY`: daí em diante o rosto está mais perto da borda que do meio. */
        const val CENTER = 0.25f
        const val CENTER_BACK = 0.20f
        const val ANGLE_BACK_DEGREES = 13f
        const val DARK_LUX = 50f
        const val LIGHT_LUX = 70f
        const val HOLD_MILLIS = 500L
        const val STALE_MILLIS = 1_000L

        private const val AXIS_SLACK = 0.05f
        private const val SMOOTHING_NANOS = 150_000_000f
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val NEVER = Long.MIN_VALUE
        private val ANGLES = setOf(Placement.LOW, Placement.HIGH, Placement.ASIDE, Placement.CROOKED)
    }
}
