package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol.PauseReason
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol.Stage
import io.github.takeshinishikawa.comunicador.gaze.LookTestProtocol.Step
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Teste do olhar de ponta a ponta com as peças reais: roteiro → coletor → [HeadMotion] → [LookTrial] → [EightWayTrial], com
 * relógio e fala falsos e uma pessoa do [EyeScene] que obedece à voz e olha o alvo aceso. Sanidade, não evidência.
 */
class LookTestProtocolTest {
    /** A pessoa olha exatamente o alvo (ou 4 cm além da borda na seta) 250 ms depois do bipe; [noise] = ruído dos quadros. */
    private class Harness(
        seed: Long = 5L,
        private val charsPerSecond: Double = Double.POSITIVE_INFINITY,
        noise: Double = 0.0,
        rotation: Int = 0,
        /** cm que o celular anda na mão, para cada lado; muda quando a voz pede mais. */
        var hand: (Harness) -> Double = { 8.0 },
        /** Anda para os lados neste instante (s desde o bipe); senão, para cima e para baixo. */
        private val sideways: (Harness, Float) -> Boolean = { _, t -> t % 8f < 4f },
        /** cm ao lado quando devolvido. */
        var aside: Double = 11.0,
        var noFace: (Harness) -> Boolean = { false },
        /** Pálpebras: altera cada quadro. */
        private val lids: (Harness, FaceFeatures) -> FaceFeatures = { _, f -> f },
        var audible: Boolean = true,
        /** Falas que nunca avisam que acabaram. */
        var endless: (LookPrompt) -> Boolean = { false },
    ) : LookTestOutput {
        val clock = FakeClock()
        val protocol = LookTestProtocol(clock, this, seed, rotation).apply { screen = PHONE_PORTRAIT }
        private val scene = EyeScene(seed, Layout.PORTRAIT, noise)
        val prompts = mutableListOf<LookPrompt>()
        val beeps = mutableListOf<GuidedBeep>()

        /** (etapa, alvo, seta) no instante de cada bipe de alvo. */
        val lit = mutableListOf<Triple<Step, GridTarget?, EightWay?>>()
        val stepMillis = LinkedHashMap<Step, Long>()
        var cameraOff = false

        /** cm ao lado durante os 9 pontos e os parados. */
        var base = 0.0
        private var pendingId: Int? = null
        private var spokenAt = 0L
        private var beepAt = 0L
        private var gaze = at(GridTarget(0.5f, 0.5f), null)
        private var next = gaze

        val step get() = protocol.step
        val result get() = assertNotNull(protocol.result)

        override fun say(id: Int, prompt: LookPrompt) {
            prompts += prompt
            pendingId = id
            spokenAt = clock.nowNanos()
        }

        override fun stopSpeech() {
            pendingId = null
        }

        override fun beep(beep: GuidedBeep) {
            beeps += beep
            if (beep != GuidedBeep.TARGET) return
            lit += Triple(protocol.step, protocol.displayTarget, protocol.displayArrow)
            gaze = next
            next = at(protocol.displayTarget ?: GridTarget(0.5f, 0.5f), protocol.displayArrow)
            beepAt = clock.nowNanos()
        }

        private fun at(t: GridTarget, arrow: EightWay?): Vec = if (arrow != null) {
            Vec(arrow.dx * (PHONE_PORTRAIT.widthCm / 2.0 + 4), arrow.dy * (PHONE_PORTRAIT.heightCm / 2.0 + 4), 0.0)
        } else {
            Vec(PHONE_PORTRAIT.xCm(t.xFrac - 0.5f).toDouble(), -PHONE_PORTRAIT.yCm(t.yFrac - 0.5f).toDouble(), 0.0)
        }

        /** Onde está o celular. */
        private fun move(): Move = when {
            step == Step.HAND -> {
                val t = (clock.nowNanos() - beepAt) / 1e9f
                val swing = hand(this) * ExactEye.triangle(t / 2f)
                if (sideways(this, t)) Move(phoneRight = swing) else Move(phoneUp = swing)
            }
            LookPrompt.RETURN in prompts -> Move(phoneRight = base + aside)
            else -> Move(phoneRight = base)
        }

        fun step() {
            clock.advanceNanos(FRAME_NANOS_30FPS)
            stepMillis[step] = (stepMillis[step] ?: 0L) + FRAME_NANOS_30FPS / 1_000
            val now = clock.nowNanos()
            val id = pendingId
            if (id != null && !endless(prompts.last()) && now - spokenAt >= prompts.last().text.length / charsPerSecond * 1e9) {
                pendingId = null
                protocol.onSpeechDone(id, audible)
            }
            protocol.onTick()
            scene.apply(move())
            val f = lids(this, scene.frame(if (now - beepAt < 250_000_000L) gaze else next))
            if (!cameraOff) protocol.onFrame(if (noFace(this)) FaceFeatures.noFace(f.tsNanos) else f)
            assertFalse(protocol.collecting && protocol.speaking)
        }

        fun run(seconds: Double) = repeat((seconds * 30).toInt()) { step() }

        fun runUntil(maxSeconds: Int = 400, done: () -> Boolean) {
            var n = 0
            while (!done() && n++ < maxSeconds * 30) step()
            assertTrue(done(), "parou em $step; falas $prompts")
        }

        fun runTo(target: Step) = runUntil { step == target }

        fun startTo(target: Step) {
            protocol.start()
            runTo(target)
        }

        fun finish(): LookTestResult {
            if (step == Step.NOT_STARTED) protocol.start()
            runTo(Step.FINISHED)
            return result
        }

        fun lit(step: Step) = lit.filter { it.first == step }
    }

