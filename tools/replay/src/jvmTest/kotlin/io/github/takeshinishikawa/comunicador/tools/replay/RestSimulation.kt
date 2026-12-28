package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.testing.SplitMix64
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.UiAction
import io.github.takeshinishikawa.comunicador.gaze.AppDirectionReading
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibrationCollector
import io.github.takeshinishikawa.comunicador.gaze.PoseCompensationParams
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import io.github.takeshinishikawa.comunicador.interaction.SpeechUpdate
import io.github.takeshinishikawa.comunicador.interaction.TalkSession
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Vertical normalizado em repouso: desvio fixo ([bias], com sinal) + duas parcelas correlacionadas no tempo (processo
 * AR(1)): deriva lenta e tremor. O A56 só deu medianas e frações, não a correlação: [tremorTauSeconds] e
 * [driftTauSeconds] são **suposição**, por isso variados na tabela.
 */
internal data class RestNoise(
    val bias: Double,
    val sigma: Double,
    val driftShare: Double = 0.5,
    val driftTauSeconds: Double = 5.0,
    val tremorTauSeconds: Double = 0.25,
    val sigmaHorizontal: Double = 0.08,
)

/**
 * Perfis tirados das três partes medidas em 25/12 no A56 (|v| mediano; quadros no centro): (0,41; 23%), (0,41; 41%) e
 * (0,31; 49%). Num sinal simples, mediana 0,31 põe mais de 50% abaixo de 0,35: o perfil C fica em ~0,35 e ~50%.
 *
 * Leitura **pessimista**: o descanso medido durava 0,5 s logo depois de cada alvo, então parte da largura de B deve ser o
 * olho voltando, e aqui ela é toda tratada como repouso que dura a hora inteira.
 */
internal val A56_PROFILES = listOf(
    RestNoise(bias = 0.41, sigma = 0.08),
    RestNoise(bias = 0.37, sigma = 0.26),
    RestNoise(bias = 0.35, sigma = 0.16),
)

/**
 * O mesmo, pela **íris** (a leitura do app), na mesma ordem: |v| mediano 0,31, 0,30 e 0,36, com 62%, 41% e 40% dos quadros no
 * centro. Só no primeiro (retrato) o vertical sozinho explica os dois números, e dá σ 0,10. Nos outros, mediana 0,30 e 0,36
 * poria mais quadros no centro do que o medido (o resto sai pela horizontal), então o tremor não sai da medida: vale o do
 * perfil de blendshapes da mesma parte, **suposição**. O sinal do desvio também não foi medido: metade para cada lado.
 */
internal val IRIS_PROFILES = listOf(
    RestNoise(bias = 0.31, sigma = 0.10),
    RestNoise(bias = 0.29, sigma = 0.26),
    RestNoise(bias = 0.36, sigma = 0.16),
)

/** Uma leitura do olhar: a variante e os parâmetros dela. */
internal class GazeReading(val variant: SignalVariant, val config: CalibratedDirectionEstimator.Config) {
    fun estimator(calibration: DirectionCalibration = restCalibration) = CalibratedDirectionEstimator(calibration, variant, config)
}

/** O centro só da calibração, o **padrão do app**: a própria [AppDirectionReading]. */
internal val FIXED_CONFIG = GazeReading(AppDirectionReading.VARIANT, AppDirectionReading.config())

/** Com a correção do descanso, que no app é o interruptor de teste. */
internal val CORRECTED_CONFIG = GazeReading(AppDirectionReading.VARIANT, AppDirectionReading.config(restCorrection = true))

/** A leitura do app até 26/12/2026, só para comparar. A cabeça aqui não se mexe: a compensação está ligada e não desconta nada. */
internal val BLEND_READING = GazeReading(
    SignalVariant.BLENDSHAPES,
    CalibratedDirectionEstimator.Config(enter = 0.5f, exit = 0.3f, poseCompensation = true, poseParams = PoseCompensationParams.forScreen(16f, 0)),
)

/** Pior que o medido: |v| mediano 0,5. */
internal val WORSE_PROFILE = RestNoise(bias = 0.50, sigma = 0.16)

/** Semente → perfil e lado do desvio: seis sementes cobrem os três perfis para cima e para baixo. */
internal fun a56Noise(seed: Int): RestNoise =
    A56_PROFILES[seed % 3].let { it.copy(bias = if ((seed / 3) % 2 == 0) it.bias else -it.bias) }

