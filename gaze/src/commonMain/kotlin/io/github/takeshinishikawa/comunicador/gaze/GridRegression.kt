package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.ScreenPoint
import kotlin.math.sqrt

/**
 * Geometria da tela para converter frações/pixels em cm (densidade física do aparelho: `xdpi`/`ydpi` do Android).
 * Origem no canto superior esquerdo, como [ScreenPoint].
 */
data class ScreenGeometry(val widthPx: Int, val heightPx: Int, val xdpi: Float, val ydpi: Float) {
    init {
        require(widthPx > 0 && heightPx > 0) { "tamanho da tela inválido" }
        require(xdpi > 0f && ydpi > 0f) { "dpi inválido" }
    }

    val widthCm: Float get() = widthPx / xdpi * CM_PER_INCH
    val heightCm: Float get() = heightPx / ydpi * CM_PER_INCH

    fun xCm(xFrac: Float): Float = xFrac * widthCm
    fun yCm(yFrac: Float): Float = yFrac * heightCm

    companion object {
        const val CM_PER_INCH: Float = 2.54f
    }
}

/**
 * Modelo da grade de **uma variante** (TK-062): regressão ridge dos sinais ([GridSignals.indicesFor]) para a posição na
 * tela em cm, com o erro estimado por *leave-one-out* ([looMeanErrorCm]) e o deslocamento da correção de deriva
 * ([offsetXCm]/[offsetYCm], TK-063). Imutável; [withOffset] cria outro modelo com os mesmos coeficientes.
 *
 * [predict] não aloca além do [ScreenPoint] devolvido (buffers próprios do modelo): uma thread por modelo.
 */
class CalibrationModel internal constructor(
    val variant: SignalVariant,
    /** Grau do polinômio escolhido (1 ou 2). */
    val degree: Int,
    /** Regularização usada (fixa por grau, ver [GridRegression.Config]). */
    val lambda: Double,
    /** Pontos de calibração usados no ajuste. */
    val points: Int,
    /** Erro médio (distância euclidiana, cm) do LOO do grau escolhido: é o erro estimado do modelo. */
    val looMeanErrorCm: Float,
    /** Maior erro (cm) do LOO do grau escolhido. */
    val looMaxErrorCm: Float,
    /** Erro médio do LOO de cada grau avaliado (só o 1º grau com menos de [GridRegression.Config.minPointsForDegree2]). */
    val looMeanErrorByDegree: Map<Int, Float>,
    val screen: ScreenGeometry,
    val offsetXCm: Float,
    val offsetYCm: Float,
    private val fit: RidgeFit,
) {
    private val indices = GridSignals.indicesFor(variant)
    private val signals = FloatArray(GridSignals.COUNT)
    private val raw = DoubleArray(indices.size)
    private val scratch = fit.newScratch()

    /** Posição estimada (cm) para um quadro; `null` sem rosto ou com sinal da variante ausente. */
    fun predict(f: FaceFeatures): ScreenPoint? {
        if (!f.facePresent) return null
        GridSignals.read(f, signals)
        return predictSignals(signals)
    }

    /** Posição estimada para as medianas de um ponto colhido; `null` se faltar sinal da variante. */
    fun predict(sample: GridPointSample): ScreenPoint? {
        for (i in 0 until GridSignals.COUNT) signals[i] = sample.median(i)
        return predictSignals(signals)
    }

    /** Posição estimada para sinais nos índices de [GridSignals]; `null` se faltar sinal da variante. */
    fun predictSignals(values: FloatArray): ScreenPoint? {
        for (k in indices.indices) {
            val v = values[indices[k]]
            if (v.isNaN()) return null
            raw[k] = v.toDouble()
        }
        fit.predict(raw, scratch)
        return ScreenPoint(
            (scratch.outX + offsetXCm).toFloat(),
            (scratch.outY + offsetYCm).toFloat(),
            looMeanErrorCm,
        )
    }

    /** Mesmo modelo com o deslocamento da deriva trocado para ([dxCm], [dyCm]) (absoluto, não somado). */
    fun withOffset(dxCm: Float, dyCm: Float): CalibrationModel = CalibrationModel(
        variant, degree, lambda, points, looMeanErrorCm, looMaxErrorCm, looMeanErrorByDegree, screen, dxCm, dyCm, fit,
    )

    override fun toString(): String =
        "CalibrationModel($variant, grau=$degree, pontos=$points, erroLooCm=$looMeanErrorCm, maxLooCm=$looMaxErrorCm, " +
            "porGrau=$looMeanErrorByDegree, desloc=($offsetXCm, $offsetYCm))"
}

