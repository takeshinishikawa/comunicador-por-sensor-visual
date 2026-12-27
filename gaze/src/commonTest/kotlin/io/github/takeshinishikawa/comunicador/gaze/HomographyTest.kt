package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomographyTest {
    private val screen = PHONE_PORTRAIT

    /** Íris de quem olha (x, y) cm por uma homografia exata (tela → íris); o denominador zera em y = [horizon]. */
    private fun iris(x: Double, y: Double, horizon: Double = 40.0): Pair<Float, Float> {
        val w = 1 - y / horizon
        return ((0.009 * x + 0.0005 * y - 0.03) / w).toFloat() to ((-0.006 * y + 0.0004 * x + 0.02) / w).toFloat()
    }

    private fun sample(t: GridTarget, horizon: Double = 40.0): GridPointSample {
        val (h, v) = iris(screen.xCm(t.xFrac).toDouble(), screen.yCm(t.yFrac).toDouble(), horizon)
        return GridPointSample(t, floatArrayOf(h, v, Float.NaN, Float.NaN), 30)
    }

    @Test
    fun recoversAnExactHomographyAwayFromTheNinePoints() {
        val m = assertNotNull(Homography.fit(GridLayouts.ninePoints().map(::sample), screen))
        for ((x, y) in listOf(1.0 to 2.0, 6.5 to 14.0, 3.0 to 9.0, -2.0 to 17.0, 9.0 to -3.0)) {
            val (h, v) = iris(x, y)
            val p = assertNotNull(m.predict(h, v))
            assertTrue(abs(p.xCm - x) < 0.01 && abs(p.yCm - y) < 0.01, "($x, $y) → $p")
        }
    }

    @Test
    fun pointAtOrBeyondTheHorizonIsNotMeasured() {
        val m = assertNotNull(Homography.fit(GridLayouts.ninePoints().map(::sample), screen))
        val nullSides = listOf(-10f, 10f).count { m.predict(0f, it) == null }
        assertTrue(nullSides == 1, "de um dos lados passa o horizonte")
        for (k in -200..200) m.predict(0f, k / 20f)?.let { p ->
            assertTrue(abs(p.xCm) < 1_000f && abs(p.yCm) < 1_000f, "número enorme: $p")
        }
        assertNull(m.predict(Float.NaN, 0f))
    }

    /** Horizonte no meio dos pontos do ajuste: o denominador troca de sinal entre eles, e não há modelo. */
    @Test
    fun horizonAmongTheFittedPointsGivesNoModel() {
        assertNull(Homography.fit(GridLayouts.ninePoints().map { sample(it, horizon = 10.0) }, screen))
    }

    @Test
    fun degeneratePointsGiveNoModel() {
        val nine = GridLayouts.ninePoints()
        fun line(noise: Float) = nine.mapIndexed { i, t ->
            GridPointSample(t, floatArrayOf(0.01f * t.xFrac + 0.02f * t.yFrac, 0.02f * t.xFrac + 0.04f * t.yFrac + noise * (i % 3 - 1), Float.NaN, Float.NaN), 30)
        }
        assertNull(Homography.fit(line(0f), screen))
        assertNull(Homography.fit(line(0.0005f), screen)) // quase colineares
        // Nuvem larga, mas só três pontos diferentes, a menos de um tremor ínfimo: não há como tirar 8 números deles.
        val three = List(9) { i ->
            val s = sample(nine[listOf(1, 3, 6)[i % 3]])
            GridPointSample(
                s.target, floatArrayOf(s.median(GridSignals.H_IRIS) + 1e-6f * (i / 3), s.median(GridSignals.V_IRIS) - 1e-6f * (i / 3 * i % 4), Float.NaN, Float.NaN), 30,
            )
        }
        assertNull(Homography.fit(three, screen))
        assertNull(Homography.fit(nine.take(7).map(::sample), screen))
        assertNull(Homography.fit(nine.map(::sample).drop(1) + GridPointSample(nine[0], FloatArray(4) { Float.NaN }, 0), screen))
    }
}