private const val NEUTRAL_Y = -0.08 // retrato: olhar o centro já dá "para baixo"
private const val SPAN = 0.15 // íris do centro ao extremo calibrado
private const val T0 = 1_000_000_000L

/**
 * Pálpebra de uma pessoa: abertura e `eyeBlink` no centro e olhando para o BAIXO calibrado, e o tremor dos dois sinais (relativo na
 * abertura). **Suposição**: nenhum destes números foi medido no A56.
 */
internal data class Lid(
    val open: Double, val blink: Double, val downOpen: Double, val downBlink: Double,
    val sigmaOpen: Double = 0.06, val sigmaBlink: Double = 0.03,
) {
    val calibration: DirectionCalibration by lazy {
        restCalibration.copy(
            neutralOpenness = open.toFloat(), neutralBlink = blink.toFloat(), downOpenness = downOpen.toFloat(), downBlink = downBlink.toFloat(),
        )
    }
}

/** Fechamento no instante: [frac] 0 = aberto, 1 = fechado nos níveis dados, com o vertical lido em [vertical]. */
internal class Shut(val frac: Double, val open: Double, val blink: Double, val vertical: Double)

/** Calibração pelo coletor real, com o roteiro padrão. */
internal val restCalibration: DirectionCalibration by lazy {
    val y = NEUTRAL_Y.toFloat()
    val a = SPAN.toFloat()
    val steps = listOf(
        TargetStep(0f, y, 2_000), TargetStep(0f, y + a, 1_500), TargetStep(0f, y - a, 1_500),
        TargetStep(-a, y, 1_500), TargetStep(a, y, 2_000),
    )
    val collector = DirectionCalibrationCollector()
    SyntheticSeries.generate(
        SyntheticParams(seed = 5L, durationMillis = 8_500, targets = steps, blinksPerMinute = 0.0, irisSigmaX = 0.004f, irisSigmaY = 0.004f),
    ).forEach(collector::onFrame)
    checkNotNull(collector.result) { "calibração sintética falhou" }
}

private val template: FaceFeatures by lazy {
    SyntheticSeries.generate(SyntheticParams(durationMillis = 100, blinksPerMinute = 0.0)).first()
}

/** Olhar em frações do extremo calibrado: (horizontal, vertical); `null` = repouso. */
internal class GazeTarget(val horizontal: Double?, val vertical: Double?)

/**
 * Gera os quadros: 24 a 30 fps (sorteado por série, com tremor de intervalo), 15 piscadas por minuto de 100 a 400 ms com
 * pálpebra em rampa que puxa o vertical para baixo. [target] diz para onde a pessoa olha no instante (ms). Com [lid], a pálpebra
 * desce com o olhar e treme; sem ela, fica parada na altura do centro (a série de sempre). [shut] fecha os olhos.
 */