    private fun LookTestResult.measured(m: LookModel) = assertNotNull(look).models.getValue(m).let { it.still.measured to it.moved.measured }

    /** Tudo o que uma execução precisa entregar, também depois de um incidente. */
    private fun assertComplete(r: LookTestResult) {
        for (m in LookModel.entries) assertEquals(24 to 12, r.measured(m), "$m")
        val look = assertNotNull(r.look)
        // Pessoa exata: um alvo trocado, ou um quadro de outra posição no meio, apareceria como erro de vários cm.
        assertTrue(look.models.getValue(LookModel.TODAY).still.meanErrorCm < 0.6f, "${look.models[LookModel.TODAY]?.still}")
        assertTrue(look.models.getValue(LookModel.HEAD).moved.meanErrorCm < 1.5f, "${look.models[LookModel.HEAD]?.moved}")
        assertTrue(look.models.getValue(LookModel.TODAY).moved.meanErrorCm > 3f)
        assertTrue(assertNotNull(look.headRangeStill).horizontalDegrees < 0.5f, "o parado viu o celular andar: ${look.headRangeStill}")
        assertEquals(AreaScore(12, 12, 12), look.models.getValue(LookModel.TODAY).areas)
        val s = assertNotNull(r.eightWay)
        assertEquals(24, s.measured)
        assertEquals(24, s.totalHits, "$s")
        assertFalse(r.signalLost || r.endedEarly)
    }

    @Test
    fun oneRunMeasuresTheSixModelsAndTheEightWays() {
        val h = Harness()
        val r = h.finish()
        assertComplete(r)
        assertEquals(
            listOf(LookPrompt.PREPARATION, LookPrompt.STILL_INTRO, LookPrompt.HAND, LookPrompt.RETURN, LookPrompt.ARROWS, LookPrompt.FINISHED),
            h.prompts,
        )
        assertEquals(setOf(GuidedBeep.TARGET, GuidedBeep.END), h.beeps.toSet()) // nunca acerto nem erro
        assertEquals(true, r.movedSettled)
        assertEquals(emptyList(), LookSummary.incidents(r))
        assertEquals(1f, h.protocol.progress)

        assertEquals(GridLayouts.ninePoints(), h.lit(Step.CALIBRATION).map { it.second })
        val still = h.lit(Step.STILL).map { it.second }
        assertEquals(24, still.size)
        assertEquals(GRID_3X4_CENTERS.toSet(), still.filter { t -> still.count { it == t } == 1 }.toSet())
        val areas = (0 until 6).map(LookTrial.AREAS::target).toSet()
        assertEquals(areas, still.filter { t -> still.count { it == t } == 2 }.toSet())
        assertEquals(listOf(GridTarget(0.5f, 0.5f)), h.lit(Step.HAND).map { it.second })
        assertEquals(GRID_3X4_CENTERS.toSet(), h.lit(Step.MOVED).map { it.second }.toSet())
        assertEquals(12, h.lit(Step.MOVED).size)
        val arrows = h.lit(Step.ARROWS)
        assertEquals(27, arrows.size)
        for (round in arrows.chunked(9)) {
            assertNull(round.first().third)
            assertEquals(GridTarget(0.5f, 0.5f), round.first().second)
            assertEquals((EightWay.entries - EightWay.CENTER).toSet(), round.drop(1).map { it.third }.toSet())
            for ((_, target, arrow) in round.drop(1)) assertEquals(assertNotNull(arrow).target(), target)
        }
    }

