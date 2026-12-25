package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh
import kotlin.random.Random

/** Vetor nos eixos do usuário: x direita, y cima, z da tela para o usuário. */
internal class Vec(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec(x * k, y * k, z * k)
    fun unit(): Vec = this * (1.0 / sqrt(x * x + y * y + z * z))

    /** Gira para cima por [b] e depois para a direita do usuário por [a]. */
    fun turned(a: Double, b: Double): Vec {
        val y1 = y * cos(b) - z * sin(b)
        val z1 = y * sin(b) + z * cos(b)
        return Vec(x * cos(a) - z1 * sin(a), y1, x * sin(a) + z1 * cos(a))
    }

    /** Inverso de [turned]. */
    fun unturned(a: Double, b: Double): Vec {
        val x1 = x * cos(a) + z * sin(a)
        val z1 = -x * sin(a) + z * cos(a)
        return Vec(x1, y * cos(b) + z1 * sin(b), -y * sin(b) + z1 * cos(b))
    }
}

/** Tela e câmera: [camera] = posição da câmera em relação ao centro da tela; meias medidas em cm. */
internal enum class Layout(val camera: Vec, val halfW: Double, val halfH: Double, val rotation: Int) {
    PORTRAIT(Vec(0.0, 7.4, 0.0), 3.6, 7.7, 0),
    LANDSCAPE(Vec(-7.4, 0.0, 0.0), 7.7, 3.6, 90),
}

/** Mudança em relação à calibração: cabeça (gira no pescoço), celular (gira no próprio centro ou anda) e distância. */
internal data class Move(
    val headYawDeg: Double = 0.0,
    val headPitchDeg: Double = 0.0,
    val phoneYawDeg: Double = 0.0,
    val phonePitchDeg: Double = 0.0,
    val phoneRight: Double = 0.0,
    val phoneUp: Double = 0.0,
    val fartherCm: Double = 0.0,
)

/**
 * Modelo geométrico 3D de uma pessoa olhando para a tela, **independente da fórmula de [PoseCompensation]** (nenhum código
 * nem constante em comum): dois olhos que giram, cantos presos à cabeça, câmera em perspectiva e alvo no espaço. Os números
 * do olho, dos blendshapes e da câmera são sorteados por pessoa e diferem do que o compensador supõe.
 * Unidades: cm e radianos. Eixos do usuário: x direita, y cima, z da tela para o usuário; origem no centro da tela durante a
 * calibração. **Sanidade, não evidência.** Uma pessoa e um celular por [seed].
 */
internal class EyeScene(seed: Long, val layout: Layout, private val noise: Double = 1.0) {
    private val rng = Random(seed)
    private fun u(a: Double, b: Double) = a + (b - a) * rng.nextDouble()
    private fun gauss(): Double = sqrt(-2.0 * ln(1.0 - rng.nextDouble())) * cos(2.0 * PI * rng.nextDouble())

    // Anatomia e aparelho.
    private val irisDepth = u(0.85, 1.15)
    private val cornerDepth = u(0.3, 0.95)
    private val eyeWidth = u(2.5, 3.0)
    private val irisResponseX = u(0.7, 1.05)
    private val irisResponseY = u(0.5, 1.0)
    private val blendMaxX = u(0.5, 0.9)
    private val blendMaxY = u(0.4, 0.8)
    private val blendScale = u(25.0, 45.0).rad()
    private val shortSideFov = u(48.0, 68.0).rad()
    private val poseScale = u(0.8, 1.2)
    private val distance = u(34.0, 50.0)
    private val eyes0 = Vec(u(-3.0, 3.0), u(-4.0, 4.0), distance)
    private val headYaw0 = u(-4.0, 4.0).rad()
    private val headPitch0 = u(-6.0, 6.0).rad()
    private val beyond = u(3.0, 5.0)

    // Ruído lento da pose (AR(1), ~1 s) por canal.
    private val slow = DoubleArray(3)

    private var move = Move()
    private var tick = 0L

    fun apply(m: Move) {
        move = m
    }

    /** Onde a pessoa olha quando o alvo é [d]: centro da tela ou além da borda, com erro de fixação. */
    fun lookAt(d: Direction): Vec {
        val e = Vec(gauss() * 0.4, gauss() * 0.4, 0.0)
        val far = beyond + gauss() * 0.7
        return e + when (d) {
            Direction.UP -> Vec(0.0, layout.halfH + far, 0.0)
            Direction.DOWN -> Vec(0.0, -layout.halfH - far, 0.0)
            Direction.LEFT -> Vec(-layout.halfW - far, 0.0, 0.0)
            Direction.RIGHT -> Vec(layout.halfW + far, 0.0, 0.0)
            else -> Vec(0.0, 0.0, 0.0)
        }
    }