internal class RestSeries(
    seed: Long, private val noise: RestNoise, private val blinksPerMinute: Int = 15,
    private val lid: Lid? = null, private val shut: (Long) -> Shut? = { null },
    private val target: (Long) -> GazeTarget? = { null },
) {
    private val rng = SplitMix64(seed * 7919 + 13)
    private val lidRng = SplitMix64(seed * 104_729 + 7)
    private var openTremor = lidRng.nextGaussian()
    private var blinkTremor = lidRng.nextGaussian()
    private val frameNanos = 1_000_000_000.0 / (24 + rng.nextDouble() * 6)
    private var drift = rng.nextGaussian()
    private var tremor = rng.nextGaussian()
    private var horizontal = rng.nextGaussian()
    private var ts = T0
    private var blinkStart = 0L
    private var blinkEnd = 0L

    fun next(): FaceFeatures {
        val dt = frameNanos * (0.9 + 0.2 * rng.nextDouble())
        ts += dt.toLong()
        val s = dt / 1e9
        drift = ar1(drift, s, noise.driftTauSeconds)
        tremor = ar1(tremor, s, noise.tremorTauSeconds)
        horizontal = ar1(horizontal, s, noise.tremorTauSeconds)
        val wander = noise.sigma * (sqrt(noise.driftShare) * drift + sqrt(1 - noise.driftShare) * tremor)
        val goal = target((ts - T0) / 1_000_000L)
        var v = (goal?.vertical ?: noise.bias) + wander
        val h = (goal?.horizontal ?: 0.0) + noise.sigmaHorizontal * horizontal

        if (ts >= blinkEnd && rng.nextDouble() < s * blinksPerMinute / 60) {
            blinkStart = ts
            blinkEnd = ts + ((100 + rng.nextDouble() * 300) * 1e6).toLong()
        }
        val closed = if (ts < blinkEnd) minOf(1.0, (ts - blinkStart + dt) / 60e6, (blinkEnd - ts) / 120e6) else 0.0
        val looking = v
        v -= 0.6 * closed
        val held = shut((ts - T0) / 1_000_000L)
        if (held != null) v += (held.vertical + wander - v) * held.frac
        val y = NEUTRAL_Y + SPAN * v
        val x = SPAN * h
        var restOpen = 0.30
        var restBlink = 0.05
        if (lid != null) {
            openTremor = ar1(openTremor, s, noise.tremorTauSeconds, lidRng)
            blinkTremor = ar1(blinkTremor, s, noise.tremorTauSeconds, lidRng)
            val down = (-looking).coerceIn(0.0, 1.3)
            restOpen = lid.open + (lid.downOpen - lid.open) * down
            restBlink = lid.blink + (lid.downBlink - lid.blink) * down
            if (held != null) {
                restOpen += (held.open - restOpen) * held.frac
                restBlink += (held.blink - restBlink) * held.frac
            }
            restOpen *= 1 + lid.sigmaOpen * openTremor
            restBlink = (restBlink + lid.sigmaBlink * blinkTremor).coerceIn(0.0, 1.0)
        }
        val open = (restOpen * (1 - closed) + 0.02 * closed).toFloat()
        val blink = (restBlink * (1 - closed) + 0.9 * closed).toFloat()
        fun shape(value: Double) = (2 * value).coerceIn(0.0, 1.0).toFloat()
        return template.copy(
            tsNanos = ts,
            irisLeftX = x.toFloat(), irisRightX = x.toFloat(), irisLeftY = y.toFloat(), irisRightY = y.toFloat(),
            openLeft = open, openRight = open, eyeBlinkLeft = blink, eyeBlinkRight = blink,
            eyeLookInLeft = shape(x), eyeLookOutLeft = shape(-x), eyeLookInRight = shape(-x), eyeLookOutRight = shape(x),
            eyeLookUpLeft = shape(y), eyeLookUpRight = shape(y), eyeLookDownLeft = shape(-y), eyeLookDownRight = shape(-y),
        )
    }

    private fun ar1(value: Double, seconds: Double, tau: Double, random: SplitMix64 = rng): Double {
        val keep = 1 / (1 + seconds / tau)
        return keep * value + sqrt(1 - keep * keep) * random.nextGaussian()
    }
}

/** Repouso cujo desvio muda aos poucos: AR(1) de 60 s, desvio-padrão 0,2, em torno de [bias]. */
internal fun wanderingRest(seed: Int, minutes: Int, bias: Double): (Long) -> GazeTarget? {
    val rng = SplitMix64(seed + 5_551L)
    val keep = 1 / (1 + 1 / 60.0)
    var x = rng.nextGaussian()
    val bySecond = DoubleArray(minutes * 60 + 2) {
        x = keep * x + sqrt(1 - keep * keep) * rng.nextGaussian()
        bias + 0.2 * x
    }
    return { ms -> GazeTarget(null, bySecond[(ms / 1_000).toInt()]) }
}

/**
 * TK-089, cuidador em pé: além do ruído, a pessoa olha para cima (perto do extremo) 6 vezes por minuto, em instantes
 * sorteados, por 0,3 a [maxGlanceMillis] ms. A duração das olhadas é suposição.
 */
internal fun standingCaregiver(seed: Int, noise: RestNoise, minutes: Int, maxGlanceMillis: Int,
    config: GazeReading = FIXED_CONFIG,
): DirectionTrack {
    val rng = SplitMix64(seed + 991L)
    val starts = LongArray(minutes * 6) { it * 10_000L + rng.nextInt(5_000) }
    val ends = LongArray(starts.size) { starts[it] + 300 + rng.nextInt(maxGlanceMillis - 300) }
    val up = GazeTarget(0.0, 0.95)
    return directions(seed, noise, minutes, config, { ms ->
        val i = (ms / 10_000).toInt()
        if (i < starts.size && ms in starts[i]..ends[i]) up else null
    })
}

