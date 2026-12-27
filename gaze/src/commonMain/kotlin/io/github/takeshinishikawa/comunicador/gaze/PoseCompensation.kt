package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan

/**
 * Pose da cabeça durante o alvo do centro da calibração (medianas): **só estes cinco números**, nas unidades e sinais de
 * [FaceFeatures]. É a referência da [PoseCompensation]; nunca pontos do rosto, quadros ou séries.
 */
data class NeutralPose(
    val headYaw: Float,
    val headPitch: Float,
    val headZ: Float,
    val faceX: Float,
    val faceY: Float,
) {
    /** `true` se os cinco números existem e a distância é positiva; senão a compensação fica inativa. */
    val isUsable: Boolean
        get() = headYaw.isFinite() && headPitch.isFinite() && headZ.isFinite() && headZ > 0f && faceX.isFinite() && faceY.isFinite()
}

/**
 * Parâmetros da [PoseCompensation] (TK-222). Ganhos de propósito conservadores: corrigir de menos ainda ajuda, corrigir
 * mais que o dobro piora. Origem dos números em `docs/f0/gaze_notas.md`.
 */
data class PoseCompensationParams(
    /**
     * Posição do centro da tela em relação à câmera, em cm, vista pelo usuário (direita e cima > 0). Depende do tamanho
     * físico da tela e da rotação ([forScreen]). `0` = desconhecida: a mudança de distância deixa de entrar na conta.
     */
    val screenCenterRightCm: Float = 0f,
    val screenCenterUpCm: Float = 0f,
    /** Íris normalizada por radiano de olhar: (centro de rotação → íris) / largura do olho, ~1,0 / 2,7 cm. */
    val irisGazeGain: Float = 0.35f,
    /** Íris normalizada por radiano de cabeça: (centro de rotação → plano dos cantos do olho) / largura do olho. */
    val irisHeadGain: Float = 0.20f,
    /** Faixa plausível do ângulo entre o centro e um extremo da calibração, e o valor sem íris utilizável no eixo. */
    val minExtremeDegrees: Float = 12f,
    val maxExtremeDegrees: Float = 25f,
    val defaultExtremeDegrees: Float = 18f,
    /** Constante de tempo da suavização. Mais curta deixa passar o tremor da pose; mais longa atrasa a correção no movimento. */
    val smoothingMillis: Long = 150L,
    /** Correção máxima, em frações da amplitude calibrada do eixo (1 = um extremo inteiro). */
    val maxShift: Float = 1.25f,
    /**
     * Zona morta, também em frações da amplitude: deslocamento menor que isto é tratado como tremor da pose (cabeça parada
     * não muda de leitura), e o que passa entra descontado dela, sem degrau.
     */
    val deadZone: Float = 0.1f,
) {
    init {
        require(screenCenterRightCm.isFinite() && screenCenterUpCm.isFinite()) { "centro da tela inválido" }
        require(irisGazeGain > 0f && irisHeadGain >= 0f) { "ganho da íris inválido" }
        require(minExtremeDegrees > 0f && defaultExtremeDegrees in minExtremeDegrees..maxExtremeDegrees) { "ângulo do extremo inválido" }
        require(smoothingMillis >= 0 && maxShift >= 0f && deadZone >= 0f) { "suavização, limite ou zona morta negativos" }
    }

    companion object {
        /**
         * Com o centro da tela calculado para um celular de [portraitHeightCm] de altura (lado maior), câmera frontal no
         * meio da borda de cima e a tela na [rotation] do Android (graus): 90° = topo do aparelho à esquerda do usuário.
         * Altura desconhecida (não finita ou ≤ 0) → centro em zero.
         */
        fun forScreen(portraitHeightCm: Float, rotation: Int): PoseCompensationParams {
            val half = if (portraitHeightCm.isFinite() && portraitHeightCm > 0f) portraitHeightCm / 2f else 0f
            return when (rotation) {
                0 -> PoseCompensationParams(screenCenterUpCm = -half)
                90 -> PoseCompensationParams(screenCenterRightCm = half)
                180 -> PoseCompensationParams(screenCenterUpCm = half)
                270 -> PoseCompensationParams(screenCenterRightCm = -half)
                else -> PoseCompensationParams()
            }
        }
    }
}

