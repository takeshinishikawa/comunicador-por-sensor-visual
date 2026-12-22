package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LongBlinkTrialTest {
    private val calibration = collect(calibrationSeries(seed = 7L)).result!!

    private fun ts(i: Int): Long = i * 1_000_000_000L / 30

    private val config = LongBlinkTrial.Config(naturalMillis = 60_000, intentionalCount = 6)

    /**
     * Pessoa simulada em malha fechada a 30 fps. Natural: piscada de 200 ms a cada 4 s e uma longa (1,2 s) aos 30 s.
     * Intencional: 300 ms depois de cada pedido fecha os olhos por 1,2 s, exceto no pedido [ignoreCue]; no descanso
     * antes do pedido [blinkInRestBeforeCue] faz uma piscada longa por engano (1,5 s depois do início do descanso, fora
     * do refratário).
     */
    private fun simulate(
        trial: LongBlinkTrial,
        ignoreCue: Int = 3,
        blinkInRestBeforeCue: Int = 5,
        maxFrames: Int = 30 * 300,
    ): Int {
        var closeUntil = -1
        var cueSeen = 0
        var restBlinkDone = false
        var restFrames = 0
        var plannedCloseAt = -1
        var i = 0
        while (i < maxFrames && trial.phase != LongBlinkTrial.Phase.DONE) {
            val phase = trial.phase
            if (phase == LongBlinkTrial.Phase.NATURAL) {
                val ms = i * 1000 / 30
                val inNatural = ms % 4_000 in 1_000 until 1_200 || ms in 30_000 until 31_200
                if (inNatural) closeUntil = i + 1
            }
            if (phase == LongBlinkTrial.Phase.CUE && trial.cueIndex != cueSeen) {
                cueSeen = trial.cueIndex
                if (cueSeen != ignoreCue) plannedCloseAt = i + 9
            }
            if (phase == LongBlinkTrial.Phase.REST) restFrames++ else restFrames = 0
            if (phase == LongBlinkTrial.Phase.REST && cueSeen == blinkInRestBeforeCue - 1 && !restBlinkDone && restFrames == 45) {
                restBlinkDone = true
                closeUntil = i + 36
            }
            if (i == plannedCloseAt) closeUntil = i + 36
            val closed = i < closeUntil
            trial.onFrame(if (closed) face(ts(i), open = 0.02f, blink = 0.9f) else face(ts(i)))
            i++
        }
        return i
    }

    @Test
    fun countsNaturalFalsesHitsMissesAndReaction() {
        val trial = LongBlinkTrial(calibration, seed = 1L, config = config)
        simulate(trial)
        assertEquals(LongBlinkTrial.Phase.DONE, trial.phase)
        val s = trial.summary()
        assertEquals(1, s.naturalFalse, "a piscada longa da fase natural é falso acionamento")
        assertTrue(s.naturalElapsedMillis in 60_000L..60_100L)
        assertEquals(10.0, s.falsePer10Min, 0.05)
        // 15 piscadas de 200 ms (faixa 200–400 por quantização a 30 fps) e uma ≥ 1.000 ms.
        assertEquals(1, s.closureHistogram.last())
        assertTrue(s.closureHistogram[1] + s.closureHistogram[2] >= 14, "${s.closureHistogram}")
        assertEquals(6, s.cues)
        assertEquals(5, s.hits)
        assertEquals(1, s.misses)
        assertEquals(1, s.intentionalFalse, "piscada longa no descanso conta como falso da fase intencional")
        // Reação = 300 ms até fechar + 1.200 ms fechado.
        assertTrue(s.meanReactionMillis in 1_450.0..1_550.0, "reação ${s.meanReactionMillis}")
        assertTrue(s.meanHoldMillis in 1_180.0..1_220.0)
        assertEquals(false, s.interrupted)
        assertEquals(5.0 / 6.0, s.hitRate, 1e-9)
    }

    @Test
    fun deterministicForSameSeed() {
        val a = LongBlinkTrial(calibration, seed = 9L, config = config).also { simulate(it) }.summary()
        val b = LongBlinkTrial(calibration, seed = 9L, config = config).also { simulate(it) }.summary()
        assertEquals(a, b)
    }

    @Test
    fun skipNaturalAndFinishKeepAggregates() {
        val trial = LongBlinkTrial(calibration, seed = 2L, config = config)
        repeat(300) { trial.onFrame(face(ts(it))) } // 10 s naturais
        trial.skipNatural()
        assertEquals(LongBlinkTrial.Phase.REST, trial.phase)
        repeat(30) { trial.onFrame(face(ts(300 + it))) }
        trial.finish()
        val s = trial.summary()
        assertEquals(LongBlinkTrial.Phase.DONE, trial.phase)
        assertTrue(s.interrupted)
        assertTrue(s.naturalElapsedMillis in 9_900L..10_000L)
        assertEquals(0.0, s.falsePer10Min)
        assertEquals(0, s.cues)
        assertTrue(s.meanReactionMillis.isNaN())
        assertEquals(null, trial.onFrame(face(ts(400))), "depois de encerrado não conta mais nada")
    }

    @Test
    fun noFaceTimeIsCountedInNaturalPhase() {
        val trial = LongBlinkTrial(calibration, seed = 3L, config = config)
        repeat(30) { trial.onFrame(face(ts(it))) }
        repeat(30) { trial.onFrame(FaceFeatures.noFace(ts(30 + it))) }
        repeat(30) { trial.onFrame(face(ts(60 + it))) }
        assertTrue(trial.summary().naturalNoFaceMillis in 966L..1_034L)
    }
}