    @Test
    fun ordersNeverRepeatATargetInARow() {
        for (seed in 1..300) {
            val still = LookTestProtocol.stillOrder(Random(seed))
            assertTrue(still.zipWithNext().none { (a, b) -> a == b }, "$seed")
            val rounds = LookTestProtocol.arrowOrder(Random(seed)).chunked(9)
            assertTrue(rounds.all { it.first() == EightWay.CENTER && it.toSet().size == 9 })
            assertTrue(rounds.zipWithNext().none { (a, b) -> a.last() == b[1] }, "$seed")
        }
    }

    /** Sentido horário a partir de cima, como o Canvas do Android gira a seta. */
    @Test
    fun arrowsPointOutward() {
        assertEquals(
            listOf(0f, 45f, 90f, 135f, 180f, -135f, -90f, -45f),
            listOf(
                EightWay.UP, EightWay.UP_RIGHT, EightWay.RIGHT, EightWay.DOWN_RIGHT, EightWay.DOWN, EightWay.DOWN_LEFT, EightWay.LEFT, EightWay.UP_LEFT,
            ).map { it.clockwiseDegrees },
        )
    }

    /** Velocidade é princípio do produto: com falas a ~19 caracteres/s (1,3×), no máximo 170 s. */
    @Test
    fun aCleanRunTakesLessThan170Seconds() {
        val h = Harness(charsPerSecond = 19.0)
        val r = h.finish()
        println("OLHAR roteiro com fala: ${r.durationMillis} ms; por passo (s): " + h.stepMillis.entries.joinToString { "${it.key} ${cm(it.value / 1e6)}" })
        assertComplete(r)
        assertTrue(r.durationMillis in 120_000L..170_000L, "${r.durationMillis} ms")
    }

    @Test
    fun tooLittleMotionAsksOnceMoreAndGoesOnWithoutTheHeadEffect() {
        val h = Harness(hand = { 1.0 })
        val r = h.finish()
        assertEquals(1, h.prompts.count { it == LookPrompt.HAND_MORE })
        assertEquals(2, h.lit(Step.HAND).size)
        val head = assertNotNull(r.look).head
        assertFalse(head.measured)
        assertTrue(head.acceptedMillis in 15_900L..16_300L, "${head.acceptedMillis}")
        assertEquals(0 to 0, r.measured(LookModel.HEAD))
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(24, assertNotNull(r.eightWay).totalHits)

        // Mexeu mais no segundo pedido: basta.
        val more = Harness(hand = { if (LookPrompt.HAND_MORE in it.prompts) 9.0 else 1.0 })
        assertComplete(more.finish())
        assertEquals(1, more.prompts.count { it == LookPrompt.HAND_MORE })
        // Primeiro só para os lados, depois só para cima e para baixo: as duas juntas bastam.
        assertComplete(Harness(sideways = { x, _ -> LookPrompt.HAND_MORE !in x.prompts }).finish())
    }

    /** Rosto visto só em [visible] de cada 5 blocos de 0,5 s com o celular na mão. */
    private fun flickering(visible: Int) =
        Harness(noFace = { it.step == Step.HAND && it.clock.nowNanos() / 500_000_000L % 5 >= visible })

