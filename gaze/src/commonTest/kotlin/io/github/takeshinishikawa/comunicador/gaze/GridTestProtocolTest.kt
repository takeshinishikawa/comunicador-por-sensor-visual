package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import io.github.takeshinishikawa.comunicador.core.testing.SplitMix64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Teste da grade ponta a ponta: relógio e fala falsos e uma pessoa sintética que olha o ponto aceso. */
class GridTestProtocolTest {
    private class FakeOutput(private val clock: FakeClock) : GridTestOutput {
        val prompts = mutableListOf<GridPrompt>()
        val beeps = mutableListOf<GuidedBeep>()
        var pendingId: Int? = null
        var startedAt = 0L

        override fun say(id: Int, prompt: GridPrompt) {
            prompts += prompt
            pendingId = id
            startedAt = clock.nowNanos()
        }

        override fun stopSpeech() {
            pendingId = null
        }

        override fun beep(beep: GuidedBeep) {
            beeps += beep
        }
    }

    /**
     * Pessoa a ~45 cm: chega ao ponto novo 250 ms depois, erra a fixação (σ [fixationSigmaCm] por ponto), íris com
     * ruído por quadro [noise]; depois de mexer a cabeça, tudo desloca [driftGaze] (unidades de íris).
     */
    private class Harness(
        seed: Long = 5L,
        private val speechMillis: Long = 0L,
        private val fixationSigmaCm: Float = 0.35f,
        private val noise: Float = 0.01f,
        private val driftGaze: Float = 0.012f,
        var noFace: (GridTestProtocol) -> Boolean = { false },
        var audible: (GridPrompt) -> Boolean = { true },
        rotation: Int = 0,
        private val blendshapes: Boolean = true,
    ) {
        /** Câmera parada: nenhum quadro chega. */
        var cameraOff = false

        /** Quadros da calibração, do que a abre ao que a fecha: refazem a conta por fora do protocolo. */
        val calibrationFrames = mutableListOf<FaceFeatures>()
        val clock = FakeClock()
        val out = FakeOutput(clock)
        val protocol = GridTestProtocol(clock, out, seed, rotation).apply { screen = PHONE_PORTRAIT }
        private val rng = SplitMix64(seed * 31L + 1L)
        private var target: GridTarget? = null
        private var since = 0L
        private var from = 0f to BIAS_Y
        private var gaze = 0f to BIAS_Y

        fun step() {
            clock.advanceNanos(FRAME_NANOS_30FPS)
            val now = clock.nowNanos()
            val id = out.pendingId
            if (id != null && now - out.startedAt >= speechMillis * 1_000_000L) {
                out.pendingId = null
                protocol.onSpeechDone(id, audible(out.prompts.last()))
            }
            protocol.onTick()
            val t = protocol.displayTarget
            if (t != null && t !== target) {
                target = t
                since = now
                from = gaze
                fun miss() = (fixationSigmaCm * rng.nextGaussian()).toFloat()
                gaze = gazeAt(PHONE_PORTRAIT, PHONE_PORTRAIT.xCm(t.xFrac) + miss(), PHONE_PORTRAIT.yCm(t.yFrac) + miss())
            }
            val (gx, gy) = if (now - since < 250_000_000L) from else gaze
            val d = if (GridPrompt.DRIFT_MOVE in out.prompts) driftGaze else 0f
            fun n() = (noise * rng.nextGaussian()).toFloat()
            if (!cameraOff) {
                val f = if (noFace(protocol)) {
                    FaceFeatures.noFace(now)
                } else {
                    val v = 2f * (gy + d + n())
                    face(now, gx + d + n(), gy + d + n(), up = maxOf(v, 0f), down = maxOf(-v, 0f), hBlend = 2f * (gx + d + n()), blend = blendshapes)
                }
                val calibrating = protocol.step == GridTestProtocol.Step.CALIBRATION
                protocol.onFrame(f)
                if (calibrating || protocol.step == GridTestProtocol.Step.CALIBRATION) calibrationFrames += f
            }
            assertFalse(protocol.collecting && protocol.speaking)
        }

        fun runUntil(maxSeconds: Int = 300, done: () -> Boolean) {
            var n = 0
            while (!done() && n++ < maxSeconds * 30) step()
            assertTrue(done(), "parou em ${protocol.step}; falas ${out.prompts}")
        }

        fun finish(): GridTestResult {
            protocol.start()
            runUntil { protocol.step == GridTestProtocol.Step.FINISHED }
            return assertNotNull(protocol.result)
        }
    }