/**
 * Calibração da grade nas **duas variantes**, ajustadas sobre as **mesmas amostras** (arquitetura §3 "Duas
 * variantes"). [blendshapes] `null` se a coleta não teve blendshapes em todos os pontos. Guarda também o neutro de olho
 * aberto da coleta (para a coleta de 1 ponto da deriva rejeitar olho fechado pelo mesmo critério).
 */
data class GridCalibration(
    val blendshapes: CalibrationModel?,
    val irisOnly: CalibrationModel,
    val neutralOpenness: Float = Float.NaN,
    val neutralBlink: Float = Float.NaN,
) {
    fun forVariant(variant: SignalVariant): CalibrationModel? = when (variant) {
        SignalVariant.BLENDSHAPES -> blendshapes
        SignalVariant.IRIS_ONLY -> irisOnly
    }

    /** Variante principal: com blendshapes quando houver. */
    val primaryVariant: SignalVariant get() = if (blendshapes != null) SignalVariant.BLENDSHAPES else SignalVariant.IRIS_ONLY
}

/**
 * Ajuste da grade (TK-062; arquitetura §3 "Grade"; ADR-003): **ridge** dos sinais para (x, y) em cm.
 *
 * - **Grau:** 1º grau sempre avaliado; 2º grau (quadrados e produtos dos sinais) só com ≥
 *   [Config.minPointsForDegree2] pontos (9). O *leave-one-out* decide: o 2º grau só vence se o erro LOO médio cair pelo
 *   menos [Config.degree2MinImprovement] (10%) — menos parâmetros em caso de dúvida.
 * - **Regularização fixa** ([Config.lambdaDegree1] = 0,01; [Config.lambdaDegree2] = 0,1), não escolhida por LOO: com 5
 *   pontos, escolher λ pelo próprio LOO sobreajusta a escolha e deixa o erro estimado otimista. Os termos são
 *   padronizados (média 0, desvio 1 nos pontos de treino) e a penalidade é `λ·n·‖β‖²` (intercepto livre), então λ é
 *   adimensional: em direções ortogonais encolhe ~λ/(1+λ) (1% no 1º grau). Serve para estabilizar sinais quase
 *   colineares (íris e `eyeLook*` medem o mesmo olhar na variante com blendshapes) e o 2º grau com poucos pontos.
 * - **Erro estimado** = erro médio do LOO do grau escolhido (cada ponto previsto por um modelo ajustado sem ele, com
 *   padronização refeita no fold). Com 5 pontos o LOO de um canto é **extrapolação**: tende a ser pessimista. Mede
 *   contra o alvo, então inclui o erro de fixação de cada ponto colhido (quem olhou ao lado do alvo), como o erro real
 *   de acerto de célula.
 *
 * Aritmética em `Double`, sistemas ≤ 15×15 por Cholesky; tudo determinístico.
 */
object GridRegression {
    data class Config(
        val lambdaDegree1: Double = 0.01,
        val lambdaDegree2: Double = 0.1,
        val minPointsForDegree2: Int = 9,
        val degree2MinImprovement: Double = 0.10,
    ) {
        init {
            require(lambdaDegree1 > 0.0 && lambdaDegree2 > 0.0) { "λ deve ser > 0" }
            require(minPointsForDegree2 >= MIN_POINTS) { "minPointsForDegree2 pequeno demais" }
            require(degree2MinImprovement in 0.0..1.0) { "degree2MinImprovement fora de 0..1" }
        }
    }