    /** O roteiro exige 8 s aceitos: movimento que baste em menos tempo não julga a mudança 1. */
    @Test
    fun withoutEightAcceptedSecondsTheHeadEffectIsNotMeasured() {
        val h = flickering(visible = 1)
        val r = h.finish()
        assertEquals(1, h.prompts.count { it == LookPrompt.HAND_UNSEEN }) // moveu bem; faltou ver os olhos
        val look = assertNotNull(r.look)
        val head = look.head
        assertTrue(head.frames >= 60 && head.horizontalSpanDegrees >= 6f && head.verticalSpanDegrees >= 6f, "$head") // o resto bastava
        assertTrue(head.acceptedMillis in 4_000L..7_999L, "$head")
        assertFalse(head.measured)
        val v = LookSummary.verdicts(look, r.eightWay).associateBy { it.title.substringBefore(":") }
        for (name in listOf("1. Efeito da cabeça", "Homografia com a 1")) {
            assertEquals(Verdict.NOT_MEASURED, v.getValue(name).verdict, name)
            val seconds = LookSummary.number(head.acceptedMillis / 100 / 10f)
            assertEquals("sinal perdido com o celular na mão: $seconds s aceitos de 8,0", v.getValue(name).detail)
        }
        assertNotEquals(Verdict.NOT_MEASURED, look.verdicts[LookChange.RECENTER])
        assertNotEquals(Verdict.NOT_MEASURED, look.verdicts[LookChange.HOMOGRAPHY])

        // Nenhuma tentativa chega aos 8 s, mas as duas juntas chegam: vale.
        val both = flickering(visible = 2)
        val joined = both.finish()
        assertEquals(1, both.prompts.count { it == LookPrompt.HAND_UNSEEN })
        assertTrue(assertNotNull(joined.look).head.let { it.measured && it.acceptedMillis in 8_000L..8_200L }, "${joined.look?.head}")
    }

    /** Pálpebra baixa depois de calibrar: aberta para o neutro desta pessoa, fechada para o limite fixo. Cada caso precisa de um dos neutros. */
    @Test
    fun targetsAndHandUseTheNeutralOfTheCalibration() {
        fun FaceFeatures.lids(open: Float, blink: Float) = copy(openLeft = open, openRight = open, eyeBlinkLeft = blink, eyeBlinkRight = blink)
        // Neutro 0,16 e 0,3: fechado abaixo de 0,08 e acima de 0,72.
        for ((open, blink) in listOf(0.09f to 0.9f, 0.05f to 0.6f)) {
            val r = Harness(lids = { h, f -> if (h.step == Step.CALIBRATION) f.lids(0.16f, 0.3f) else f.lids(open, blink) }).finish()
            assertEquals(0, r.rejectedEyesClosed, "$open $blink")
            for (m in LookModel.entries) assertEquals(24 to 12, r.measured(m), "$open $blink $m")
            assertTrue(assertNotNull(r.look).head.measured)
            assertEquals(24, assertNotNull(r.eightWay).measured)
        }
    }

    /** Sem rosto em qualquer etapa, para sempre ou só nela, o teste acaba, e o que já estava pronto fica. */
    @Test
    fun withoutAFaceNoStepHangs() {
        for (lost in Step.entries - setOf(Step.NOT_STARTED, Step.PREPARATION, Step.PAUSED, Step.FINISHED)) for (forever in listOf(true, false)) {
            var reached = false
            val h = Harness(noFace = {
                if (it.step == lost) reached = true
                if (forever) reached else it.step == lost
            })
            h.protocol.start()
            h.runUntil(maxSeconds = 260) { h.step == Step.FINISHED }
            val r = h.result
            val name = "$lost sempre=$forever ${h.prompts}"
            assertTrue(reached, name)
            val before = lost in setOf(Step.WAIT_READY, Step.CALIBRATION, Step.STILL_INTRO, Step.STILL)
            if (lost == Step.STILL_INTRO && !forever || lost == Step.HAND_ASK && !forever) {
                assertComplete(r) // só a fala não viu o rosto
            } else if (before) {
                assertTrue(r.look == null || r.look!!.models.getValue(LookModel.TODAY).still.measured == 0, name)
            } else {
                assertEquals(24, r.measured(LookModel.TODAY).first, name)
            }
            if (lost == Step.HAND) {
                assertEquals(1, h.prompts.count { it == LookPrompt.HAND_UNSEEN }, name)
                assertFalse(assertNotNull(r.look).head.measured)
                if (!forever) assertEquals(24, assertNotNull(r.eightWay).totalHits, name)
            }
            if (lost == Step.RETURN) assertEquals(false, r.movedSettled, name)
            if (lost == Step.ARROWS || lost == Step.ARROWS_INTRO && forever) {
                assertTrue(r.signalLost, name)
                assertEquals(0, assertNotNull(r.eightWay).measured, name)
                assertEquals(24 to 12, r.measured(LookModel.HEAD), name)
            }
        }
    }