/**
 * Quanto o neutro calibrado se deslocou, em unidades do **sinal bruto** de cada eixo, porque a cabeça ou o celular mudaram
 * de lugar desde a calibração. O [CalibratedDirectionEstimator] subtrai [shiftHorizontal]/[shiftVertical] do sinal.
 *
 * Por eixo, em ângulos no referencial da câmera: `K` = direção da câmera vista do olho (posição do rosto na imagem), `G` =
 * direção do centro da tela (K mais a distância câmera–centro sobre [FaceFeatures.headZ]), `H` = ângulo da cabeça.
 * - `eyeLook*` segue o olho na órbita: `ganho × Δ(G − H)`, com o ganho tirado da amplitude calibrada e do ângulo estimado
 *   do extremo.
 * - A íris medida entre os cantos **na imagem** é vista ao longo de `K`, não do eixo da câmera:
 *   `irisGazeGain × Δ(G − K) − irisHeadGain × Δ(H − K)`. Celular deslizado de lado age nela como cabeça virada.
 *
 * Celular inclinado no lugar muda `H`, `K` e `G` juntos: nada a corrigir. Não trata a inclinação para o ombro (roll).
 * A saída é suavizada por tempo e tem zona morta; quadro sem pose mantém a última. Sem alocação; uma thread por vez.
 */