    /** Mínimo de pontos para ajustar com LOO (cada fold treina com ≥ 3). */
    const val MIN_POINTS: Int = 4

    /** Ajusta as duas variantes sobre as mesmas [samples]; `null` se nem a variante só íris puder ser ajustada. */
    fun fitBoth(
        samples: List<GridPointSample>,
        screen: ScreenGeometry,
        config: Config = Config(),
        neutralOpenness: Float = Float.NaN,
        neutralBlink: Float = Float.NaN,
    ): GridCalibration? {
        val iris = fit(samples, screen, SignalVariant.IRIS_ONLY, config) ?: return null
        val blend = fit(samples, screen, SignalVariant.BLENDSHAPES, config)
        return GridCalibration(blend, iris, neutralOpenness, neutralBlink)
    }

    /** Ajusta a [variant]; `null` com menos de [MIN_POINTS] pontos ou se algum ponto não tiver os sinais da variante. */
    fun fit(samples: List<GridPointSample>, screen: ScreenGeometry, variant: SignalVariant, config: Config = Config()): CalibrationModel? {
        if (samples.size < MIN_POINTS || samples.any { !it.hasVariant(variant) }) return null
        val idx = GridSignals.indicesFor(variant)
        val rows = Array(samples.size) { i -> DoubleArray(idx.size) { k -> samples[i].median(idx[k]).toDouble() } }
        val xs = DoubleArray(samples.size) { screen.xCm(samples[it].target.xFrac).toDouble() }
        val ys = DoubleArray(samples.size) { screen.yCm(samples[it].target.yFrac).toDouble() }

        val degrees = if (samples.size >= config.minPointsForDegree2) listOf(1, 2) else listOf(1)
        val loo = degrees.associateWith { d -> leaveOneOut(rows, xs, ys, d, lambdaFor(d, config)) ?: return null }
        val d1 = loo.getValue(1)
        val d2 = loo[2]
        val degree = if (d2 != null && d2.mean < d1.mean * (1.0 - config.degree2MinImprovement)) 2 else 1
        val chosen = loo.getValue(degree)
        val lambda = lambdaFor(degree, config)
        val fit = RidgeFit.fit(rows, xs, ys, rows.indices.toList(), degree, lambda) ?: return null
        return CalibrationModel(
            variant = variant,
            degree = degree,
            lambda = lambda,
            points = samples.size,
            looMeanErrorCm = chosen.mean.toFloat(),
            looMaxErrorCm = chosen.max.toFloat(),
            looMeanErrorByDegree = loo.mapValues { it.value.mean.toFloat() },
            screen = screen,
            offsetXCm = 0f,
            offsetYCm = 0f,
            fit = fit,
        )
    }

    private fun lambdaFor(degree: Int, config: Config): Double = if (degree == 1) config.lambdaDegree1 else config.lambdaDegree2

    private class LooError(val mean: Double, val max: Double)

    private fun leaveOneOut(rows: Array<DoubleArray>, xs: DoubleArray, ys: DoubleArray, degree: Int, lambda: Double): LooError? {
        var sum = 0.0
        var max = 0.0
        for (out in rows.indices) {
            val train = rows.indices.filter { it != out }
            val fit = RidgeFit.fit(rows, xs, ys, train, degree, lambda) ?: return null
            val s = fit.newScratch()
            fit.predict(rows[out], s)
            val dx = s.outX - xs[out]
            val dy = s.outY - ys[out]
            val e = sqrt(dx * dx + dy * dy)
            sum += e
            if (e > max) max = e
        }
        return LooError(sum / rows.size, max)
    }
}

/**
 * Ridge com padronização (interno). Sinais brutos → padronizados (média/desvio do treino) → termos do polinômio
 * (lineares; no 2º grau também quadrados e produtos dois a dois) → termos padronizados de novo → β de
 * `(ZᵀZ + λ·n·I) β = Zᵀ(y − ȳ)` para x e y (mesma matriz), intercepto = média de y.
 */
