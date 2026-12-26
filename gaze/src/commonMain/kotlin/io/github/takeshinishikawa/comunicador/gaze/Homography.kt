package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.ScreenPoint
import kotlin.math.sqrt

/**
 * Homografia da íris para a tela em cm (TK-227): 8 números por mínimos quadrados, com os dados centrados e escalados. Ajusta a
 * perspectiva entre o plano da íris e o da tela, mas não sabe da cabeça: se ela anda, erra como a regressão.
 */
class Homography private constructor(private val h: DoubleArray, private val from: Frame, private val to: Frame) {
    /** Centro e escala (a mesma nos dois eixos, para uma nuvem achatada continuar achatada). */
    private class Frame(val cx: Double, val cy: Double, val scale: Double)

    /** Posição para a íris ([irisH], [irisV]); `null` perto do horizonte, além dele ou sem íris: alvo não medido, nunca um número enorme. */
    fun predict(irisH: Float, irisV: Float): ScreenPoint? {
        val u = (irisH - from.cx) / from.scale
        val v = (irisV - from.cy) / from.scale
        val w = depth(h, u, v)
        if (!(w >= MIN_DEPTH)) return null // NaN também cai aqui
        val x = (h[0] * u + h[1] * v + h[2]) / w
        val y = (h[3] * u + h[4] * v + h[5]) / w
        return ScreenPoint((x * to.scale + to.cx).toFloat(), (y * to.scale + to.cy).toFloat(), Float.NaN)
    }

    companion object {
        private const val N = 8

        /** Denominador mínimo (vale 1 no centro dos pontos do ajuste, e tem o mesmo sinal em todos eles). */
        private const val MIN_DEPTH = 0.1

        /** Menor largura aceita da nuvem da íris, em frações do comprimento: abaixo disso os pontos estão quase numa reta. */
        private const val MIN_FLATNESS = 0.1
        private const val MIN_PIVOT_RATIO = 1e-3

        /** `null` com menos de 8 pontos, sem íris em algum deles, com pontos quase colineares ou sistema mal condicionado. */
        fun fit(samples: List<GridPointSample>, screen: ScreenGeometry): Homography? {
            val n = samples.size
            if (n < N || samples.any { !it.hasVariant(SignalVariant.IRIS_ONLY) }) return null
            val u = DoubleArray(n) { samples[it].median(GridSignals.H_IRIS).toDouble() }
            val v = DoubleArray(n) { samples[it].median(GridSignals.V_IRIS).toDouble() }
            val x = DoubleArray(n) { screen.xCm(samples[it].target.xFrac).toDouble() }
            val y = DoubleArray(n) { screen.yCm(samples[it].target.yFrac).toDouble() }
            val from = normalize(u, v) ?: return null
            val to = normalize(x, y) ?: return null

            // x·(g·u + h·v + 1) = a·u + b·v + c, e o mesmo para y: linear nos 8 números.
            val ata = DoubleArray(N * N)
            val atb = DoubleArray(N)
            for (i in 0 until n) {
                accumulate(ata, atb, doubleArrayOf(u[i], v[i], 1.0, 0.0, 0.0, 0.0, -x[i] * u[i], -x[i] * v[i]), x[i])
                accumulate(ata, atb, doubleArrayOf(0.0, 0.0, 0.0, u[i], v[i], 1.0, -y[i] * u[i], -y[i] * v[i]), y[i])
            }
            if (!RidgeFit.choleskySolve(ata, N, atb, DoubleArray(N))) return null
            val pivots = DoubleArray(N) { ata[it * N + it] }
            if (!(pivots.min() >= MIN_PIVOT_RATIO * pivots.max())) return null
            if ((0 until n).any { !(depth(atb, u[it], v[it]) >= MIN_DEPTH) }) return null
            return Homography(atb, from, to)
        }

        private fun depth(h: DoubleArray, u: Double, v: Double): Double = h[6] * u + h[7] * v + 1.0

        /** Centra e escala [a] e [b] no lugar; `null` se a nuvem for quase uma reta. */
        private fun normalize(a: DoubleArray, b: DoubleArray): Frame? {
            val ca = a.average()
            val cb = b.average()
            var aa = 0.0
            var bb = 0.0
            var ab = 0.0
            for (i in a.indices) {
                aa += (a[i] - ca) * (a[i] - ca)
                bb += (b[i] - cb) * (b[i] - cb)
                ab += (a[i] - ca) * (b[i] - cb)
            }
            val half = sqrt((aa - bb) * (aa - bb) / 4 + ab * ab)
            val long = (aa + bb) / 2 + half
            val short = (aa + bb) / 2 - half
            if (!(long > 0.0) || !(short >= MIN_FLATNESS * MIN_FLATNESS * long)) return null
            val scale = sqrt((aa + bb) / 2 / a.size)
            for (i in a.indices) {
                a[i] = (a[i] - ca) / scale
                b[i] = (b[i] - cb) / scale
            }
            return Frame(ca, cb, scale)
        }

        private fun accumulate(ata: DoubleArray, atb: DoubleArray, row: DoubleArray, value: Double) {
            for (i in 0 until N) {
                atb[i] += row[i] * value
                for (j in 0 until N) ata[i * N + j] += row[i] * row[j]
            }
        }
    }
}