    @Test
    fun oneRunScoresFiveAndNinePointsBothVariantsAndDrift() {
        val h = Harness()
        val r = h.finish()
        assertEquals(
            listOf(GridPrompt.PREPARATION, GridPrompt.TRIAL_INTRO, GridPrompt.DRIFT_MOVE, GridPrompt.DRIFT_LOOK, GridPrompt.FINISHED),
            h.out.prompts,
        )
        assertEquals(9 + 24 + 5 + 12, h.out.beeps.count { it == GuidedBeep.TARGET })
        assertEquals(1, h.out.beeps.count { it == GuidedBeep.END })
        assertTrue(h.out.beeps.none { it == GuidedBeep.HIT || it == GuidedBeep.MISS }) // resultado só no fim
        assertEquals(
            setOf(5, 9).flatMap { n -> SignalVariant.entries.map { GridModelId(n, it) } }.toSet(),
            r.models.map { it.id }.toSet(),
        )
        for (m in r.models) {
            assertEquals(24, m.trial.planned)
            assertEquals(24, m.trial.measured)
            assertEquals(listOf(6, 6, 6, 6), m.trial.rows.map { it.planned })
            assertTrue(m.trial.framesInCell > 0f && m.trial.framesInCell < 1f, "${m.id} ${m.trial.framesInCell}")
            assertEquals(12, assertNotNull(m.driftUncorrected).measured)
            assertEquals(listOf(12, 12, 12), m.driftOneFixation.map { it.measured })
            assertEquals(12, assertNotNull(m.driftThreeFixations).measured)
        }
        assertEquals(0, r.trialSkipped + r.driftSkipped + r.interruptions + r.pauses)
        assertFalse(r.signalLost)
        assertEquals(45f, r.headTrial.headZMedian)
        assertEquals(1f, h.protocol.progress)
    }

    @Test
    fun fivePointModelUsesOnlyTheCenterAndTheCorners() {
        val h = Harness()
        val r = h.finish()
        // Mesma coleta, ajustada aqui: 5 = centro e cantos (escrito à mão, sem GridLayouts.fivePoints), 9 = tudo.
        val all = collectGrid(h.calibrationFrames, GridLayouts.ninePoints()).collected
        assertEquals(9, all.size)
        val centerAndCorners = all.filter { (it.target.xFrac == 0.5f) == (it.target.yFrac == 0.5f) }
        assertEquals(5, centerAndCorners.size)
        for (v in SignalVariant.entries) {
            val five = assertNotNull(GridRegression.fit(centerAndCorners, PHONE_PORTRAIT, v)).looMeanErrorCm
            val nine = assertNotNull(GridRegression.fit(all, PHONE_PORTRAIT, v)).looMeanErrorCm
            assertTrue(abs(five - nine) > 0.01f, "$v: 5 e 9 pontos indistinguíveis ($five, $nine)")
            assertEquals(five, r.models.single { it.id == GridModelId(5, v) }.looErrorCm, 1e-4f, "5 pontos, $v")
            assertEquals(nine, r.models.single { it.id == GridModelId(9, v) }.looErrorCm, 1e-4f, "9 pontos, $v")
        }
    }

    @Test
    fun threeFixationCorrectionIsTheMeanOfAllThree() {
        // Correção = deslocamento constante; logo o viés da média é a média dos vieses, sobre os mesmos 12 alvos.
        for (m in Harness().finish().models) {
            val three = assertNotNull(m.driftThreeFixations)
            for (bias in listOf(GridScore::biasXCm, GridScore::biasYCm)) {
                val each = m.driftOneFixation.map(bias)
                assertEquals(3, each.size)
                val mean = each.average().toFloat()
                assertEquals(mean, bias(three), 1e-3f, "${m.id} ${bias.name} $each")
                // Se uma fixação sozinha já desse a média, o teste não distinguiria usar só ela.
                assertTrue(each.all { abs(it - mean) > 0.02f }, "${m.id} ${bias.name}: fixações parecidas demais $each")
            }
        }
    }