internal class RidgeFit private constructor(
    private val k: Int,
    private val degree: Int,
    private val rawMean: DoubleArray,
    private val rawScale: DoubleArray,
    private val termMean: DoubleArray,
    private val termScale: DoubleArray,
    private val betaX: DoubleArray,
    private val betaY: DoubleArray,
    private val interceptX: Double,
    private val interceptY: Double,
) {
    class Scratch(k: Int, p: Int) {
        val z = DoubleArray(k)
        val t = DoubleArray(p)
        var outX = 0.0
        var outY = 0.0
    }

    fun newScratch(): Scratch = Scratch(k, termMean.size)

    fun predict(raw: DoubleArray, s: Scratch) {
        for (i in 0 until k) s.z[i] = (raw[i] - rawMean[i]) / rawScale[i]
        terms(s.z, k, degree, s.t)
        var x = interceptX
        var y = interceptY
        for (j in termMean.indices) {
            val zt = (s.t[j] - termMean[j]) / termScale[j]
            x += betaX[j] * zt
            y += betaY[j] * zt
        }
        s.outX = x
        s.outY = y
    }

    companion object {
        private const val TINY = 1e-12

        fun termCount(k: Int, degree: Int): Int = if (degree == 1) k else k + k + k * (k - 1) / 2

        /** Termos do polinômio de [z] em [out]: z_i; no 2º grau também z_i² e z_i·z_j (i < j). */
        fun terms(z: DoubleArray, k: Int, degree: Int, out: DoubleArray) {
            for (i in 0 until k) out[i] = z[i]
            if (degree == 1) return
            var j = k
            for (i in 0 until k) out[j++] = z[i] * z[i]
            for (a in 0 until k) for (b in a + 1 until k) out[j++] = z[a] * z[b]
        }

        /** Ajusta com as linhas [train]; `null` se o sistema não for positivo definido (não ocorre com λ > 0). */
        fun fit(rows: Array<DoubleArray>, xs: DoubleArray, ys: DoubleArray, train: List<Int>, degree: Int, lambda: Double): RidgeFit? {
            val n = train.size
            val k = rows[0].size
            val rawMean = DoubleArray(k)
            val rawScale = DoubleArray(k)
            standardize(n, k, { r, c -> rows[train[r]][c] }, rawMean, rawScale)

            val p = termCount(k, degree)
            val z = DoubleArray(k)
            val t = Array(n) { DoubleArray(p) }
            for (r in 0 until n) {
                val row = rows[train[r]]
                for (c in 0 until k) z[c] = (row[c] - rawMean[c]) / rawScale[c]
                terms(z, k, degree, t[r])
            }
            val termMean = DoubleArray(p)
            val termScale = DoubleArray(p)
            standardize(n, p, { r, c -> t[r][c] }, termMean, termScale)
            for (r in 0 until n) for (c in 0 until p) t[r][c] = (t[r][c] - termMean[c]) / termScale[c]

            var meanX = 0.0
            var meanY = 0.0
            for (r in train) {
                meanX += xs[r]
                meanY += ys[r]
            }
            meanX /= n
            meanY /= n

            val a = DoubleArray(p * p)
            val bx = DoubleArray(p)
            val by = DoubleArray(p)
            for (r in 0 until n) {
                val tr = t[r]
                val cx = xs[train[r]] - meanX
                val cy = ys[train[r]] - meanY
                for (i in 0 until p) {
                    bx[i] += tr[i] * cx
                    by[i] += tr[i] * cy
                    for (j in 0 until p) a[i * p + j] += tr[i] * tr[j]
                }
            }
            for (i in 0 until p) a[i * p + i] += lambda * n
            if (!choleskySolve(a, p, bx, by)) return null
            return RidgeFit(k, degree, rawMean, rawScale, termMean, termScale, bx, by, meanX, meanY)
        }

        /** Média e desvio (populacional) por coluna; coluna constante fica com desvio 1 (vira 0 depois de centrar). */
        private inline fun standardize(n: Int, cols: Int, get: (Int, Int) -> Double, mean: DoubleArray, scale: DoubleArray) {
            for (c in 0 until cols) {
                var m = 0.0
                for (r in 0 until n) m += get(r, c)
                m /= n
                var v = 0.0
                for (r in 0 until n) {
                    val d = get(r, c) - m
                    v += d * d
                }
                val sd = sqrt(v / n)
                mean[c] = m
                scale[c] = if (sd > TINY) sd else 1.0
            }
        }

        /** Resolve `A x = b` (A simétrica positiva definida p×p, linha a linha) para [b1] e [b2], no lugar; a diagonal de [a] fica com os pivôs. */
        internal fun choleskySolve(a: DoubleArray, p: Int, b1: DoubleArray, b2: DoubleArray): Boolean {
            for (j in 0 until p) {
                var d = a[j * p + j]
                for (m in 0 until j) d -= a[j * p + m] * a[j * p + m]
                if (d <= 0.0) return false
                val l = sqrt(d)
                a[j * p + j] = l
                for (i in j + 1 until p) {
                    var s = a[i * p + j]
                    for (m in 0 until j) s -= a[i * p + m] * a[j * p + m]
                    a[i * p + j] = s / l
                }
            }
            for (b in arrayOf(b1, b2)) {
                for (i in 0 until p) {
                    var s = b[i]
                    for (m in 0 until i) s -= a[i * p + m] * b[m]
                    b[i] = s / a[i * p + i]
                }
                for (i in p - 1 downTo 0) {
                    var s = b[i]
                    for (m in i + 1 until p) s -= a[m * p + i] * b[m]
                    b[i] = s / a[i * p + i]
                }
            }
            return true
        }
    }
}

