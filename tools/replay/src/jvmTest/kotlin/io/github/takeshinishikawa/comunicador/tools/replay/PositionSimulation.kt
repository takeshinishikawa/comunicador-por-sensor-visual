package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.testing.SplitMix64
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.gaze.AppDirectionReading
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.NeutralPose
import io.github.takeshinishikawa.comunicador.gaze.PositionGuard
import io.github.takeshinishikawa.comunicador.interaction.SpeechUpdate
import io.github.takeshinishikawa.comunicador.interaction.TalkSession
import kotlin.math.abs
import kotlin.math.sqrt

/** Onde está o suporte: graus de lado e de altura e fração da distância desde a calibração, e quanto isso desloca o centro lido, em lados. */
internal class Stand(
    val side: Double = 0.0, val height: Double = 0.0, val distance: Double = 0.0,
    val shiftHorizontal: Double = 0.0, val shiftVertical: Double = 0.0,
)

/**
 * Tremor da pose com o suporte parado, por eixo: rápido + deriva lenta, AR(1). [tremor] vem das gravações de 27/12/2026 (98% dos
 * quadros a ±1° do próprio centro); lá a deriva passou de 4° num minuto. A correlação no tempo e o tamanho na distância são **suposição**.
 */
internal data class PoseNoise(val tremor: Double = 0.43, val drift: Double = 1.3, val driftTauSeconds: Double = 60.0, val distance: Double = 0.01)

private val POSE = NeutralPose(headYaw = 2f, headPitch = 12f, headZ = 42f, faceX = 0.02f, faceY = -0.05f)