    /** Um quadro (30 fps) com o olhar em [onPhone], ponto preso ao celular (que pode ter andado ou inclinado). */
    fun frame(onPhone: Vec): FaceFeatures {
        val ts = 1_000_000_000L + (tick++) * 33_333_333L
        val pa = move.phoneYawDeg.rad()
        val pb = move.phonePitchDeg.rad()
        val phone = Vec(move.phoneRight, move.phoneUp, -move.fartherCm)
        val camera = phone + layout.camera.turned(pa, pb)
        val target = phone + onPhone.turned(pa, pb)
        val ha = headYaw0 + move.headYawDeg.rad()
        val hb = headPitch0 + move.headPitchDeg.rad()
        // Os olhos ficam 9 cm à frente e 8 cm acima do pivô do pescoço.
        val toEyes = Vec(0.0, 8.0, -9.0)
        val eyes = eyes0 - toEyes.turned(headYaw0, headPitch0) + toEyes.turned(ha, hb)
        val f = 0.5 / tan(shortSideFov / 2.0) // distância focal em lados menores do quadro
        fun project(p: Vec): Pair<Double, Double> = (p - camera).unturned(pa, pb).let { f * it.x / it.z to f * it.y / it.z }

        val irisX = DoubleArray(2)
        val irisY = DoubleArray(2)
        val look = DoubleArray(2)
        val lift = DoubleArray(2)
        for (k in 0..1) { // 0 = olho esquerdo do usuário, 1 = direito
            val center = eyes + Vec(if (k == 0) -3.1 else 3.1, 0.0, 0.0).turned(ha, hb)
            val gaze = (target - center).unit()
            val iris = project(center + gaze * irisDepth)
            val a = project(center + Vec(-eyeWidth / 2, 0.0, -cornerDepth).turned(ha, hb))
            val b = project(center + Vec(eyeWidth / 2, 0.0, -cornerDepth).turned(ha, hb))
            val w = sqrt((b.first - a.first) * (b.first - a.first) + (b.second - a.second) * (b.second - a.second))
            val ux = (b.first - a.first) / w
            val uy = (b.second - a.second) / w
            val dx = iris.first - (a.first + b.first) / 2
            val dy = iris.second - (a.second + b.second) / 2
            irisX[k] = irisResponseX * (dx * ux + dy * uy) / w
            irisY[k] = irisResponseY * (-dx * uy + dy * ux) / w
            val inHead = gaze.unturned(ha, hb)
            look[k] = blendMaxX * tanh(atan2(inHead.x, -inHead.z) / blendScale)
            lift[k] = blendMaxY * tanh(asin(inHead.y) / blendScale)
        }
        val nx = noise * 0.008 * gauss()
        val ny = noise * 0.010 * gauss()
        val nbx = noise * 0.012 * gauss()
        val nby = noise * 0.012 * gauss()

        // Pose como o extrator lê da matriz: eixo da câmera visto da cabeça; distância com o campo de 63° do MediaPipe.
        val axis = Vec(0.0, 0.0, 1.0).turned(pa, pb).unturned(ha, hb)
        val keep = exp(-1.0 / 30.0)
        for (i in slow.indices) slow[i] = keep * slow[i] + sqrt(1 - keep * keep) * gauss()
        val yaw = asin(axis.x) * poseScale + (noise * (0.3 * gauss() + 0.4 * slow[0])).rad()
        val pitch = atan2(axis.y, axis.z) * poseScale + (noise * (0.3 * gauss() + 0.4 * slow[1])).rad()
        val depth = ((eyes - camera).unturned(pa, pb).z + 3.5) * (0.5 / tan(63.0.rad() / 2)) / f + noise * (0.1 * gauss() + 0.3 * slow[2])
        val middle = project(eyes)
        fun pos(v: Double) = v.coerceIn(0.0, 1.0).toFloat()
        return FaceFeatures(
            tsNanos = ts, facePresent = true,
            irisLeftX = (irisX[0] + nx).toFloat(), irisLeftY = (irisY[0] + ny).toFloat(),
            irisRightX = (irisX[1] + nx).toFloat(), irisRightY = (irisY[1] + ny).toFloat(),
            openLeft = 0.3f, openRight = 0.3f, hasBlendshapes = true,
            eyeLookInLeft = pos(look[0] + nbx), eyeLookOutLeft = pos(-look[0] - nbx),
            eyeLookUpLeft = pos(lift[0] + nby), eyeLookDownLeft = pos(-lift[0] - nby),
            eyeLookInRight = pos(-look[1] - nbx), eyeLookOutRight = pos(look[1] + nbx),
            eyeLookUpRight = pos(lift[1] + nby), eyeLookDownRight = pos(-lift[1] - nby),
            eyeBlinkLeft = 0.05f, eyeBlinkRight = 0.05f,
            headYaw = (yaw / PI * 180.0).toFloat(), headPitch = (pitch / PI * 180.0).toFloat(), headRoll = 0f, headZ = depth.toFloat(),
            faceX = (middle.first + noise * 0.001 * gauss()).toFloat(), faceY = (middle.second + noise * 0.001 * gauss()).toFloat(),
            irisDiameterPx = 12f, faceLuma = Float.NaN, qualityFlags = QualityFlags.NONE,
        )
    }

    /** Calibração de uma pessoa parada; [change] altera cada quadro antes da coleta. */
    fun calibrate(change: (FaceFeatures) -> FaceFeatures = { it }): DirectionCalibration {
        val c = DirectionCalibrationCollector()
        var last = Direction.UNKNOWN
        var at = Vec(0.0, 0.0, 0.0)
        while (c.state == DirectionCalibrationCollector.State.RUNNING) {
            if (c.currentTarget != last) {
                last = c.currentTarget
                at = lookAt(last)
            }
            c.onFrame(change(frame(at)))
        }
        return checkNotNull(c.result) { "calibração simulada falhou" }
    }

    private fun Double.rad() = this / 180.0 * PI
}
