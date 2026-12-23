package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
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

    @Test
    fun naturalPhaseAlternatesTargetsWithSustainedDown() {
        // Roteiro: BAIXO aparece sustentado por ≥ 1,5 s e ocupa boa parte do ciclo.
        val downs = LongBlinkTrial.NATURAL_SCHEDULE.filter { it.first == Direction.DOWN }
        assertTrue(downs.size >= 2 && downs.all { it.second >= 1_500L }, "${LongBlinkTrial.NATURAL_SCHEDULE}")
        assertTrue(LongBlinkTrial.NATURAL_SCHEDULE.map { it.first }.containsAll(Direction.entries - Direction.UNKNOWN))
        val trial = LongBlinkTrial(calibration, seed = 4L, config = config)
        val seen = mutableListOf<Direction?>()
        // 16 s olhando (sem piscar) e uma piscada longa dentro do 1º BAIXO (3,2–4,4 s).
        for (i in 0 until 480) {
            seen += trial.naturalTarget
            val closed = i in 96 until 132
            trial.onFrame(if (closed) face(ts(i), open = 0.02f, blink = 0.9f) else face(ts(i)))
        }
        assertEquals(Direction.CENTER, seen.first())
        assertTrue(seen.count { it == Direction.DOWN } >= 30 * 6, "BAIXO por ~6,5 s do ciclo de 16 s")
        val s = trial.summary()
        assertEquals(1, s.naturalFalseWhileDown)
        assertEquals(1, s.naturalFalse)
        assertTrue(s.naturalDownMillis in 6_300L..6_600L, "tempo em BAIXO ${s.naturalDownMillis}")
        assertEquals(null, LongBlinkTrial(calibration, seed = 4L, config = config.copy(naturalTargets = false)).naturalTarget)
    }

    @Test
    fun falseRateUsesEffectiveTimeAndNeedsThirtyMinutesToMeetGoal() {
        // 20 s naturais, 10 s deles sem rosto: base efetiva = 10 s.
        val trial = LongBlinkTrial(calibration, seed = 5L, config = config)
        var i = 0
        repeat(300) { trial.onFrame(face(ts(i++))) }
        repeat(300) { trial.onFrame(FaceFeatures.noFace(ts(i++))) }
        repeat(36) { trial.onFrame(face(ts(i++), open = 0.02f, blink = 0.9f)) }
        repeat(10) { trial.onFrame(face(ts(i++))) }
        val s = trial.summary()
        assertEquals(1, s.naturalFalse)
        assertTrue(s.naturalEffectiveMillis in 11_000L..11_600L, "efetivo ${s.naturalEffectiveMillis}")
        assertEquals(600_000.0 / s.naturalEffectiveMillis, s.falsePer10Min, 1e-9)
        assertEquals(LongBlinkTrial.FalseRateVerdict.INSUFFICIENT, s.verdict, "uma sessão curta nunca fica verde")

        fun session(effectiveMin: Long, falses: Int) = s.copy(
            naturalElapsedMillis = effectiveMin * 60_000L, naturalNoFaceMillis = 0L, naturalFalse = falses,
        )
        var tally = LongBlinkTrial.FalseRateTally()
        tally += session(10, 0)
        tally += session(10, 0)
        assertEquals(LongBlinkTrial.FalseRateVerdict.INSUFFICIENT, tally.verdict, "20 min: amostra insuficiente")
        tally += session(10, 1)
        assertEquals(3, tally.sessions)
        assertEquals(1_800_000L, tally.effectiveMillis)
        assertEquals(LongBlinkTrial.FalseRateVerdict.MEETS, tally.verdict)
        assertEquals(LongBlinkTrial.FalseRateVerdict.FAILS, (tally + session(5, 4)).verdict)
    }
}
