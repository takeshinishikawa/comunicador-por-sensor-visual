package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.PI
import kotlin.math.abs

/**
 * Quanto o celular e o rosto podem mudar um em relação ao outro desde uma [NeutralPose]: graus de lado e de altura
 * ([PositionChange]) e fração da distância. **Provisórios**, tirados das gravações do Lab de 27/12/2026 (uma pessoa, retrato); mudou
 * um, refaça a tabela de `tools/replay/AGENTS.md`.
 */
data class PositionLimits(val sideDegrees: Float, val heightDegrees: Float, val distance: Float) {
    init {
        require(sideDegrees > 0f && heightDegrees > 0f && distance > 0f) { "limites inválidos" }
    }

    companion object {
        /** Além disto o centro calibrado já pode ser lido como um lado. */
        val LEAVE = PositionLimits(5f, 8f, 0.20f)

        /** De volta ao lugar: mais apertado que [LEAVE], para não ficar indo e vindo na borda. */
        val BACK = PositionLimits(3.5f, 6f, 0.15f)

        /** Até aqui refazer só o centro resolve; além, a forma da calibração também muda. */
        val RECENTER = PositionLimits(22f, 15f, 0.25f)
    }
}

/**
 * Mudança de posição entre um quadro e uma referência, em **`H − K`**: o ângulo da cabeça em relação à direção da câmera vista do
 * olho. Celular que desliza e cabeça que vira mudam a imagem do olho do mesmo jeito e contam igual; celular inclinado no próprio
 * lugar muda `H` e `K` juntos e não conta. Não vê a inclinação para o ombro (roll).
 */
object PositionChange {
    private const val DEGREES = (180.0 / PI).toFloat()

    fun hasPose(f: FaceFeatures): Boolean = PhonePose.hasPose(f)

    /** Graus de lado, com sinal; > 0 = o celular foi para a esquerda de quem olha, ou a cabeça virou para a direita. `NaN` sem pose. */
    fun sideDegrees(f: FaceFeatures, from: NeutralPose): Float =
        (PoseCompensation.headFromCamera(f.headYaw, f.faceX) - PoseCompensation.headFromCamera(from.headYaw, from.faceX)) * DEGREES

    /** Graus de altura, com sinal; > 0 = o celular desceu, ou o queixo subiu. `NaN` sem pose. */
    fun heightDegrees(f: FaceFeatures, from: NeutralPose): Float =
        (PoseCompensation.headFromCamera(f.headPitch, f.faceY) - PoseCompensation.headFromCamera(from.headPitch, from.faceY)) * DEGREES

    /** Fração da distância; > 0 = mais longe. `NaN` sem pose. */
    fun distance(f: FaceFeatures, from: NeutralPose): Float = f.headZ / from.headZ - 1f

    /** Dentro de [limits] nos três? Quadro ou referência sem pose nunca está. */
    fun isWithin(limits: PositionLimits, f: FaceFeatures, from: NeutralPose): Boolean =
        hasPose(f) && from.isUsable && abs(sideDegrees(f, from)) <= limits.sideDegrees &&
            abs(heightDegrees(f, from)) <= limits.heightDegrees && abs(distance(f, from)) <= limits.distance
}

/** O que vale dizer sobre como o celular está posto; só orienta, nunca impede. Ângulos absolutos, em graus, medianas de quem chama. */
enum class PhoneAdvice(val text: String) {
    LOW("O celular está baixo ou inclinado. Se der, ponha na altura dos olhos, reto."),
    HIGH("O celular está alto. Se der, abaixe até a altura dos olhos."),
    ASIDE("O celular está de lado. Se der, ponha de frente para o rosto."),
    CROOKED("O celular está torto. Se der, endireite."),
    ;

    companion object {
        /** Provisório: nas gravações de 27/12 o suporte na mesa deu 20 a 24° de altura; falta a medida na altura dos olhos. */
        const val LIMIT_DEGREES: Float = 15f

        /** O pior dos três, ou `null` se está bom ou não se sabe. */
        fun of(headYaw: Float, headPitch: Float, headRoll: Float): PhoneAdvice? {
            val yaw = abs(headYaw)
            val pitch = abs(headPitch)
            val roll = abs(headRoll)
            val worst = maxOf(if (yaw.isNaN()) 0f else yaw, if (pitch.isNaN()) 0f else pitch, if (roll.isNaN()) 0f else roll)
            return when {
                worst <= LIMIT_DEGREES -> null
                worst == pitch -> if (headPitch > 0f) LOW else HIGH
                worst == yaw -> ASIDE
                else -> CROOKED
            }
        }
    }
}