/** Repouso em que a pessoa baixa o queixo e volta, a cada 30 s: o centro vertical anda [shift] e volta, 60 vezes por hora. */
internal fun chinDown(noise: RestNoise, shift: Double): (Long) -> GazeTarget? =
    { ms -> GazeTarget(null, noise.bias + if (ms / 30_000 % 2 == 1L) shift else 0.0) }

/** Medidas da série como o laboratório as tira no descanso: |v| mediano e fração de todos os quadros com os dois eixos < 0,35. */
internal class RestStats(val medianAbsVertical: Float, val medianAbsHorizontal: Float, val verticalCentered: Float, val centered: Float)

internal class DirectionTrack(val samples: List<GazeSample>, val stats: RestStats, val vertical: List<Float>)

/** Passa [minutes] de série pelo estimador real, com a leitura pedida. */
internal fun directions(
    seed: Int, noise: RestNoise, minutes: Int,
    config: GazeReading = FIXED_CONFIG,
    target: (Long) -> GazeTarget? = { null },
    lid: Lid? = null,
): DirectionTrack {
    val series = RestSeries(seed.toLong(), noise, lid = lid, target = target)
    val estimator = config.estimator(lid?.calibration ?: restCalibration)
    val end = T0 + minutes * 60_000_000_000L
    val samples = ArrayList<GazeSample>(minutes * 1_800)
    val vertical = ArrayList<Float>(minutes * 1_800)
    val horizontal = ArrayList<Float>(minutes * 1_800)
    var vCentered = 0
    var centered = 0
    while (true) {
        val f = series.next()
        if (f.tsNanos >= end) break
        samples += estimator.update(f)
        val v = abs(estimator.lastNormalizedVertical)
        vertical += estimator.lastNormalizedVertical
        horizontal += abs(estimator.lastNormalizedHorizontal)
        if (v < 0.35f && !estimator.lastEyesClosed) {
            vCentered++
            if (abs(estimator.lastNormalizedHorizontal) < 0.35f) centered++
        }
    }
    val n = samples.size.toFloat()
    fun median(values: List<Float>) = values.map(::abs).sorted()[values.size / 2]
    return DirectionTrack(samples, RestStats(median(vertical), median(horizontal), vCentered / n, centered / n), vertical)
}

/** Raiz com 4 grupos (o primeiro nível divide e fala pouco) e um nível cheio: forma parecida com a do app. */
internal val restTree: PhraseTree = PhraseTree(
    PhraseNode(
        "raiz", "Raiz",
        children = List(4) { g ->
            PhraseNode("g$g", "Grupo $g", children = List(if (g == 0) 9 else 5) { PhraseNode("g$g-$it", "Frase $g $it", "Frase $g $it") })
        },
    ),
)

internal data class FalseCounts(val bells: Int = 0, val speeches: Int = 0, val selections: Int = 0, val centerCues: Int = 0) {
    operator fun plus(o: FalseCounts) =
        FalseCounts(bells + o.bells, speeches + o.speeches, selections + o.selections, centerCues + o.centerCues)
}

/** Sessão pronta, com o olhar valendo, na tela pedida. */
internal fun sessionAt(screen: AppScreen, settings: AppSettings): TalkSession = TalkSession(restTree, settings).apply {
    onGazeAvailability(GazeAvailability.Available)
    open(screen)
}

internal fun TalkSession.open(screen: AppScreen) {
    when (screen) {
        AppScreen.QUICK_PANEL -> onAction(UiAction.OpenQuickPanel, 0L)
        AppScreen.PAUSE -> onAction(UiAction.Pause, 0L)
        else -> onAction(UiAction.Resume, 0L)
    }
}

/**
 * Conta o que o repouso dispara em [screen]. Quem sai da tela por engano é posto de volta (conta 1 seleção), para medir
 * cada tela por si. Toda escolha conta, em qualquer nível, inclusive "voltar" e abrir o Painel rápido. Fala dura 1,5 s.
 */