    @Test
    fun aStoppedCameraPausesInEveryCollectingStep() {
        for (at in listOf(Step.CALIBRATION, Step.STILL, Step.HAND, Step.RETURN, Step.MOVED, Step.ARROWS)) {
            val h = Harness()
            h.startTo(at)
            h.cameraOff = true
            h.runUntil(maxSeconds = 5) { h.step == Step.PAUSED }
            assertEquals(PauseReason.NO_FRAMES, h.protocol.pauseReason)
            h.cameraOff = false
            h.protocol.resume()
            assertComplete(h.finish())
        }
        // Câmera que nunca abriu: a espera tem limite.
        val never = Harness().apply { cameraOff = true }
        assertNull(never.finish().look)
        assertTrue(never.result.durationMillis < 60_000L)
    }

    @Test
    fun aSpeechThatNeverEndsIsCutInEveryStep() {
        for (stuck in listOf(LookPrompt.PREPARATION, LookPrompt.STILL_INTRO, LookPrompt.HAND, LookPrompt.RETURN, LookPrompt.ARROWS)) {
            val r = Harness(endless = { it == stuck }).finish()
            assertComplete(r)
        }
        val more = Harness(hand = { 1.0 }, endless = { it == LookPrompt.HAND_MORE }).finish()
        assertEquals(24, assertNotNull(more.eightWay).totalHits)
        val all = Harness(endless = { true }).finish()
        assertComplete(all)
        assertTrue(all.durationMillis < 300_000L, "${all.durationMillis}")
    }

    @Test
    fun aSilentVoicePausesAndRepeatsTheOrder() {
        val h = Harness(audible = false)
        h.startTo(Step.PAUSED)
        assertEquals(PauseReason.NO_VOICE, h.protocol.pauseReason)
        h.audible = true
        h.protocol.resume()
        assertEquals(listOf(LookPrompt.PREPARATION, LookPrompt.PREPARATION), h.prompts)
        h.runTo(Step.HAND_ASK)
        h.audible = false
        h.runTo(Step.PAUSED)
        h.audible = true
        h.protocol.resume()
        assertComplete(h.finish())
        // A que ninguém ouviu não conta como explicada.
        assertEquals(2, h.prompts.count { it == LookPrompt.HAND })
    }