/**
 * Correção de deriva por 1 ponto (TK-063; RF-07; arquitetura §3 "Deriva"). Com as medianas de **um** ponto colhido de
 * novo (ex.: o centro, por um [GridCalibrationCollector] de 1 alvo com o neutro da calibração), desloca o modelo para a
 * previsão desse ponto cair no alvo: `deslocamento novo = deslocamento atual + (alvo − previsão atual)`. Só translação
 * (corrige a cabeça que escorregou ou o celular que mexeu um pouco; mudança de postura grande pede recalibrar). O ponto
 * herda o erro de fixação daquele único olhar: a meta da TK-063 (≤ 1,2 × o erro original) só vale na média, e o critério
 * da TK-064 é absoluto ([GridCriteria]: erro corrigido ≤ meia célula).
 */
object DriftCorrection {
    /** Modelo deslocado; `null` se a [sample] não tiver os sinais da variante. */
    fun correct(model: CalibrationModel, sample: GridPointSample): CalibrationModel? {
        val p = model.predict(sample) ?: return null
        val dx = model.screen.xCm(sample.target.xFrac) - p.xCm
        val dy = model.screen.yCm(sample.target.yFrac) - p.yCm
        return model.withOffset(model.offsetXCm + dx, model.offsetYCm + dy)
    }

    /**
     * Correção com **várias fixações** ([samples]; TK-064): média dos deslocamentos pedidos por cada uma. O erro de
     * fixação é independente em cada olhar, então a média de n reduz esse viés em ~√n. `null` se alguma não tiver os
     * sinais da variante ou se a lista for vazia.
     */
    fun correct(model: CalibrationModel, samples: List<GridPointSample>): CalibrationModel? {
        if (samples.isEmpty()) return null
        var dx = 0f
        var dy = 0f
        for (s in samples) {
            val one = correct(model, s) ?: return null
            dx += one.offsetXCm
            dy += one.offsetYCm
        }
        return model.withOffset(dx / samples.size, dy / samples.size)
    }

    /** As duas variantes com o mesmo ponto; variante sem os sinais na [sample] fica como estava. */
    fun correct(calibration: GridCalibration, sample: GridPointSample): GridCalibration = calibration.copy(
        blendshapes = calibration.blendshapes?.let { correct(it, sample) ?: it },
        irisOnly = correct(calibration.irisOnly, sample) ?: calibration.irisOnly,
    )
}