internal fun countFalse(track: DirectionTrack, screen: AppScreen, settings: AppSettings): FalseCounts {
    val session = sessionAt(screen, settings)
    var counts = FalseCounts()
    var speechEnds = Long.MAX_VALUE
    for (sample in track.samples) {
        if (sample.tsNanos >= speechEnds) {
            session.onSpeech(SpeechUpdate.Finished(checkNotNull(session.state.speaking)))
            speechEnds = Long.MAX_VALUE
        }
        val effects = session.onGaze(sample)
        if (effects.isEmpty()) continue
        val spoke = effects.any { it is AppEffect.Speak }
        counts += FalseCounts(
            bells = effects.count { it == AppEffect.RingBell },
            speeches = if (spoke) 1 else 0,
            selections = if (spoke || AppEffect.Cue(CueKind.SELECTED) in effects) 1 else 0,
            centerCues = effects.count { it == AppEffect.Cue(CueKind.LOOK_AT_CENTER) },
        )
        if (spoke) speechEnds = sample.tsNanos + 1_500_000_000L
        // Para a campainha a partir do painel aberto pelo próprio gesto, só volta quando o olhar largar o gesto.
        if (session.state.screen != screen && session.state.bellHold == null && sample.direction != Direction.UP) session.open(screen)
    }
    return counts
}

/** Uma escolha de propósito. [millis] conta do movimento do olho até a escolha; `null` = errou ou não saiu em 3 × permanência + 1 s. */
internal class Intentional(val millis: Long?, val wrong: Boolean)

/**
 * 4 s de repouso (arma no centro) e depois o olhar em [side] a [reach] do extremo calibrado, com o mesmo ruído. No eixo
 * vertical, [biasStays] diz se o desvio do repouso continua somado ao alvo (calibração deslocada) ou não.
 */
internal fun intentional(
    seed: Int, noise: RestNoise, side: Direction, reach: Double, biasStays: Boolean,
    settings: AppSettings, config: GazeReading, screen: AppScreen = AppScreen.PHRASES,
    bell: Boolean = false, blinksPerMinute: Int = 15,
): Intentional {
    val lookAt = 4_000L
    val bias = if (biasStays) noise.bias else 0.0
    val goal = when (side) {
        Direction.LEFT -> GazeTarget(-reach, noise.bias)
        Direction.RIGHT -> GazeTarget(reach, noise.bias)
        Direction.UP -> GazeTarget(0.0, reach + bias)
        else -> GazeTarget(0.0, -reach + bias)
    }
    // Repouso antes do alvo com metade do desvio: quem vai escolher está olhando a tela, e o caso sem armar é da tabela de falsos.
    val rest = GazeTarget(0.0, noise.bias / 2)
    val series = RestSeries(seed * 31L + side.ordinal, noise, blinksPerMinute) { if (it >= lookAt) goal else rest }
    val estimator = config.estimator()
    val session = sessionAt(screen, settings)
    val limit = lookAt + 3 * settings.dwellMillis + if (bell) 5_000 else 1_000
    while (true) {
        val sample = estimator.update(series.next())
        val millis = (sample.tsNanos - T0) / 1_000_000L
        if (millis > limit) return Intentional(null, wrong = false)
        val before = session.state.progress.direction
        val effects = session.onGaze(sample)
        if (millis < lookAt) {
            if (effects.isNotEmpty()) return Intentional(null, wrong = true)
            continue
        }
        if (bell) {
            if (AppEffect.RingBell in effects) return Intentional(millis - lookAt, wrong = false)
        } else if (effects.any { it is AppEffect.Speak || it == AppEffect.Cue(CueKind.SELECTED) }) {
            // O último lado enchendo é o escolhido.
            return Intentional((millis - lookAt).takeIf { before == side }, wrong = before != side)
        }
    }
}

/**
 * "Sim" (CIMA) ou "Não" (BAIXO) no Painel rápido, ou a campainha na pausa, depois de um minuto de repouso com o desvio
 * inteiro: tempo do estimador para se ajustar à pessoa, e o caso difícil para o olhar armar. Diferente de [intentional], que
 * começa o olhar quase no centro.
 *
 * @param biasStays o desvio do repouso também se soma ao olhar de propósito (mudou a posição) ou não (só o descanso é torto).
 * @param shift centro deslocado com a calibração pronta (queixo mais baixo): soma-se ao repouso e ao olhar de propósito.
 * @return ms do movimento do olho até a resposta; `null` = não veio em 6 s, veio outra ou veio antes.
 */