    @Test
    fun waitsStayUnderEightySeconds() {
        // Velocidade é princípio do produto (RNF-10): esperas de um teste sem erro, com fala instantânea.
        val r = Harness().finish()
        println("GRADE tempo sem fala: ${r.durationMillis} ms")
        assertTrue(r.durationMillis in 60_000L..80_000L, "${r.durationMillis} ms")
    }

    @Test
    fun correctionRemovesDriftAndMoreFixationsHelpOnAverage() {
        var none = 0.0
        var one = 0.0
        var three = 0.0
        var before = 0.0
        val seeds = 1L..20L
        for (seed in seeds) {
            val m = Harness(seed = seed).finish().models.first { it.id == GridModelId(5, SignalVariant.BLENDSHAPES) }
            before += m.trial.meanErrorCm
            none += assertNotNull(m.driftUncorrected).meanErrorCm
            one += m.driftOneFixation.map { it.meanErrorCm }.average()
            three += assertNotNull(m.driftThreeFixations).meanErrorCm
        }
        val n = seeds.count()
        println("GRADE deriva (5 pts, blend, média de $n sementes, cm): teste ${cm(before / n)} sem ${cm(none / n)} 1fix ${cm(one / n)} 3fix ${cm(three / n)}")
        assertTrue(none / n > 1.2, "a deriva sintética deveria aparecer: $none")
        assertTrue(one < none && three < one, "sem $none, 1 $one, 3 $three")
    }

    @Test
    fun calibrationWithoutFaceRetriesByVoiceThenGivesUp() {
        val h = Harness(noFace = { it.step == GridTestProtocol.Step.CALIBRATION })
        val r = h.finish()
        assertTrue(r.models.isEmpty())
        assertEquals(1, r.calibrationRestarts)
        assertTrue(r.rejectedNoFace > 0)
        assertEquals(1, h.out.prompts.count { it == GridPrompt.CALIBRATION_RESTART })
        assertEquals(GridPrompt.CALIBRATION_GAVE_UP, h.out.prompts.last())
        assertEquals(GridTarget(0.5f, 0.5f), r.failedPoint)
        assertTrue(r.durationMillis < 20_000L, "preso por ${r.durationMillis} ms")
    }