    /** Pausa ou giro no meio de cada etapa: só ela é refeita, com amostras de uma posição só. */
    @Test
    fun pausingOrTurningRepeatsOnlyWhatCouldMixPositions() {
        val cases = listOf(
            Step.CALIBRATION to Stage.CALIBRATION,
            Step.STILL to Stage.CALIBRATION,
            Step.HAND_ASK to Stage.HAND,
            Step.HAND to Stage.HAND,
            Step.RETURN to Stage.RETURN,
            Step.MOVED to Stage.MOVED,
            Step.ARROWS to Stage.ARROWS,
        )
        for ((at, stage) in cases) for (turn in listOf(false, true)) {
            val name = "$at giro=$turn"
            val h = Harness()
            h.startTo(at)
            h.run(if (at == Step.RETURN) 1.0 else 2.5)
            assertEquals(at, h.step, name)
            assertEquals(stage, h.protocol.restartStage, name)
            if (turn) {
                h.protocol.onRotation(90)
                assertEquals(LookPrompt.INTERRUPTED, h.prompts.last())
                h.run(9.0)
                assertEquals(Step.WAIT_READY, h.step, name)
                assertEquals(LookPrompt.WRONG_ORIENTATION, h.prompts.last())
                h.protocol.onRotation(0)
            } else {
                h.protocol.pause()
                h.run(5.0)
                assertEquals(Step.PAUSED, h.step, name)
                h.protocol.resume()
            }
            val r = h.finish()
            assertComplete(r)
            assertEquals(if (turn) 1 to 0 else 0 to 1, r.interruptions to r.pauses, name)
            // Alvos acesos: os de sempre, mais o começo (2,5 s = 2 alvos) da etapa interrompida.
            val once = mapOf(Step.CALIBRATION to 9, Step.STILL to 24, Step.HAND to 1, Step.MOVED to 12, Step.ARROWS to 27)
            for ((s, n) in once) {
                val again = if (s == at) minOf(n, 2) else if (at == Step.STILL && s == Step.CALIBRATION) n else 0
                assertEquals(n + again, h.lit(s).size, "$name $s")
            }
            // Já devolvido, não pede de novo: "meio palmo ao lado" duas vezes tiraria o rosto do quadro.
            assertEquals(if (at == Step.RETURN) 2 else 1, h.prompts.count { it == LookPrompt.RETURN }, name)
            assertTrue(assertNotNull(r.look).head.acceptedMillis in 8_000L..8_200L, "$name: quadros de antes do incidente ficaram")
        }
    }

    @Test
    fun turningThePhoneInTheHandForgetsThoseFramesAndHasALimit() {
        val h = Harness()
        h.startTo(Step.HAND)
        repeat(2) {
            h.run(6.0)
            h.protocol.onRotation(90)
            h.protocol.onRotation(0)
            h.runTo(Step.HAND)
        }
        assertEquals(2, h.prompts.count { it == LookPrompt.HAND_AGAIN })
        h.run(6.0)
        h.protocol.onRotation(270)
        assertEquals(Stage.RETURN, h.protocol.restartStage) // na 3ª, larga a etapa
        h.protocol.onRotation(0)
        val r = h.finish()
        assertEquals(3, r.interruptions)
        assertFalse(assertNotNull(r.look).head.measured)
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(24, assertNotNull(r.eightWay).totalHits)
    }

    @Test
    fun touchDoesNotPauseWhileTheHandIsOnThePhoneButTheSystemDoes() {
        val holding = setOf(Step.HAND_ASK, Step.HAND, Step.RETURN)
        for (at in Step.entries - setOf(Step.NOT_STARTED, Step.PAUSED, Step.FINISHED)) {
            val h = Harness(charsPerSecond = 19.0)
            h.startTo(at)
            h.run(0.3)
            h.protocol.onTouch()
            assertEquals(if (at in holding) at else Step.PAUSED, h.step)
            if (at !in holding) continue
            // Girou com ele na mão: a espera também é com a mão no celular.
            h.protocol.onRotation(90)
            h.protocol.onTouch()
            assertEquals(Step.WAIT_READY, h.step)
            h.protocol.pause()
            assertEquals(Step.PAUSED, h.step)
            h.protocol.onRotation(0)
            h.protocol.resume()
            assertComplete(h.finish())
        }
    }

    /** O toque vale pela etapa em que o dedo encostou, não por aquela em que soltou. */
    @Test
    fun aFingerRestingSinceTheReturnDoesNotPauseTheTargets() {
        val h = Harness()
        h.startTo(Step.RETURN)
        h.protocol.onTouchDown()
        h.runTo(Step.MOVED)
        h.run(0.5)
        h.protocol.onTouch()
        assertEquals(Step.MOVED, h.step)
        // Um toque de verdade nos 12 alvos pausa, também depois de um que nunca virou toque (o dedo arrastou).
        h.protocol.onTouchDown()
        assertEquals(Step.MOVED, h.step) // só ao soltar
        h.protocol.onTouch()
        assertEquals(Step.PAUSED, h.step)
        h.protocol.resume()
        assertComplete(h.finish())

        val dragged = Harness()
        dragged.startTo(Step.RETURN)
        dragged.protocol.onTouchDown()
        dragged.runTo(Step.MOVED)
        dragged.protocol.onTouchDown()
        dragged.protocol.onTouch()
        assertEquals(Step.PAUSED, dragged.step)
    }