internal fun answerAfterRest(
    seed: Int, noise: RestNoise, side: Direction, reach: Double, biasStays: Boolean,
    config: GazeReading, bell: Boolean = false, shift: Double = 0.0,
): Long? {
    val lookAt = 60_000L
    val goal = GazeTarget(0.0, (if (side == Direction.UP) reach else -reach) + shift + if (biasStays) noise.bias else 0.0)
    val rest = GazeTarget(null, noise.bias + shift)
    val series = RestSeries(seed * 31L + side.ordinal + 77, noise) { if (it >= lookAt) goal else rest }
    val estimator = config.estimator()
    val session = sessionAt(if (bell) AppScreen.PAUSE else AppScreen.QUICK_PANEL, AppSettings())
    val answer = if (side == Direction.UP) "Sim" else "Não"
    while (true) {
        val sample = estimator.update(series.next())
        val millis = (sample.tsNanos - T0) / 1_000_000L - lookAt
        if (millis < -4_000) continue // a sessão só abre 4 s antes
        if (millis > 6_000) return null
        val effects = session.onGaze(sample)
        val done = if (bell) AppEffect.RingBell in effects else effects.any { it is AppEffect.Speak }
        if (done) return millis.takeIf { it >= 0 && (bell || session.state.speaking == answer) }
    }
}

/** Um trecho do olhar vertical: [millis] em [vertical] (frações do extremo); `null` = sem rosto na imagem. */
internal class Look(val vertical: Double?, val millis: Long)

/** O que o olhar disparou num roteiro de [Look]: instante (ms) de cada fala, com o texto, e de cada campainha. */
internal class ScriptResult(val speeches: List<Pair<Long, String>>, val bells: List<Long>)

/**
 * Passa um roteiro pelo estimador e por **uma** sessão em [screen], aberta em [openAt] ms. Quem sai da tela é posto de volta,
 * como em [countFalse]; a fala dura 0,8 s ("Sim").
 */
internal fun runScript(
    seed: Int, noise: RestNoise, script: List<Look>, screen: AppScreen, config: GazeReading,
    dwellMillis: Long = 1_000, openAt: Long = 0,
): ScriptResult {
    val ends = LongArray(script.size)
    script.forEachIndexed { i, look -> ends[i] = look.millis + if (i == 0) 0 else ends[i - 1] }
    var part = 0
    val series = RestSeries(seed * 31L + 501, noise) { ms ->
        while (part < ends.size - 1 && ms >= ends[part]) part++
        GazeTarget(null, script[part].vertical)
    }
    val estimator = config.estimator()
    val session = sessionAt(screen, AppSettings(dwellMillis = dwellMillis))
    val speeches = ArrayList<Pair<Long, String>>()
    val bells = ArrayList<Long>()
    var speechEnds = Long.MAX_VALUE
    while (true) {
        val frame = series.next()
        val ms = (frame.tsNanos - T0) / 1_000_000L
        if (ms >= ends.last()) return ScriptResult(speeches, bells)
        val sample = estimator.update(if (script[part].vertical == null) FaceFeatures.noFace(frame.tsNanos) else frame)
        if (ms < openAt) continue
        if (ms >= speechEnds) {
            session.onSpeech(SpeechUpdate.Finished(checkNotNull(session.state.speaking)))
            speechEnds = Long.MAX_VALUE
        }
        val effects = session.onGaze(sample)
        if (AppEffect.RingBell in effects) bells += ms
        if (effects.any { it is AppEffect.Speak }) {
            speeches += ms to checkNotNull(session.state.speaking)
            speechEnds = ms + 800
        }
        if (session.state.screen != screen && session.state.bellHold == null && sample.direction != Direction.UP) session.open(screen)
    }
}

/** "Sim" repetido [times] vezes: a pessoa olha para [reach] por permanência + 0,8 s e descansa [restMillis]. Parte certa por posição. */
internal fun repeatedYes(
    seed: Int, noise: RestNoise, dwellMillis: Long, restMillis: Long, config: GazeReading,
    times: Int = 20, reach: Double = 1.0,
): BooleanArray {
    val look = dwellMillis + 800
    val script = listOf(Look(noise.bias, 10_000)) + List(times) { listOf(Look(reach, look), Look(noise.bias, restMillis)) }.flatten()
    val r = runScript(seed, noise, script, AppScreen.QUICK_PANEL, config, dwellMillis, openAt = 6_000)
    return BooleanArray(times) { i ->
        val from = 10_000 + i * (look + restMillis)
        r.speeches.any { (ms, text) -> text == "Sim" && ms in from..from + look + 300 }
    }
}