    @Test
    fun failedPointIsForgottenWhenTheRestartCalibrates() {
        fun failsOnlyTheFirstTime(): Harness {
            var h: Harness? = null
            h = Harness(noFace = { it.step == GridTestProtocol.Step.CALIBRATION && GridPrompt.CALIBRATION_RESTART !in h!!.out.prompts })
            return h
        }
        val recovered = failsOnlyTheFirstTime().finish()
        assertEquals(1, recovered.calibrationRestarts)
        assertEquals(24, recovered.models.first().trial.measured)
        assertNull(recovered.failedPoint)

        // Calibrou no recomeço e o teste foi abandonado depois: sem medida, mas não por causa daquele ponto.
        val h = failsOnlyTheFirstTime()
        h.protocol.start()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.TRIAL }
        h.protocol.onRotation(90)
        h.runUntil(maxSeconds = 60) { h.protocol.step == GridTestProtocol.Step.FINISHED }
        val abandoned = assertNotNull(h.protocol.result)
        assertTrue(abandoned.models.isEmpty())
        assertNull(abandoned.failedPoint)
    }

    @Test
    fun failedPointIsTheOneOfTheLastAttemptWhenCalibrationGivesUp() {
        // 1ª tentativa cai no centro; a 2ª, no 4º ponto.
        val fourth = GridLayouts.ninePoints()[3]
        var h: Harness? = null
        h = Harness(noFace = {
            val failing = if (GridPrompt.CALIBRATION_RESTART in h!!.out.prompts) fourth else GridTarget(0.5f, 0.5f)
            it.step == GridTestProtocol.Step.CALIBRATION && it.displayTarget == failing
        })
        val twice = h.finish()
        assertEquals(GridPrompt.CALIBRATION_GAVE_UP, h.out.prompts.last())
        assertTrue(twice.models.isEmpty())
        assertEquals(fourth, twice.failedPoint)

        // Falhou uma vez e o rosto não voltou para o recomeço: também é falha de vez, e o ponto é o da única tentativa.
        var g: Harness? = null
        g = Harness(noFace = { it.step == GridTestProtocol.Step.CALIBRATION || GridPrompt.CALIBRATION_RESTART in g!!.out.prompts })
        val once = g.finish()
        assertEquals(GridPrompt.CALIBRATION_GAVE_UP, g.out.prompts.last())
        assertEquals(GridTarget(0.5f, 0.5f), once.failedPoint)
    }

    @Test
    fun losingTheEyesInTheTrialEndsItWithPartialResults() {
        var h: Harness? = null
        h = Harness(noFace = { it.step == GridTestProtocol.Step.TRIAL && h!!.out.beeps.size > 9 + 10 })
        val r = h.finish()
        assertTrue(r.signalLost)
        assertEquals(GridPrompt.SIGNAL_LOST, h.out.prompts.last())
        val s = r.models.first().trial
        assertEquals(24, s.planned)
        assertTrue(s.measured in 8..11, "medidos ${s.measured}")
        assertTrue(s.hitRate <= s.measured / 24f) // não medido = não acerto
        assertNull(r.models.first().driftUncorrected)
        assertEquals(3, r.trialSkipped)
    }

    @Test
    fun oneBadTargetIsSkippedAndTheTestGoesOn() {
        var bad: GridTarget? = null
        val h = Harness(noFace = { p ->
            val t = p.displayTarget
            if (p.step == GridTestProtocol.Step.TRIAL && bad == null) bad = t
            p.step == GridTestProtocol.Step.TRIAL && t === bad
        })
        val r = h.finish()
        assertEquals(1, r.trialSkipped)
        assertFalse(r.signalLost)
        assertEquals(23, r.models.first().trial.measured)
        assertFalse(GridPrompt.RETRY_POINT in h.out.prompts) // no teste, nova tentativa sem fala
        assertNotNull(r.models.first().driftThreeFixations)
    }

    @Test
    fun rotatingInTheTrialRecalibratesButInTheDriftKeepsTheTrial() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.TRIAL && h.protocol.progress > 0.4f }
        h.protocol.onRotation(90)
        assertEquals(GridPrompt.INTERRUPTED, h.out.prompts.last())
        repeat(30 * 9) { h.step() }
        assertEquals(GridTestProtocol.Step.WAIT_READY, h.protocol.step)
        assertEquals(GridPrompt.WRONG_ORIENTATION, h.out.prompts.last())
        h.protocol.onRotation(0)
        h.runUntil { h.protocol.step == GridTestProtocol.Step.CALIBRATION }
        h.runUntil { h.protocol.step == GridTestProtocol.Step.DRIFT_TRIAL }
        h.protocol.onRotation(270)
        h.protocol.onRotation(0)
        h.runUntil { h.protocol.step == GridTestProtocol.Step.DRIFT_POINTS }
        h.runUntil { h.protocol.step == GridTestProtocol.Step.FINISHED }
        val r = assertNotNull(h.protocol.result)
        assertEquals(2, r.interruptions)
        assertEquals(24, r.models.first().trial.measured)
        assertEquals(listOf(12, 12, 12), r.models.first().driftOneFixation.map { it.measured })
    }

    @Test
    fun startsOnlyInPortraitWithTheScreenRedrawn() {
        val h = Harness(rotation = 90)
        h.protocol.screen = ScreenGeometry(2340, 1080, 385f, 385f)
        h.protocol.start()
        repeat(30 * 3) { h.step() }
        assertEquals(GridPrompt.WRONG_ORIENTATION, h.out.prompts.last())
        h.protocol.onRotation(0)
        repeat(30 * 3) { h.step() }
        assertEquals(GridTestProtocol.Step.WAIT_READY, h.protocol.step) // girou, mas a tela ainda não foi redesenhada
        h.protocol.screen = PHONE_PORTRAIT
        h.runUntil { h.protocol.step == GridTestProtocol.Step.CALIBRATION }
        assertEquals(PHONE_PORTRAIT, h.let { it.runUntil { it.protocol.step == GridTestProtocol.Step.FINISHED }; it.protocol.result!!.screen })
    }

    @Test
    fun pauseRestartsThePhaseAndSilentVoicePauses() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.TRIAL }
        h.protocol.pause()
        assertEquals(GridTestProtocol.PauseReason.USER, h.protocol.pauseReason)
        repeat(60) { h.step() }
        assertEquals(GridTestProtocol.Step.PAUSED, h.protocol.step)
        h.protocol.resume()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.CALIBRATION } // a cabeça pode ter mexido
        h.runUntil { h.protocol.step == GridTestProtocol.Step.FINISHED }
        assertEquals(1, assertNotNull(h.protocol.result).pauses)

        var voice = false
        val mute = Harness(audible = { voice })
        mute.protocol.start()
        mute.runUntil { mute.protocol.step == GridTestProtocol.Step.PAUSED }
        assertEquals(GridTestProtocol.PauseReason.NO_VOICE, mute.protocol.pauseReason)
        voice = true
        mute.protocol.resume()
        assertEquals(listOf(GridPrompt.PREPARATION, GridPrompt.PREPARATION), mute.out.prompts)
        mute.runUntil { mute.protocol.step == GridTestProtocol.Step.FINISHED }
    }

    @Test
    fun withoutBlendshapesOnlyIrisModels() {
        val r = Harness(blendshapes = false).finish()
        assertEquals(listOf(GridModelId(5, SignalVariant.IRIS_ONLY), GridModelId(9, SignalVariant.IRIS_ONLY)), r.models.map { it.id })
    }

    @Test
    fun waitingForTheFaceHasALimitAndKeepsTheFinishedTrial() {
        // Rosto fora depois de mexer a cabeça, sempre ou piscando no quadro: encerra com os 24 alvos já medidos.
        for (flicker in listOf(false, true)) {
            var n = 0
            val h = Harness(noFace = { it.hasTrial && it.step == GridTestProtocol.Step.WAIT_READY && (!flicker || n++ % 15 == 0) })
            val r = h.finish()
            assertTrue(r.signalLost)
            assertEquals(24, r.models.first().trial.measured)
            assertNull(r.models.first().driftUncorrected)
            assertTrue(h.out.prompts.count { it == GridPrompt.NO_FACE } in 1..3, "${h.out.prompts}")
            assertTrue(r.durationMillis < 90_000L, "${r.durationMillis} ms")
        }
        // Antes de calibrar também: avisa e desiste.
        val none = Harness(noFace = { true }).finish()
        assertTrue(none.models.isEmpty() && none.durationMillis < 60_000L)
    }

    @Test
    fun driftIsNeverMeasuredWithoutAskingToMove() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.DRIFT_MOVE }
        h.protocol.pause()
        h.protocol.resume()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.DRIFT_POINTS }
        assertEquals(2, h.out.prompts.count { it == GridPrompt.DRIFT_MOVE })
        // Já mexeu: pausar depois não pede de novo.
        h.protocol.pause()
        h.protocol.resume()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.FINISHED }
        assertEquals(2, h.out.prompts.count { it == GridPrompt.DRIFT_MOVE })
    }

    @Test
    fun stoppedCameraPausesAndLeavingAfterTheTrialKeepsIt() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.TRIAL }
        assertFalse(h.protocol.hasTrial)
        h.cameraOff = true
        h.runUntil(maxSeconds = 5) { h.protocol.step == GridTestProtocol.Step.PAUSED }
        assertEquals(GridTestProtocol.PauseReason.NO_FRAMES, h.protocol.pauseReason)
        h.protocol.endEarly()
        assertEquals(GridTestProtocol.Step.PAUSED, h.protocol.step) // nada medido ainda: sair é sair
        h.cameraOff = false
        h.protocol.resume()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.DRIFT_TRIAL }
        h.protocol.pause()
        h.protocol.endEarly()
        val r = assertNotNull(h.protocol.result)
        assertEquals(24, r.models.first().trial.measured)
        assertNull(r.models.first().driftUncorrected)
        assertTrue(r.models.first().driftOneFixation.isEmpty())
        assertFalse(r.signalLost)
    }

    @Test
    fun leavingInTheMiddleOfTheTrialIsNotScoredAsZero() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == GridTestProtocol.Step.TRIAL && h.protocol.progress > 0.4f }
        h.protocol.onRotation(90)
        h.runUntil(maxSeconds = 60) { h.protocol.step == GridTestProtocol.Step.FINISHED }
        val r = assertNotNull(h.protocol.result)
        assertTrue(r.signalLost && r.models.isEmpty())
        assertEquals(GridPrompt.SIGNAL_LOST, h.out.prompts.last())
    }
}