    /** Continuar nos 12 alvos com o celular fora do lugar espera ele voltar para o lado e parar. */
    @Test
    fun resumingTheMovedTargetsWaitsForThePhoneToSettle() {
        val h = Harness()
        h.startTo(Step.MOVED)
        h.run(2.0)
        h.protocol.pause()
        h.aside = 0.0
        h.protocol.resume()
        h.run(6.0)
        assertEquals(Step.RETURN, h.step)
        h.aside = 11.0
        val r = h.finish()
        assertComplete(r)
        assertEquals(true, r.movedSettled)
        assertEquals(1, h.prompts.count { it == LookPrompt.RETURN })
    }

    @Test
    fun aPhoneHeldStillInTheHandIsNotTakenAsReturnedRightAway() {
        val h = Harness() // já parado ao lado desde o fim da fala
        h.startTo(Step.MOVED)
        assertTrue(assertNotNull(h.stepMillis[Step.RETURN]) / 1_000 in 3_500L..4_500L, "${h.stepMillis}")
    }

    @Test
    fun aPhoneThatNeverLeavesThePlaceIsMeasuredAsItIsAfterTheLimit() {
        val h = Harness(aside = 0.0)
        val r = h.finish()
        assertEquals(false, r.movedSettled)
        assertTrue(assertNotNull(h.stepMillis[Step.RETURN]) / 1_000 in 10_000L..11_000L, "${h.stepMillis}")
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(Verdict.SMALL_MOVEMENT, assertNotNull(r.look).verdicts[LookChange.HEAD])
    }

    @Test
    fun leavingEarlyKeepsWhatIsReadyAndNothingElse() {
        val h = Harness()
        h.startTo(Step.STILL)
        h.protocol.pause()
        assertFalse(h.protocol.hasStill)
        h.protocol.endEarly()
        assertEquals(Step.PAUSED, h.step) // nada medido ainda: sair é sair
        h.protocol.resume()
        h.runTo(Step.HAND)
        h.run(3.0)
        h.protocol.pause()
        h.protocol.endEarly()
        val r = h.result
        assertTrue(r.endedEarly)
        assertEquals(24 to 0, r.measured(LookModel.TODAY))
        assertNull(r.eightWay)
        assertEquals(12, assertNotNull(assertNotNull(r.look).models.getValue(LookModel.TODAY).areas).hits)

        val late = Harness()
        late.startTo(Step.ARROWS)
        late.run(5.0)
        late.protocol.pause()
        late.protocol.endEarly()
        assertEquals(24 to 12, late.result.measured(LookModel.HEAD))
        assertNull(late.result.eightWay)
    }

    @Test
    fun calibrationWithoutEyesRetriesByVoiceThenGivesUp() {
        val fourth = GridLayouts.ninePoints()[3]
        val h = Harness(noFace = { it.step == Step.CALIBRATION && (LookPrompt.CALIBRATION_RESTART !in it.prompts || it.protocol.displayTarget == fourth) })
        val r = h.finish()
        assertNull(r.look)
        assertEquals(1, r.calibrationRestarts)
        assertEquals(fourth, r.failedPoint)
        assertTrue(LookPrompt.RETRY_POINT in h.prompts)
        assertEquals(LookPrompt.CALIBRATION_GAVE_UP, h.prompts.last())

        val recovered = Harness(noFace = { it.step == Step.CALIBRATION && LookPrompt.CALIBRATION_RESTART !in it.prompts }).finish()
        assertComplete(recovered)
        assertNull(recovered.failedPoint)
    }