/**
 * Uso normal do sim ou não, 12 vezes: lê 3 s do lado da resposta (em [reading]), volta 1 s ao meio, responde em [reach] por 1,8 s
 * ([bell]: chama na pausa, 4 s) e volta 1 s ao meio. Metade das séries, pela semente, lê e responde embaixo; a campainha é sempre
 * em cima. Acerto por posição.
 */
internal fun readThenAnswer(
    seed: Int, sigma: Double, reading: Double, reach: Double, bell: Boolean, config: GazeReading, times: Int = 12,
): BooleanArray {
    val up = if (bell || seed % 2 == 0) 1 else -1
    val look = if (bell) 4_000L else 1_800L
    val cycle = listOf(Look(up * reading, 3_000), Look(0.0, 1_000), Look(up * reach, look), Look(0.0, 1_000))
    val r = runScript(seed, RestNoise(0.0, sigma), List(times) { cycle }.flatten(), if (bell) AppScreen.PAUSE else AppScreen.QUICK_PANEL, config)
    val answer = if (up > 0) "Sim" else "Não"
    return BooleanArray(times) { i ->
        val from = i * (look + 5_000) + 4_000
        val window = from..from + look + 300
        if (bell) r.bells.any { it in window } else r.speeches.any { (ms, text) -> text == answer && ms in window }
    }
}

/** Um minuto parado em [from] e depois [millis] em [to] (leitura de um lado, mudança brusca), e 3 s de volta. */
internal fun change(from: Double, to: Double, millis: Long) = listOf(Look(from, 60_000), Look(to, millis), Look(from, 3_000))

/** Rosto que some por um minuto com o descanso em [rest] e volta com ele do outro lado; [back] ms depois, olhar para [reach]. */
internal fun absence(rest: Double, back: Long, reach: Double) =
    listOf(Look(rest, 60_000), Look(null, 60_000), Look(-rest, back), Look(reach, 3_000))

/** As condições de [readThenAnswer]: ruído, onde a pessoa lê e até onde chega de propósito. */
internal val READINGS = listOf(0.05, 0.08).flatMap { s -> listOf(0.4, 0.5).flatMap { l -> listOf(0.8, 0.85, 0.9).map { Triple(s, l, it) } } }

/** As simulações são independentes: uma por núcleo. */
internal fun <T> each(n: Int, run: (Int) -> T): List<T> = IntStream.range(0, n).parallel().mapToObj { run(it) }.toList()

/** [answerAfterRest] para o lado do desvio ([skewed]) ou para o oposto; metade com desvio para cima. A campainha é sempre CIMA. */
internal fun answerOnSide(
    seed: Int, noise: RestNoise, skewed: Boolean, reach: Double, biasStays: Boolean, config: GazeReading, bell: Boolean,
): Long? {
    val side = if (bell || seed % 2 == 0) Direction.UP else Direction.DOWN
    val up = (side == Direction.UP) == skewed
    return answerAfterRest(seed, noise.copy(bias = if (up) noise.bias else -noise.bias), side, reach, biasStays, config, bell)
}

/** Depois de [absence], a resposta para o lado do descanso antigo ([old]) ou do novo saiu? */
internal fun afterAbsence(seed: Int, back: Long, old: Boolean, config: GazeReading): Boolean {
    val rest = if (seed % 2 == 0) 0.41 else -0.41
    val reach = if ((rest > 0) == old) 1.0 else -1.0
    val r = runScript(seed, RestNoise(0.0, 0.08), absence(rest, back, reach), AppScreen.QUICK_PANEL, config, openAt = 120_000)
    return r.speeches.any { (ms, text) -> ms >= 120_000 + back && text == if (reach > 0) "Sim" else "Não" }
}

/** O descanso muda de repente, ou a pessoa lê um lado da tela: nada disso é escolha. */
internal val SURPRISES = listOf(
    "descansa em −0,41, lê em +0,4 por 1,5 s" to change(-0.41, 0.4, 1_500),
    "descansa em −0,41, lê em +0,4 por 3 s" to change(-0.41, 0.4, 3_000),
    "descansa no centro, lê em +0,4 por 3 s" to change(0.0, 0.4, 3_000),
    "o descanso muda de −0,41 para +0,41" to change(-0.41, 0.41, 20_000),
    "o descanso muda de +0,41 para −0,41" to change(0.41, -0.41, 20_000),
    "o descanso muda de −0,3 para +0,3" to change(-0.3, 0.3, 20_000),
)
