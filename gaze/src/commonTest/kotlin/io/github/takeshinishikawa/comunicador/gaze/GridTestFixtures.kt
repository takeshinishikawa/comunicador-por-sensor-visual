package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.SplitMix64
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep
import kotlin.math.sqrt

/** Tela de um celular de 6,7" em retrato (1080×2340 a ~385 dpi ≈ 7,1 × 15,4 cm), como o Galaxy A56 dos testes. */
internal val PHONE_PORTRAIT = ScreenGeometry(widthPx = 1080, heightPx = 2340, xdpi = 385f, ydpi = 385f)

/**
 * Ganho do olhar na tela, em unidades de íris normalizada por cm, a ~45 cm: raio do globo ≈ 1,2 cm, largura do olho
 * ≈ 3 cm → `1,2 / 45 / 3 ≈ 0,009`. Por isso a tela inteira (~7 cm de largura) cabe em ±0,03 de íris, perto do ruído
 * por quadro (σ 0,01 do gerador) — é o problema real da grade no celular.
 */
internal const val GAZE_PER_CM: Float = 0.009f

/** Olhar (unidades de íris) para um ponto da tela em cm; câmera acima da tela → viés para baixo ([BIAS_Y]). */
internal fun gazeAt(screen: ScreenGeometry, xCm: Float, yCm: Float): Pair<Float, Float> =
    (xCm - screen.widthCm / 2f) * GAZE_PER_CM to BIAS_Y - (yCm - screen.heightCm / 2f) * GAZE_PER_CM

/**
 * Série que olha cada alvo por [pointMillis] (roteiro do [GridCalibrationCollector]), com um **erro de fixação** por
 * alvo (σ [fixationSigmaCm], sorteado pela semente: ninguém olha exatamente o centro do alvo) além do ruído por quadro
 * do gerador. Sem piscadas.
 */
internal fun gridSeries(
    seed: Long,
    targets: List<GridTarget>,
    screen: ScreenGeometry = PHONE_PORTRAIT,
    pointMillis: Long = 1_500L,
    fixationSigmaCm: Float = 0.35f,
    irisSigma: Float = 0.01f,
    blendshapes: Boolean = true,
    /** Deslocamento constante do olhar (unidades de íris), como cabeça que escorregou depois da calibração. */
    gazeOffsetX: Float = 0f,
    gazeOffsetY: Float = 0f,
): List<FaceFeatures> {
    val rng = SplitMix64(seed * 31L + 7L)
    // Alvo por 1 quadro a mais que o coletor: o quadro que fecha cada alvo ainda olha para ele.
    val steps = targets.map { t ->
        val fx = (fixationSigmaCm * rng.nextGaussian()).toFloat()
        val fy = (fixationSigmaCm * rng.nextGaussian()).toFloat()
        val (gx, gy) = gazeAt(screen, screen.xCm(t.xFrac) + fx, screen.yCm(t.yFrac) + fy)
        TargetStep(gx + gazeOffsetX, gy + gazeOffsetY, pointMillis + 67L)
    }
    return SyntheticSeries.generate(
        SyntheticParams(
            seed = seed, durationMillis = steps.sumOf { it.durationMillis }, targets = steps, blinksPerMinute = 0.0,
            irisSigmaX = irisSigma, irisSigmaY = irisSigma, blendshapes = blendshapes,
        ),
    ).toList()
}

/**
 * Retrato com a câmera acima da tela (achado do A56): olhando para a metade de baixo, a pálpebra cobre a íris — o
 * vertical **da íris** perde ganho ([gain]) e ganha tremor ([extraSigma]); os blendshapes não mudam. Ilustração da
 * hipótese, não modelo validado.
 */
internal fun portraitLid(frames: List<FaceFeatures>, seed: Long, gain: Float = 0.4f, extraSigma: Float = 0.006f): List<FaceFeatures> {
    val rng = SplitMix64(seed * 131L + 3L)
    return frames.map { f ->
        if (!f.facePresent) return@map f
        fun lid(y: Float): Float = if (y >= BIAS_Y) y else BIAS_Y + (y - BIAS_Y) * gain + (extraSigma * rng.nextGaussian()).toFloat()
        f.copy(irisLeftY = lid(f.irisLeftY), irisRightY = lid(f.irisRightY))
    }
}

/** Centros das 12 células de uma grade 3×4 (colunas × linhas) em frações da tela. */
internal val GRID_3X4_CENTERS: List<GridTarget> =
    (0 until 4).flatMap { r -> (0 until 3).map { c -> GridTarget((c + 0.5f) / 3f, (r + 0.5f) / 4f) } }

internal fun collectGrid(
    frames: List<FaceFeatures>,
    targets: List<GridTarget>,
    neutralOpenness: Float = Float.NaN,
    neutralBlink: Float = Float.NaN,
    config: GridCalibrationCollector.Config = GridCalibrationCollector.Config(),
): GridCalibrationCollector {
    val c = GridCalibrationCollector(targets, config, neutralOpenness, neutralBlink)
    frames.forEach(c::onFrame)
    return c
}

/**
 * Erro do [model] numa série de teste ([gridSeries] com [targets]): por alvo, mediana das previsões por quadro
 * (depois de 300 ms) contra o centro do alvo. [meanCm]/[maxCm] = sobre os alvos; [perFrameCm] = média do erro de cada
 * quadro (o que o usuário veria sem filtro).
 */
internal class GridError(val meanCm: Double, val maxCm: Double, val perFrameCm: Double)

internal fun gridError(model: CalibrationModel, frames: List<FaceFeatures>, targets: List<GridTarget>, pointMillis: Long = 1_500L): GridError {
    val stepNanos = (pointMillis + 67L) * 1_000_000L
    val t0 = frames.first().tsNanos
    var sum = 0.0
    var max = 0.0
    var frameSum = 0.0
    var frameN = 0
    targets.forEachIndexed { i, t ->
        val tx = model.screen.xCm(t.xFrac).toDouble()
        val ty = model.screen.yCm(t.yFrac).toDouble()
        val xs = ArrayList<Double>()
        val ys = ArrayList<Double>()
        for (f in frames) {
            val rel = f.tsNanos - t0 - i * stepNanos
            if (rel < 300_000_000L || rel >= stepNanos) continue
            val p = model.predict(f) ?: continue
            xs += p.xCm.toDouble()
            ys += p.yCm.toDouble()
            frameSum += dist(p.xCm - tx, p.yCm - ty)
            frameN++
        }
        val e = dist(median(xs) - tx, median(ys) - ty)
        sum += e
        if (e > max) max = e
    }
    return GridError(sum / targets.size, max, frameSum / frameN)
}

private fun dist(dx: Double, dy: Double): Double = sqrt(dx * dx + dy * dy)

private fun median(v: List<Double>): Double {
    val s = v.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
}

/** Duas casas decimais, igual em toda plataforma (sem `String.format`). */
internal fun cm(v: Double): String {
    val r = kotlin.math.round(v * 100.0).toLong()
    val frac = (r % 100).toString().padStart(2, '0')
    return "${r / 100}.$frac"
}