/** O que o app faz com a trava e a sessão de verdade: quadros → [PositionGuard] → estimador → [TalkSession]. */
internal class GuardedRoom(
    seed: Int, noise: RestNoise, private val poseNoise: PoseNoise, private val screen: AppScreen,
    private val guarded: Boolean = true,
    /** Tempo da pessoa para chegar ao que a voz pediu. */
    private val reactionMillis: Long = 560,
    private val stand: (Long) -> Stand,
    config: PositionGuard.Config = PositionGuard.Config(),
    /** Para onde olha, dado o que a trava pede; `null` = descansa. */
    private val gaze: (Long, Direction?) -> GazeTarget? = { _, asked -> obey(asked) },
    /** O modo só vertical: a mesma pessoa, com o horizontal da calibração desligado. */
    verticalOnly: Boolean = false,
    /** Quem sai de [screen] é posto de volta, para medir cada tela por si; `false` = segue aonde a sessão o levar, como no app. */
    private val stays: Boolean = true,
    settings: AppSettings = if (verticalOnly) AppSettings(directionMode = DirectionMode.TWO_VERTICAL) else AppSettings(),
) : PositionGuard.Output {
    val calibration: DirectionCalibration = restCalibration.copy(neutralPose = POSE).let { if (verticalOnly) it.verticalOnly() else it }
    val guard = PositionGuard(this, config).also { it.watch(calibration) }
    private var estimator = AppDirectionReading.estimator(calibration)
    private val session = sessionAt(screen, settings)
    private val rng = SplitMix64(seed * 31_337L + 3)
    private var fast = DoubleArray(3) { rng.nextGaussian() }
    private var slow = DoubleArray(3) { rng.nextGaussian() }

    val speeches = ArrayList<String>()
    var bells = 0

    /** Onde a sessão está agora, e o que saiu enquanto ela estava no Painel rápido. */
    val at: AppScreen get() = session.state.screen
    var inPanel = 0
    var panelMillis = 0L
    var locks = 0
    var suspensions = 0
    var suspendedMillis = 0L

    /** Quando o olhar voltou a valer, a cada vez; e o tempo em dúvida. */
    val returns = ArrayList<Long>()
    var centerCues = 0
    var doubtMillis = 0L
    val said = ArrayList<String>()

    /** Um acerto terminou: instante, e a calibração que passou a valer. */
    val adjustments = ArrayList<Pair<Long, DirectionCalibration>>()

    private var millis = 0L
    private var last = 0L
    private var asked: Direction? = null
    private var askedAt = 0L
    private var answering: Direction? = null
    private var voice: Pair<Int, Long>? = null
    private var phraseEnds = Long.MAX_VALUE
    private val series = RestSeries(seed.toLong(), noise) { ms ->
        val s = stand(ms)
        val g = gaze(ms, answering)
        GazeTarget((g?.horizontal ?: 0.0) + s.shiftHorizontal, (g?.vertical ?: noise.bias) + s.shiftVertical)
    }

    override fun say(id: Int, text: String, attention: Boolean) {
        said += text
        voice = id to millis + 250 + text.length * 42 + if (attention) 1_000 else 0
    }

    override fun stopVoice() { voice = null }
    override fun beep(beep: PositionGuard.Beep) = Unit
    override fun resume(calibration: DirectionCalibration) {
        estimator = AppDirectionReading.estimator(calibration)
        if (calibration !== this.calibration && adjustments.none { it.second === calibration }) adjustments += millis to calibration
    }

    /** Roda até [end] ms; `true` = [until] valeu antes. */
    fun run(end: Long, until: () -> Boolean = { false }): Boolean {
        while (true) {
            val raw = series.next()
            millis = (raw.tsNanos - 1_000_000_000L) / 1_000_000L
            if (millis >= end) return false
            val dt = millis - last
            last = millis
            val s = stand(millis)
            for (i in 0..2) {
                fast[i] = ar1(fast[i], dt / 1e3, 0.3)
                slow[i] = ar1(slow[i], dt / 1e3, poseNoise.driftTauSeconds)
            }
            fun wander(i: Int) = poseNoise.tremor * fast[i] + poseNoise.drift * slow[i]
            // Só no ângulo da cabeça: para a trava, virar a cabeça e deslizar o celular são a mesma conta.
            val f = raw.copy(
                headYaw = (POSE.headYaw + s.side + wander(0)).toFloat(), headPitch = (POSE.headPitch + s.height + wander(1)).toFloat(), headRoll = 0f,
                headZ = (POSE.headZ * (1 + s.distance + poseNoise.distance * fast[2])).toFloat(), faceX = POSE.faceX, faceY = POSE.faceY,
            )
            val now = f.tsNanos
            voice?.let { (id, at) ->
                if (millis >= at) {
                    voice = null
                    guard.speechEnded(id, true, now)
                }
            }
            if (guarded) {
                val was = guard.locked
                val wasSuspended = guard.suspended
                guard.onFrame(f, now)
                if (guard.locked && !was) locks++
                if (guard.suspended && !wasSuspended) suspensions++
                if (guard.suspended) suspendedMillis += dt
                if (guard.checkingCenter) doubtMillis += dt
                if (wasSuspended && !guard.suspended) returns += millis
                val look = guard.scene?.look
                if (look != asked) {
                    asked = look
                    askedAt = millis
                }
                if (millis - askedAt >= reactionMillis) answering = asked
            }
            val available = when {
                !guarded || !guard.suspended -> GazeAvailability.Available
                guard.checkingCenter -> CHECK
                else -> OUT
            }
            if (at == AppScreen.QUICK_PANEL) panelMillis += dt
            if (session.state.gaze != available) session.onGazeAvailability(available)
            if (!stays) session.onTick(now)
            if (available == GazeAvailability.Available) read(session, f, millis)
            if (until()) return true
        }
    }

    private fun read(session: TalkSession, f: FaceFeatures, ms: Long) {
        if (ms >= phraseEnds) {
            session.state.speaking?.let { session.onSpeech(SpeechUpdate.Finished(it)) }
            phraseEnds = Long.MAX_VALUE
        }
        val sample = estimator.update(f)
        val panel = at == AppScreen.QUICK_PANEL
        val effects = session.onGaze(sample)
        if (panel) inPanel += effects.count { it is AppEffect.Speak }
        for (e in effects) {
            if (e is AppEffect.Speak) {
                speeches += e.text
                phraseEnds = ms + 800
            }
            if (e == AppEffect.RingBell) bells++
            if (e == AppEffect.Cue(CueKind.LOOK_AT_CENTER)) {
                centerCues++
                if (guarded) guard.doubtCenter()
            }
        }
        // Como em countFalse: cada tela medida por si.
        if (stays && session.state.screen != screen && session.state.bellHold == null && sample.direction != Direction.UP) session.open(screen)
    }

    private fun ar1(value: Double, seconds: Double, tau: Double): Double {
        val keep = 1 / (1 + seconds / tau)
        return keep * value + sqrt(1 - keep * keep) * rng.nextGaussian()
    }

    /** Quanto o centro de [c] ficou longe de onde a pessoa lê o meio com o suporte em [s], em lados. */
    fun centerError(c: DirectionCalibration, s: Stand, rest: Double): Double {
        val v = calibration.irisOnly.vertical
        val h = calibration.irisOnly.horizontal
        val dv = (c.irisOnly.vertical.neutral - v.neutral) / v.positiveSpan - (rest + s.shiftVertical)
        val dh = (c.irisOnly.horizontal.neutral - h.neutral) / h.positiveSpan - s.shiftHorizontal
        return maxOf(abs(dv), abs(dh))
    }

    companion object {
        private val OUT = GazeAvailability.Unavailable(GazeUnavailableReason.OUT_OF_PLACE)
        private val CHECK = GazeAvailability.Unavailable(GazeUnavailableReason.CENTER_CHECK)

        fun obey(asked: Direction?): GazeTarget? = when (asked) {
            Direction.UP -> GazeTarget(0.0, 1.0)
            Direction.CENTER -> GazeTarget(0.0, 0.0)
            else -> null
        }
    }
}

