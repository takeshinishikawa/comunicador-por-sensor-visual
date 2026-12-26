package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A leitura do app ([FIXED_CONFIG]: só a íris, sem compensação) com o repouso medido nela ([IRIS_PROFILES]) e com o queixo mais
 * baixo. **Sanidade, não evidência**, como [RestFalseSelectionTest]; tabelas em [RestTableTest.printReadings] e `printChin`.
 */
class IrisReadingTest {
    private val screens = listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE)

    /** Falas (no painel e nas frases) e campainhas (nas três telas) de [hours] horas. */
    private fun falses(hours: Int, config: GazeReading, noise: (Int) -> RestNoise, target: (RestNoise) -> (Long) -> GazeTarget? = { { null } }) =
        each(hours) { h ->
            val n = noise(h)
            val track = directions(700 + h, n, 60, config, target(n))
            screens.map { countFalse(track, it, AppSettings()) }.reduce(FalseCounts::plus)
        }.reduce(FalseCounts::plus)

    private fun alternating(noise: RestNoise): (Int) -> RestNoise = { if (it % 2 == 0) noise else noise.copy(bias = -noise.bias) }

    @Test
    fun theAppReadsTheIrisWithoutPoseCompensation() {
        for (reading in listOf(FIXED_CONFIG, CORRECTED_CONFIG)) {
            assertEquals(SignalVariant.IRIS_ONLY, reading.variant)
            assertFalse(reading.config.poseCompensation)
            assertEquals(0.5f to 0.3f, reading.config.enter to reading.config.exit)
        }
    }

    /** B (tremor largo) é **lacuna conhecida**, como na leitura anterior: aqui só se exige que fale e chame bem menos que ela. */
    @Test
    fun restMeasuredOnTheIrisKeepsItsCeilings() {
        val counts = IRIS_PROFILES.map { falses(6, FIXED_CONFIG, alternating(it)) }
        println("íris, repouso A, B, C, 6 h: $counts")
        val (a, b, c) = counts
        assertTrue(a.speeches == 0 && a.bells == 0, "A: $a")
        assertTrue(c.speeches <= 6 * 4 && c.bells == 0, "C: $c")
        val before = falses(6, BLEND_READING, alternating(A56_PROFILES[1]))
        assertTrue(b.speeches <= 0.7 * before.speeches && b.bells <= 0.7 * before.bells, "B: $before → $b")
    }

    /**
     * Queixo ~6° mais baixo, medido no A56: +0,31 na íris. Sozinho não fala nem chama nos tremores A e C (B: lacuna conhecida).
     * Na leitura anterior sobravam ~+0,8, e cada queixo baixo virava "sim".
     */
    @Test
    fun aLowerChinIsNeitherAnAnswerNorTheBell() {
        for (p in listOf(0, 2)) for (shift in listOf(CHIN, -CHIN)) {
            val c = falses(4, FIXED_CONFIG, { IRIS_PROFILES[p].copy(bias = 0.0) }) { chinDown(it, shift) }
            println("íris, queixo $shift, tremor ${"ABC"[p]}, 4 h com 240 idas: $c")
            assertTrue(c.speeches <= 4 && c.bells == 0, "${"ABC"[p]} $shift: $c")
        }
        val before = falses(2, BLEND_READING, { A56_PROFILES[0].copy(bias = 0.0) }) { chinDown(it, 0.8) }
        assertTrue(before.speeches > 120 && before.bells > 60, "antes, em 120 idas: $before")
    }

    /**
     * Com o centro 0,31 para cima, quem alcança o extremo ainda diz "sim"; "não" sai às vezes, porque o olhar para baixo só chega a
     * 0,69 do extremo e escolher pede 0,75. **Limite conhecido:** os dois lados só
     * passam de ~90% até 0,10 (tremor C) ou 0,15 (A) de deslocamento, e de ~80% até 0,2.
     */
    @Test
    fun withALowerChinBothSidesStillAnswer() {
        fun share(p: Int, shift: Double, side: Direction) = each(200) {
            answerAfterRest(700 + it, IRIS_PROFILES[p].copy(bias = 0.0), side, 1.0, false, FIXED_CONFIG, shift = shift)
        }.count { it != null && it <= 3_000 } / 200.0
        for (p in listOf(0, 2)) for (sign in listOf(1, -1)) {
            val (near, far) = if (sign > 0) Direction.UP to Direction.DOWN else Direction.DOWN to Direction.UP
            val what = "${"ABC"[p]}, para ${if (sign > 0) "cima" else "baixo"}"
            assertTrue(share(p, sign * CHIN, near) >= 0.88, "$what: do lado do deslocamento")
            assertTrue(share(p, sign * CHIN, far) >= 0.2, "$what: do outro lado")
            assertTrue(share(p, sign * 0.2, near) >= 0.92 && share(p, sign * 0.2, far) >= 0.7, "$what: a 0,2")
        }
    }

    private companion object {
        /** Deslocamento do centro vertical da íris com o queixo ~6° mais baixo (25/12/2026). */
        const val CHIN = 0.31
    }
}
