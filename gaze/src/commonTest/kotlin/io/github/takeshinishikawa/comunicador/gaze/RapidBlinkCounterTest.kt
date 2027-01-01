package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RapidBlinkCounterTest {
    private val calibration = collect(calibrationSeries(seed = 7L)).result!!

    /** Quadros de [fps] por [totalMillis]; [closed] = trechos (começo, fim) de olho fechado, em ms; [lost] = sem rosto. */
    private fun frames(totalMillis: Long, closed: List<LongRange>, fps: Int = 50, lost: LongRange = LongRange.EMPTY): List<FaceFeatures> =
        (0..totalMillis * fps / 1_000).map { i ->
            val t = i * 1_000_000_000L / fps
            when {
                t / 1_000_000 in lost -> FaceFeatures.noFace(t)
                closed.any { t >= it.first * 1_000_000 && t < it.last * 1_000_000 } -> face(t, open = 0.02f, blink = 0.9f)
                else -> face(t)
            }
        }

    /** [n] piscadas de [hold] ms, uma a cada [every] ms, a partir de [from]. */
    private fun blinks(n: Int, from: Long = 1_500, hold: Long = 160, every: Long = 400) =
        List(n) { from + it * every..from + it * every + hold }

    private fun count(frames: List<FaceFeatures>, counter: RapidBlinkCounter = RapidBlinkCounter(calibration)) = frames.mapNotNull(counter::update)

    private fun rules(closed: List<LongRange>, fps: Int = 50, lost: LongRange = LongRange.EMPTY) =
        count(frames(8_000, closed, fps, lost)).map { it.rule }

    @Test
    fun onlyTheExactTotalCounts() {
        for (fps in listOf(15, 24, 28, 50)) {
            assertEquals(emptyList(), rules(blinks(2), fps), "2 a $fps")
            assertEquals(listOf(BlinkRule.THREE), rules(blinks(3), fps), "3 a $fps")
            assertEquals(listOf(BlinkRule.FOUR), rules(blinks(4), fps), "4 a $fps")
            assertEquals(emptyList(), rules(blinks(5), fps), "5 a $fps")
        }
        val s = count(frames(8_000, blinks(3))).single()
        assertEquals(1_500_000_000L, s.startNanos)
        assertEquals(2_460_000_000L + 1_000_000_000L, s.confirmedNanos, "1 s depois de reabrir")
    }

    @Test
    fun withoutCalibrationTheFixedLimitsStillCount() {
        assertEquals(listOf(BlinkRule.FOUR), count(frames(8_000, blinks(4)), RapidBlinkCounter(null as DirectionCalibration?)).map { it.rule })
    }

    @Test
    fun windowGoesFromTheFirstStartToTheLastStart() {
        assertEquals(listOf(BlinkRule.THREE), rules(listOf(1_500L..1_700L, 2_000L..2_200L, 3_000L..3_200L)))
        assertEquals(emptyList(), rules(listOf(1_500L..1_700L, 2_000L..2_200L, 3_020L..3_220L)))
        assertEquals(listOf(BlinkRule.FOUR), rules(listOf(1_500L..1_700L, 2_000L..2_200L, 2_800L..3_000L, 3_500L..3_700L)))
        assertEquals(emptyList(), rules(listOf(1_500L..1_700L, 2_000L..2_200L, 2_800L..3_000L, 3_520L..3_720L)))
    }

    @Test
    fun aLongClosureCancelsAndTheQuietTimeRestarts() {
        assertEquals(listOf(BlinkRule.THREE), rules(blinks(3, hold = 400, every = 600)), "400 ms ainda valem")
        assertEquals(emptyList(), rules(blinks(3, hold = 420, every = 600)))
        // Uma longa e logo três boas: sem 1 s aberto entre elas, não contam; com 1 s, contam.
        assertEquals(emptyList(), rules(listOf(1_500L..2_100L) + blinks(3, from = 2_900)))
        assertEquals(listOf(BlinkRule.THREE), rules(listOf(1_500L..2_100L) + blinks(3, from = 3_140)))
    }

    @Test
    fun aSecondOfOpenEyesIsNeededBeforeAndAfter() {
        assertEquals(emptyList(), rules(blinks(3, from = 800)), "antes: só 0,8 s vistos")
        assertEquals(emptyList(), rules(blinks(2) + listOf(2_900L..3_060L, 3_900L..4_060L, 4_900L..5_060L)), "piscadas a menos de 1 s: janela longa")
        // A 4ª fecha exatamente no quadro em que o 1 s acabaria: a série de 3 não se confirma ali.
        val late = count(frames(8_000, blinks(3, every = 300) + listOf(3_260L..3_420L)))
        assertEquals(listOf(BlinkRule.FOUR), late.map { it.rule })
        // Ainda fechado no fim do 1 s, e por mais de 400 ms: nenhuma.
        assertEquals(emptyList(), rules(blinks(3, every = 300) + listOf(3_100L..3_700L)))
    }

    @Test
    fun faceLossCancels() {
        assertEquals(emptyList(), rules(blinks(4), lost = 1_700L..1_800L), "no meio")
        assertEquals(emptyList(), rules(blinks(3), lost = 2_600L..2_700L), "no 1 s depois")
        assertEquals(listOf(BlinkRule.THREE), rules(blinks(3, from = 2_800), lost = 1_600L..1_700L), "voltou há mais de 1 s")
    }

    @Test
    fun repeatedAndLateFramesDoNotCountTwice() {
        val series = frames(8_000, blinks(3))
        val noisy = series.flatMapIndexed { i, f -> if (i < 5) listOf(f) else listOf(f, f, series[i - 5]) }
        val clean = RapidBlinkCounter(calibration)
        val dirty = RapidBlinkCounter(calibration)
        assertEquals(count(series, clean), count(noisy, dirty))
        assertEquals(3, dirty.closures)
        assertEquals(clean.closures, dirty.closures)
    }

    @Test
    fun aHoleBetweenFramesCancels() {
        // Câmera parada por 0,4 s: uma piscada pode ter ficado escondida.
        val series = frames(8_000, blinks(3)).filterNot { it.tsNanos / 1_000_000 in 2_600L..3_000L }
        assertEquals(emptyList(), count(series))
        assertTrue(count(frames(8_000, blinks(3)).filterNot { it.tsNanos / 1_000_000 in 2_600L..2_800L }).isNotEmpty(), "0,2 s é só atraso")
    }

    @Test
    fun configIsValidated() {
        assertFailsWith<IllegalArgumentException> { RapidBlinkCounter.Config(maxClosureMillis = 0) }
        assertFailsWith<IllegalArgumentException> { RapidBlinkCounter.Config(quietMillis = 0) }
        assertFailsWith<IllegalArgumentException> { RapidBlinkCounter.Config(threeWindowMillis = 2_500) }
        assertFailsWith<IllegalArgumentException> {
            RapidBlinkCounter(LongBlinkDetector(calibration, LongBlinkDetector.Config(gapToleranceMillis = 100)))
        }
    }
}