/** Olhar de quem não está atendendo: salta para um ponto qualquer, a até [reach] lados, a cada 0,4 a 4 s. */
internal fun wandering(seed: Int, reach: Double = 1.3): (Long, Direction?) -> GazeTarget? {
    val rng = SplitMix64(seed * 17L + 11)
    var until = 0L
    var at = GazeTarget(0.0, 0.0)
    return { ms, _ ->
        if (ms >= until) {
            until = ms + 400 + rng.nextInt(3_600)
            at = GazeTarget((rng.nextDouble() * 2 - 1) * reach, (rng.nextDouble() * 2 - 1) * reach)
        }
        at
    }
}

/**
 * Olha o meio e, a cada 2 a 10 s, dá uma olhada de 0,3 a [longest] ms para um dos quatro lados. Com [follows], para de olhar em volta e faz o
 * que a voz pede.
 */
internal fun glancing(seed: Int, longest: Int, follows: Boolean): (Long, Direction?) -> GazeTarget? {
    val rng = SplitMix64(seed * 29L + 7)
    var from = 2_000L
    var until = 0L
    var side = GazeTarget(0.0, 0.0)
    return { ms, asked ->
        if (ms >= from) {
            until = from + 300 + rng.nextInt(longest - 300)
            from = until + 2_000 + rng.nextInt(8_000)
            side = listOf(GazeTarget(0.0, 1.0), GazeTarget(0.0, -1.0), GazeTarget(1.0, 0.0), GazeTarget(-1.0, 0.0))[rng.nextInt(4)]
        }
        if (follows && asked == Direction.UP) GuardedRoom.obey(asked) else if (ms < until) side else GazeTarget(0.0, 0.0)
    }
}

/** Olha para um ponto fora do meio ([horizontal], [vertical]), a TV ou a visita, e a cada 5 a 25 s confere outro por 0,4 a 2 s. */
internal fun watching(seed: Int, horizontal: Double, vertical: Double): (Long, Direction?) -> GazeTarget? {
    val rng = SplitMix64(seed * 41L + 3)
    val other = wandering(seed)
    var from = 5_000L
    var until = 0L
    return { ms, asked ->
        if (ms >= from) {
            until = from + 400 + rng.nextInt(1_600)
            from = until + 5_000 + rng.nextInt(20_000)
        }
        val away = other(ms, asked)
        if (ms < until) away else GazeTarget(horizontal, vertical)
    }
}

/** Suporte que sai do lugar em [from] ms, em meio segundo, e fica. */
internal fun movedAt(from: Long, to: Stand): (Long) -> Stand = { ms ->
    val k = ((ms - from) / 500.0).coerceIn(0.0, 1.0)
    Stand(to.side * k, to.height * k, to.distance * k, to.shiftHorizontal * k, to.shiftVertical * k)
}

/** Os quatro lados, com o centro lido andando para cada um deles (e para o lado contrário do esperado: nas gravações variou). */
internal val STANDS: Map<String, Stand> = buildMap {
    for ((name, s) in mapOf("lado" to 12.0, "outro lado" to -12.0)) for (shift in listOf(-1.2, 1.2)) put("$name, centro $shift", Stand(side = s, shiftHorizontal = shift))
    for ((name, s) in mapOf("subiu" to -11.0, "desceu" to 11.0)) for (shift in listOf(-1.2, 1.2)) put("$name, centro $shift", Stand(height = s, shiftVertical = shift))
    put("virou CIMA de lado", Stand(side = 12.0, shiftVertical = 1.0))
}