    @Test
    fun aLostTargetIsSkippedAndThreeInARowEndTheTestWithTheRest() {
        for (at in listOf(Step.STILL, Step.MOVED, Step.ARROWS)) {
            val one = Harness(noFace = { it.step == at && it.lit(at).size.let { k -> k == 5 || k == 6 } }).finish() // o alvo e a 2ª tentativa
            val n = one.stillSkipped + one.movedSkipped + one.arrowsSkipped
            assertEquals(1, n, "$at")
            assertFalse(one.signalLost)
            val cut = Harness(noFace = { it.step == at && it.lit(at).size > 5 }).finish()
            assertTrue(cut.signalLost, "$at")
            if (at == Step.STILL) assertEquals(5, assertNotNull(cut.look).models.getValue(LookModel.TODAY).still.measured)
            if (at == Step.MOVED) assertEquals(24 to 5, cut.measured(LookModel.TODAY))
            if (at == Step.ARROWS) assertTrue(assertNotNull(cut.eightWay).measured < 8)
        }
    }

    @Test
    fun startsOnlyInPortraitWithTheScreenRedrawn() {
        val h = Harness(rotation = 90)
        h.protocol.screen = ScreenGeometry(2340, 1080, 385f, 385f)
        h.protocol.start()
        h.run(3.0)
        assertEquals(LookPrompt.WRONG_ORIENTATION, h.prompts.last())
        h.protocol.onRotation(0)
        h.run(3.0)
        assertEquals(Step.WAIT_READY, h.step) // girou, mas a tela ainda não foi redesenhada
        h.protocol.screen = PHONE_PORTRAIT
        assertEquals(PHONE_PORTRAIT, h.finish().screen)
    }

    /** A 2ª execução soma; a 3ª vale com a anterior, nunca três; outra tela, botão ou execução sem sinal não somam. */
    @Test
    fun eightWayRunsAddThePreviousOne() {
        val runs = EightWayRuns()
        fun run(noFace: (Harness) -> Boolean = { false }) = assertNotNull(Harness(noFace = noFace).finish().eightWay)
        assertFalse(runs.hasPrevious)
        assertEquals(1, runs.add(PHONE_PORTRAIT, run()).runs)
        val two = runs.add(PHONE_PORTRAIT, run())
        assertEquals(2 to 48, two.runs to two.totalHits)
        assertEquals(Verdict.PASSED, LookCriteria.eightWay(two))
        val bad = run().let { it.copy(hits = it.hits.mapValues { 1 }) }
        val third = runs.add(PHONE_PORTRAIT, bad)
        assertEquals(2 to 32, third.runs to third.totalHits)
        assertEquals(2 to 16, runs.add(PHONE_PORTRAIT, bad).let { it.runs to it.totalHits })

        val lost = run(noFace = { it.step == Step.ARROWS })
        assertEquals(1, runs.add(PHONE_PORTRAIT, lost).runs)
        assertEquals(2 to 32, runs.add(PHONE_PORTRAIT, run()).let { it.runs to it.totalHits }) // a sem sinal não tomou o lugar
        assertEquals(1, runs.add(PHONE_PORTRAIT.copy(xdpi = 400f), run()).runs)
        runs.clear()
        assertFalse(runs.hasPrevious)
        assertEquals(1, runs.add(PHONE_PORTRAIT, run()).runs)
    }

    /** Mexer entre a pausa e a volta, no meio dos 24 alvos: tudo é medido de novo no lugar novo, sem juntar os dois. */
    @Test
    fun movingDuringAPauseInTheStillTargetsDoesNotLeakIntoThem() {
        val h = Harness()
        h.startTo(Step.STILL)
        h.run(10.0)
        h.protocol.pause()
        h.base = 6.0
        h.protocol.resume()
        assertComplete(h.finish())
    }

    /** Com ruído de câmera o roteiro anda igual e tudo é medido. */
    @Test
    fun noisyFramesStillFillEveryStage() {
        for (seed in 1L..5L) {
            val r = Harness(seed = seed, noise = 1.0).finish()
            for (m in LookModel.entries) assertEquals(24 to 12, r.measured(m), "$seed $m")
            assertEquals(24, assertNotNull(r.eightWay).measured)
            assertNotEquals(false, r.movedSettled)
        }
    }
}