internal class PoseCompensation(
    calibration: DirectionCalibration,
    variant: SignalVariant,
    config: CalibratedDirectionEstimator.Config,
) {
    private val params = config.poseParams
    private val neutral: NeutralPose? = calibration.neutralPose?.takeIf { it.isUsable }
    private val horizontal: Axis?
    private val vertical: Axis?
    private val tauNanos = params.smoothingMillis * 1_000_000f
    private var lastNanos = NONE

    /** Deslocamento do neutro a descontar, em unidades do sinal bruto: suavizado e fora da zona morta; `0` sem pose. */
    val shiftHorizontal: Float get() = horizontal?.applied(smoothHorizontal) ?: 0f
    val shiftVertical: Float get() = vertical?.applied(smoothVertical) ?: 0f
    private var smoothHorizontal = 0f
    private var smoothVertical = 0f

    init {
        val cal = calibration.forVariant(variant)
        val iris = calibration.irisOnly
        if (neutral == null || cal == null) {
            horizontal = null
            vertical = null
        } else {
            horizontal = Axis(
                cal.horizontal, DirectionCalibration.minSpanBase(cal.horizontalSource, config), iris.horizontal, config,
                isIris = cal.horizontalSource == HorizontalSource.IRIS, centerCm = params.screenCenterRightCm,
                headDegrees = neutral.headYaw, z = neutral.headZ, face = neutral.faceX,
            )
            vertical = Axis(
                cal.vertical, CalibratedDirectionEstimator.minSpanVerticalBase(variant, config), iris.vertical, config,
                isIris = variant == SignalVariant.IRIS_ONLY, centerCm = params.screenCenterUpCm,
                headDegrees = neutral.headPitch, z = neutral.headZ, face = neutral.faceY,
            )
        }
    }

    fun reset() {
        lastNanos = NONE
        smoothHorizontal = 0f
        smoothVertical = 0f
    }

    /** Quadro de olho aberto em [tsNanos] (relógio dos filtros: o tempo de olho fechado já foi descontado). */
    fun update(f: FaceFeatures, tsNanos: Long) {
        val h = horizontal ?: return
        val v = vertical ?: return
        if (!(f.headYaw.isFinite() && f.headPitch.isFinite() && f.headZ.isFinite() && f.headZ > 0f && f.faceX.isFinite() && f.faceY.isFinite())) return
        val targetH = h.shift(f.headYaw, f.headZ, f.faceX)
        val targetV = v.shift(f.headPitch, f.headZ, f.faceY)
        if (lastNanos == NONE || tauNanos == 0f) {
            smoothHorizontal = targetH
            smoothVertical = targetV
        } else {
            val dt = (tsNanos - lastNanos).coerceAtLeast(0L).toFloat()
            val alpha = dt / (tauNanos + dt)
            smoothHorizontal += alpha * (targetH - smoothHorizontal)
            smoothVertical += alpha * (targetV - smoothVertical)
        }
        lastNanos = tsNanos
    }

    /** Um eixo (horizontal ou vertical) de uma variante. */
    private inner class Axis(
        axis: AxisCalibration,
        minSpanBase: Float,
        irisAxis: AxisCalibration,
        config: CalibratedDirectionEstimator.Config,
        isIris: Boolean,
        private val centerCm: Float,
        headDegrees: Float,
        z: Float,
        face: Float,
    ) {
        /** Peso (sinal bruto por radiano) de `G − K` e de `H − K`, já com o sentido do sinal medido na calibração. */
        private val gazeWeight: Float
        private val headWeight: Float
        private val limit: Float
        private val dead: Float
        private val neutralGaze = gazeFromCamera(z, face)
        private val neutralHead = headFromCamera(headDegrees, face)

        init {
            val span = meanSpan(axis, axis.minSpanFor(minSpanBase, config.madFactor))
            limit = params.maxShift * abs(span)
            dead = params.deadZone * abs(span)
            if (span == 0f) {
                gazeWeight = 0f
                headWeight = 0f
            } else if (isIris) {
                val side = if (span > 0f) 1f else -1f
                gazeWeight = side * params.irisGazeGain
                headWeight = side * params.irisHeadGain
            } else {
                // Ângulo do extremo: o que a íris andou no mesmo eixo; fraca → valor padrão.
                val irisSpan = abs(meanSpan(irisAxis, irisAxis.minSpanFor(config.minSpanIris, config.madFactor)))
                val degrees = if (irisSpan > 0f) irisSpan / params.irisGazeGain / RADIANS else params.defaultExtremeDegrees
                val gain = span / (degrees.coerceIn(params.minExtremeDegrees, params.maxExtremeDegrees) * RADIANS)
                gazeWeight = gain
                headWeight = gain
            }
        }

        fun shift(headDegrees: Float, z: Float, face: Float): Float =
            (gazeWeight * (gazeFromCamera(z, face) - neutralGaze) - headWeight * (headFromCamera(headDegrees, face) - neutralHead))
                .coerceIn(-limit, limit)

        fun applied(shift: Float): Float = when {
            shift > dead -> shift - dead
            shift < -dead -> shift + dead
            else -> 0f
        }

        /** `G − K`: ângulo entre a câmera e o centro da tela, visto do olho. */
        private fun gazeFromCamera(z: Float, face: Float): Float {
            val camera = -face * TAN_PER_FACE_UNIT
            return atan(camera + centerCm / z) - atan(camera)
        }
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        private const val RADIANS = (PI / 180.0).toFloat()

        /**
         * Tangente por unidade de `faceX`/`faceY` (fração do lado menor do quadro), com o mesmo campo de 63° no lado menor
         * que o MediaPipe supõe na matriz de pose: assim posição e distância erram juntas se a câmera real for outra.
         */
        internal val TAN_PER_FACE_UNIT = 2f * tan(63f / 2f * RADIANS)

        /**
         * `H − K` em radianos: ângulo da cabeça em relação à direção da câmera vista do olho, num eixo ([headDegrees] = yaw com
         * [face] = `faceX`, ou pitch com `faceY`). [PositionChange] e o teste do olhar usam a mesma conta.
         */
        fun headFromCamera(headDegrees: Float, face: Float): Float = headDegrees * RADIANS - atan(-face * TAN_PER_FACE_UNIT)

        /** Média com sinal (positivo − negativo) das amplitudes dos lados utilizáveis; `0` se nenhum. */
        private fun meanSpan(a: AxisCalibration, minSpan: Float): Float {
            val pos = if (a.positiveUsable(minSpan)) a.positiveSpan else 0f
            val neg = if (a.negativeUsable(minSpan)) -a.negativeSpan else 0f
            return if (pos != 0f && neg != 0f) (pos + neg) / 2f else pos + neg
        }
    }
}
