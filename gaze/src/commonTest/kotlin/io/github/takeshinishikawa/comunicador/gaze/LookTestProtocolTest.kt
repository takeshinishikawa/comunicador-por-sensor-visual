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
    /**
     * A pessoa olha exatamente o alvo (ou 4 cm além da borda na seta) 250 ms depois do bipe, e longe do meio enquanto leva o celular;
     * [noise] = ruído dos quadros.
     */
    private class Harness(
        seed: Long = 5L,
        private val charsPerSecond: Double = Double.POSITIVE_INFINITY,
        noise: Double = 0.0,
        rotation: Int = 0,
        /** O que faz com o celular na mão ou sendo devolvido, a cada quadro: [right], [up], [yaw], [pitch]. */
        var handle: Harness.() -> Unit = { follow() },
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

        /** Onde está o celular (cm, graus): na calibração, zero. */
        var right = 0.0
        var up = 0.0
        var yaw = 0.0
        var pitch = 0.0
        private var towards: PhoneCue? = null

        /** Quadros que ainda anda depois de encaixar: para dentro da folga, não na beira. */
        private var inward = 0

        /** Instante de cada bipe do guia e se a voz falava ou não havia rosto. */
        val guideBeeps = mutableListOf<Pair<Long, Boolean>>()

        /** Instante em que cada fala começou. */
        val spokenAtMillis = mutableListOf<Pair<Long, LookPrompt>>()
        private var pendingId: Int? = null
        private var spokenAt = 0L
        private var beepAt = 0L
        private var gaze = at(GridTarget(0.5f, 0.5f), null)
        private var next = gaze

        val step get() = protocol.step
        val result get() = assertNotNull(protocol.result)

        override fun say(id: Int, prompt: LookPrompt) {
            prompts += prompt
            spokenAtMillis += clock.nowNanos() / 1_000_000 to prompt
            pendingId = id
            spokenAt = clock.nowNanos()
        }

        override fun stopSpeech() {
            pendingId = null
        }

        override fun beep(beep: GuidedBeep) {
            beeps += beep
            if (beep == GuidedBeep.GUIDE) guideBeeps += clock.nowNanos() / 1_000_000 to (protocol.speaking || protocol.guide?.seesFace != true)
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

        val place get() = protocol.place
        fun handMillis() = HANDS_ON.sumOf { stepMillis[it] ?: 0L } / 1_000

        /** Leva o celular para onde o guia manda, [cm] por quadro (~10 cm/s), até um pouco depois de encaixar; devolve sempre na altura do suporte. */
        fun follow(cm: Double = 0.33) {
            if (place == PhonePlace.STAND) {
                up -= up.coerceIn(-cm, cm)
                yaw = 0.0
                pitch = 0.0
            }
            val g = protocol.guide ?: return
            val cue = g.cue
            if (cue != null) {
                towards = cue
                inward = 4
            } else if (inward-- <= 0) {
                towards = null
            }
            when (towards) {
                PhoneCue.RIGHT -> right += cm
                PhoneCue.LEFT -> right -= cm
                PhoneCue.UP -> up += cm
                PhoneCue.DOWN -> up -= cm
                else -> Unit
            }
        }

        /** Em vez de deslizar, gira o celular para levar o rosto ao molde, e insiste. */
        fun turnInstead() {
            when (place) {
                PhonePlace.RIGHT -> yaw = (yaw - 0.5).coerceAtLeast(-14.0)
                PhonePlace.LEFT -> yaw = (yaw + 0.5).coerceAtMost(14.0)
                PhonePlace.TOP -> pitch = (pitch - 0.5).coerceAtLeast(-14.0)
                PhonePlace.BOTTOM -> pitch = (pitch + 0.5).coerceAtMost(14.0)
                else -> follow()
            }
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
            if (step in HANDS_ON) handle()
            scene.apply(Move(phoneRight = right, phoneUp = up, phoneYawDeg = yaw, phonePitchDeg = pitch))
            val at = if (protocol.guide != null) AWAY else if (now - beepAt < 250_000_000L) gaze else next
            val f = lids(this, scene.frame(at))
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
            runUntil(maxSeconds = 900) { step == Step.FINISHED }
            return result
        }

        fun lit(step: Step) = lit.filter { it.first == step }
        fun count(prompt: LookPrompt) = prompts.count { it == prompt }

        private companion object {
            val HANDS_ON = setOf(Step.HAND_ASK, Step.HAND_GUIDE, Step.HAND, Step.RETURN)
            val AWAY = Vec(9.0, -12.0, 0.0)
        }
    }

    private fun ask(place: PhonePlace) = when (place) {
        PhonePlace.MIDDLE -> LookPrompt.AT_MIDDLE
        PhonePlace.RIGHT -> LookPrompt.AT_RIGHT
        PhonePlace.LEFT -> LookPrompt.AT_LEFT
        PhonePlace.TOP -> LookPrompt.AT_TOP
        PhonePlace.BOTTOM -> LookPrompt.AT_BOTTOM
        PhonePlace.STAND -> LookPrompt.RETURN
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
            listOf(LookPrompt.PREPARATION, LookPrompt.STILL_INTRO, LookPrompt.HAND) +
                listOf(LookPrompt.AT_MIDDLE, LookPrompt.AT_RIGHT, LookPrompt.AT_LEFT, LookPrompt.AT_TOP, LookPrompt.AT_BOTTOM).flatMap { listOf(it, LookPrompt.HOLD) } +
                listOf(LookPrompt.RETURN, LookPrompt.RELEASE, LookPrompt.ARROWS, LookPrompt.FINISHED),
            h.prompts,
        )
        assertEquals(HandPlaces(5, emptyList()), r.hand)
        assertEquals(setOf(GuidedBeep.TARGET, GuidedBeep.GUIDE, GuidedBeep.END), h.beeps.toSet()) // nunca acerto nem erro
        assertEquals(true, r.movedSettled)
        assertEquals(emptyList(), LookSummary.incidents(r))
        assertEquals(1f, h.protocol.progress)

        assertEquals(GridLayouts.ninePoints(), h.lit(Step.CALIBRATION).map { it.second })
        val still = h.lit(Step.STILL).map { it.second }
        assertEquals(24, still.size)
        assertEquals(GRID_3X4_CENTERS.toSet(), still.filter { t -> still.count { it == t } == 1 }.toSet())
        val areas = (0 until 6).map(LookTrial.AREAS::target).toSet()
        assertEquals(areas, still.filter { t -> still.count { it == t } == 2 }.toSet())
        assertEquals(List(5) { GridTarget(0.5f, 0.5f) }, h.lit(Step.HAND).map { it.second })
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

    /** Velocidade é princípio do produto: com falas a ~19 caracteres/s (1,3×), no máximo 220 s, e só a mão e a devolução cresceram. */
    @Test
    fun aCleanRunTakesLessThan220Seconds() {
        val h = Harness(charsPerSecond = 19.0)
        val r = h.finish()
        println("OLHAR roteiro com fala: ${r.durationMillis} ms; por passo (s): " + h.stepMillis.entries.joinToString { "${it.key} ${cm(it.value / 1e6)}" })
        assertComplete(r)
        assertTrue(r.durationMillis in 170_000L..220_000L, "${r.durationMillis} ms")
        val hand = h.handMillis()
        assertTrue(r.durationMillis - hand < 125_000L, "o resto do teste ficou mais lento: ${r.durationMillis - hand} ms")
    }

    /** Quem não leva o celular ouve as correções, perde duas posições e segue sem a mudança 1. */
    @Test
    fun aPhoneThatStaysPutLosesTwoPlacesAndTheTestGoesOn() {
        val h = Harness(handle = { if (place != PhonePlace.MIDDLE && step != Step.RETURN) Unit else follow() })
        val r = h.finish()
        assertEquals(HandPlaces(1, listOf(PlaceLoss.TIME, PlaceLoss.TIME)), r.hand)
        assertTrue(h.count(LookPrompt.MORE_RIGHT) in 5..7 && h.count(LookPrompt.MORE_LEFT) in 5..7, "${h.prompts}")
        assertEquals(1, h.count(LookPrompt.NEXT_POSITION))
        assertEquals(1, h.count(LookPrompt.HAND_SKIPPED))
        assertFalse(LookPrompt.AT_TOP in h.prompts)
        val head = assertNotNull(r.look).head
        assertFalse(head.measured)
        assertTrue(head.acceptedMillis in 2_200L..2_300L, "$head")
        assertEquals(0 to 0, r.measured(LookModel.HEAD))
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(24, assertNotNull(r.eightWay).totalHits)
        assertEquals(true, r.movedSettled)
        assertEquals(listOf("celular na mão: 1 de 5 posições medidas; perdidas: 2 sem encaixar a tempo. Refaça a execução"), LookSummary.incidents(r))
        assertEquals(
            "faltaram posições com o celular na mão: 2,2 s medidos de 8,0",
            LookSummary.verdicts(r.look!!, r.eightWay).first().detail,
        )
        // Só andou depois de ouvir a correção: basta.
        val later = Harness(handle = { if (place == PhonePlace.MIDDLE || step == Step.RETURN || prompts.last().name.startsWith("MORE")) follow() })
        assertComplete(later.finish())
        assertEquals(HandPlaces(5, emptyList()), later.result.hand)
    }

    /** Uma posição perdida ainda dá os 8 s; qual delas e por quê não importa. */
    @Test
    fun fourPlacesAreEnough() {
        for (missing in PhonePlace.HAND) {
            val r = Harness(lids = { h, f -> if (h.place == missing) f.copy(openLeft = 0.02f, openRight = 0.02f, eyeBlinkLeft = 0.9f, eyeBlinkRight = 0.9f) else f })
                .also { assertComplete(it.finish()) }
            assertEquals(HandPlaces(4, listOf(PlaceLoss.EYES)), r.result.hand)
            assertEquals(1, r.count(LookPrompt.EYES_UNSEEN), "$missing")
            assertTrue(assertNotNull(r.result.look).head.acceptedMillis in 8_800L..9_100L)
            assertEquals(if (missing == PhonePlace.BOTTOM) 0 else 1, r.count(LookPrompt.NEXT_POSITION)) // depois da última não há próxima
        }
    }

    @Test
    fun turningInsteadOfSlidingIsToldAndNeverMeasured() {
        val h = Harness(charsPerSecond = 19.0, handle = { turnInstead() })
        val r = h.finish()
        assertEquals(HandPlaces(1, listOf(PlaceLoss.TURNED, PlaceLoss.TURNED)), r.hand)
        assertTrue(h.count(LookPrompt.TURNED) >= 4, "${h.prompts}")
        assertFalse(assertNotNull(r.look).head.measured)
        assertEquals(24, assertNotNull(r.eightWay).totalHits)
        // O 1º aviso não espera os 4 s das outras correções.
        val asked = h.spokenAtMillis.first { it.second == LookPrompt.AT_RIGHT }
        val warned = h.spokenAtMillis.first { it.second == LookPrompt.TURNED }
        assertTrue(warned.first - asked.first - LookPrompt.AT_RIGHT.text.length / 19.0 * 1_000 in 1_900.0..2_300.0, "$asked $warned")
        // Obedeceu ao aviso: mede tudo.
        val obeys = Harness(handle = {
            if (prompts.last() == LookPrompt.TURNED) { yaw -= yaw.coerceIn(-1.0, 1.0); pitch -= pitch.coerceIn(-1.0, 1.0) }
            if (LookPrompt.TURNED in prompts.takeLastWhile { it != place?.let(::ask) }) follow() else turnInstead()
        })
        assertComplete(obeys.finish())
        assertEquals(HandPlaces(5, emptyList()), obeys.result.hand)
    }

    /** Sair no meio da medida joga fora aquela posição inteira, guia de novo e mede do começo; na 3ª saída, larga. */
    @Test
    fun leavingThePlaceWhileMeasuringLeavesNoFrames() {
        fun leaver(times: Int) = Harness().apply {
            var left = 0
            var since = 0L
            handle = {
                follow()
                if (place == PhonePlace.RIGHT && protocol.collecting) {
                    if (since == 0L) since = clock.nowNanos()
                    if (left < times && clock.nowNanos() - since > 1_500_000_000L) up += 1.0
                } else {
                    if (since != 0L) left++
                    since = 0L
                }
            }
        }
        for (times in 1..2) {
            val h = leaver(times)
            assertComplete(h.finish())
            assertEquals(times, h.count(LookPrompt.MOVED_AWAY))
            assertEquals(HandPlaces(5, emptyList()), h.result.hand)
            assertTrue(assertNotNull(h.result.look).head.acceptedMillis in 11_000L..11_300L, "${h.result.look?.head}")
        }
        val h = leaver(9)
        assertTrue(assertNotNull(h.finish().look).head.measured)
        assertEquals(HandPlaces(4, listOf(PlaceLoss.MOVED_AWAY)), h.result.hand)
        assertEquals(2, h.count(LookPrompt.MOVED_AWAY))
    }

    /** Rosto que some na medida: refaz a posição e diz o motivo certo, não "saiu do lugar". */
    @Test
    fun aFaceLostWhileMeasuringIsNotCalledLeavingThePlace() {
        var since = 0L
        val h = Harness(noFace = {
            val measuring = it.protocol.place == PhonePlace.LEFT && it.protocol.collecting
            if (measuring && since == 0L) since = it.clock.nowNanos()
            since != 0L && it.clock.nowNanos() - since in 500_000_000L..1_200_000_000L
        })
        assertComplete(h.finish())
        assertEquals(1, h.count(LookPrompt.FACE_LOST))
        assertEquals(0, h.count(LookPrompt.MOVED_AWAY))
        assertEquals(HandPlaces(5, emptyList()), h.result.hand)
    }

    /** Um instante fora do lugar não refaz a medida, mas também não entra nela. */
    @Test
    fun aShortSlipIsSkippedNotRestarted() {
        val h = Harness()
        var slips = 0
        var before = 0
        var out = 0
        h.handle = {
            follow()
            // Conta feita no quadro seguinte: o que estava fora do lugar não entrou.
            val accepted = protocol.attemptMotion?.accepted ?: 0
            if (protocol.collecting && !protocol.inPlace) {
                assertEquals(before, accepted)
                out++
            }
            before = accepted
            if (place == PhonePlace.TOP && protocol.collecting && slips < 6) up += if (slips++ % 2 == 0) 8.0 else -8.0
        }
        assertComplete(h.finish())
        assertEquals(6, slips)
        assertEquals(3, out)
        assertEquals(0, h.count(LookPrompt.MOVED_AWAY))
        assertEquals(HandPlaces(5, emptyList()), h.result.hand)
    }

    /** Ninguém segura na mesma inclinação do suporte: os lados partem do meio medido na mão, não da calibração. */
    @Test
    fun theSidesStartFromTheMiddleInTheHand() {
        for ((y, p) in listOf(9.0 to -9.0, -9.0 to 9.0)) {
            val h = Harness(handle = {
                follow()
                if (step == Step.HAND_ASK) { yaw = y; pitch = p }
            })
            assertComplete(h.finish())
            assertEquals(HandPlaces(5, emptyList()), h.result.hand)
            assertEquals(0, h.count(LookPrompt.TURNED))
        }
    }

    /** Meio perdido: os lados partem da última posição vista; nunca visto, da calibração. */
    @Test
    fun aLostMiddleStillGivesTheSidesAReference() {
        // Segura 5 cm acima e 8° virado e não sai de lá até a voz pedir um lado.
        val h = Harness(handle = { if (step == Step.HAND_ASK || place == PhonePlace.MIDDLE) { up = 9.0; yaw = 8.0 } else follow() })
        h.startTo(Step.HAND_ASK)
        h.runUntil { h.place == PhonePlace.RIGHT }
        assertEquals(9.0, h.up)
        assertComplete(h.finish())
        assertEquals(HandPlaces(4, listOf(PlaceLoss.TIME)), h.result.hand)
        assertEquals(0, h.count(LookPrompt.TURNED))

        val unseen = Harness(noFace = { it.place == PhonePlace.MIDDLE })
        assertComplete(unseen.finish())
        assertTrue(unseen.count(LookPrompt.FACE_LOST) >= 4)
        assertEquals(HandPlaces(4, listOf(PlaceLoss.TIME)), unseen.result.hand)
    }

    /** O limite só conta com a voz calada sobre o lugar: fala lenta não rouba tempo de quem procura. */
    @Test
    fun theLimitStartsAfterTheVoiceSaysThePlace() {
        for (speed in listOf(5.0, 19.0)) {
            val h = Harness(charsPerSecond = speed, handle = { if (place != PhonePlace.RIGHT) follow() })
            h.startTo(Step.HAND_ASK)
            h.runUntil { h.prompts.last() == LookPrompt.AT_RIGHT }
            val asked = h.clock.nowNanos()
            h.runUntil { h.prompts.last() == LookPrompt.NEXT_POSITION }
            val guided = (h.clock.nowNanos() - asked) / 1e9 - LookPrompt.AT_RIGHT.text.length / speed
            assertTrue(guided in 25.0..25.5, "$speed: $guided s")
        }
    }

    /** A correção não trava o guia: encaixou enquanto a voz falava, ela é cortada. */
    @Test
    fun fittingDuringACorrectionCutsIt() {
        val h = Harness(charsPerSecond = 4.0)
        h.handle = { if (place != PhonePlace.RIGHT || prompts.last() != LookPrompt.AT_RIGHT) follow(0.5) }
        h.startTo(Step.HAND_ASK)
        h.runUntil { h.prompts.last() == LookPrompt.MORE_RIGHT }
        val said = h.clock.nowNanos()
        h.runUntil { h.step == Step.HAND }
        val cut = (h.clock.nowNanos() - said) / 1_000_000
        assertTrue(cut < 1_500, "$cut ms") // a fala inteira levaria 9 s
        assertEquals(LookPrompt.HOLD, h.prompts.last())
        assertComplete(h.finish())
    }

    @Test
    fun theGuideBeepsFasterNearThePlaceAndIsMuteWhenItShouldBe() {
        val h = Harness(charsPerSecond = 19.0, handle = { follow(0.12) }, noFace = { it.place == PhonePlace.LEFT && it.clock.nowNanos() / 500_000_000L % 7 == 0L })
        assertComplete(h.finish())
        assertTrue(h.guideBeeps.none { it.second }, "bipe com a voz falando ou sem rosto")
        val gaps = h.guideBeeps.zipWithNext { a, b -> b.first - a.first }
        assertTrue(gaps.all { it >= 200 } && gaps.any { it in 200..234 }, "$gaps")
        val still = Harness(handle = { if (place != PhonePlace.RIGHT) follow() })
        still.startTo(Step.HAND_ASK)
        still.runUntil { still.prompts.last() == LookPrompt.AT_RIGHT }
        val before = still.guideBeeps.size
        still.runUntil { still.prompts.last() == LookPrompt.MORE_RIGHT }
        assertTrue(still.guideBeeps.drop(before).zipWithNext { a, b -> b.first - a.first }.all { it in 900..934 }, "${still.guideBeeps}")
    }

    /** A seta nunca contradiz a voz, e some quando o celular passou do lugar ou encaixou. */
    @Test
    fun theArrowSaysTheSameAsTheVoice() {
        val h = Harness(handle = { if (place != PhonePlace.TOP) follow() })
        h.startTo(Step.HAND_ASK)
        val sides = mapOf(PhonePlace.RIGHT to PhoneSide.RIGHT, PhonePlace.LEFT to PhoneSide.LEFT, PhonePlace.TOP to PhoneSide.UP)
        assertNull(h.protocol.phoneArrow)
        for ((place, side) in sides) {
            h.runUntil { h.place == place && h.protocol.guide != null }
            h.run(0.2)
            assertEquals(side, h.protocol.phoneArrow, "$place")
        }
        h.up += 20.0 // passou do lugar
        h.run(0.2)
        assertNull(h.protocol.phoneArrow)
        h.runUntil { h.prompts.last() == LookPrompt.MORE_DOWN }
        assertEquals(PhoneSide.DOWN, h.protocol.phoneArrow)
        h.runUntil { h.step == Step.HAND_GUIDE && h.place == PhonePlace.BOTTOM }
        h.runTo(Step.HAND)
        assertNull(h.protocol.phoneArrow)
        assertNull(h.protocol.guide) // na medida, só o ponto do meio
        assertEquals(GridTarget(0.5f, 0.5f), h.protocol.displayTarget)
        h.runTo(Step.RETURN)
        h.run(0.1)
        assertEquals(PhoneSide.RIGHT, h.protocol.phoneArrow)
        assertNull(h.protocol.displayTarget)
    }

    /** Sem a posição da cabeça não há como guiar: não mede a mão, pede a devolução e segue. */
    @Test
    fun aCameraWithoutHeadPoseSkipsTheGuide() {
        val h = Harness(lids = { _, f -> f.copy(headYaw = Float.NaN) }, handle = {})
        val r = h.finish()
        assertEquals(HandPlaces(0, emptyList()), r.hand)
        assertEquals(false, r.movedSettled)
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(24, assertNotNull(r.eightWay).totalHits)
    }

    /** O que uma pessoa pior possível gasta na mão e na devolução, tudo no limite: acaba, e a gravação de 10 min ainda cabe. */
    @Test
    fun theWorstPersonStillFinishes() {
        // Procura por 18 s em cada posição e sai duas vezes perto do fim da medida.
        val out = Harness(charsPerSecond = 19.0)
        var place: PhonePlace? = null
        var since = 0L
        var measuring = 0L
        var left = 0
        out.handle = {
            val now = clock.nowNanos()
            if (this.place != place) { place = this.place; left = 0; since = 0L }
            if (since == 0L && !protocol.speaking) since = now
            if (since != 0L && now - since > 18_000_000_000L) follow()
            if (protocol.collecting) {
                if (measuring == 0L) measuring = now
                if (left < 2 && now - measuring > 2_000_000_000L) up += 1.0
            } else {
                if (measuring != 0L) left++
                measuring = 0L
            }
        }
        val r = out.finish()
        println("OLHAR pior caso medindo tudo: ${r.durationMillis} ms, mão e devolução ${out.handMillis()} ms, ${r.hand}")
        assertEquals(HandPlaces(5, emptyList()), r.hand)
        val lost = Harness(charsPerSecond = 19.0, handle = {}).finish()
        println("OLHAR duas perdidas e nunca devolvido: ${lost.durationMillis} ms, ${lost.hand}")
        assertTrue(maxOf(r.durationMillis, lost.durationMillis) < 480_000L)
        assertEquals(24, assertNotNull(lost.eightWay).totalHits)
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
            if (lost == Step.HAND_GUIDE || lost == Step.HAND && forever) {
                assertTrue(LookPrompt.HAND_SKIPPED in h.prompts, name)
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
        for (at in listOf(Step.CALIBRATION, Step.STILL, Step.HAND_GUIDE, Step.HAND, Step.RETURN, Step.MOVED, Step.ARROWS)) {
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
        for (stuck in listOf(LookPrompt.PREPARATION, LookPrompt.STILL_INTRO, LookPrompt.HAND, LookPrompt.AT_RIGHT, LookPrompt.HOLD, LookPrompt.RETURN, LookPrompt.RELEASE, LookPrompt.ARROWS)) {
            val r = Harness(endless = { it == stuck }).finish()
            assertComplete(r)
            assertEquals(HandPlaces(5, emptyList()), r.hand, "$stuck")
        }
        // Correção, aviso de giro, de rosto, de saída e de perda.
        for (h in listOf<Harness.() -> Unit>({}, { turnInstead() })) {
            val r = Harness(handle = h, endless = { it.name.startsWith("MORE") || it in setOf(LookPrompt.TURNED, LookPrompt.NEXT_POSITION, LookPrompt.HAND_SKIPPED) }).finish()
            assertEquals(24, assertNotNull(r.eightWay).totalHits)
            assertEquals(2, assertNotNull(r.hand).lost.size)
        }
        val faceless = Harness(noFace = { it.step == Step.HAND_GUIDE || it.step == Step.RETURN }, endless = { it == LookPrompt.FACE_LOST }).finish()
        assertEquals(24, assertNotNull(faceless.eightWay).totalHits)
        val all = Harness(endless = { true }).finish()
        assertComplete(all)
        assertTrue(all.durationMillis < 630_000L, "${all.durationMillis}")
        // Muito lenta: tudo é dito e medido.
        assertComplete(Harness(charsPerSecond = 8.0).finish())
    }

    /** Quem encaixa no suporte e sai sem parar não estica a devolução além do limite, nem com a voz presa. */
    @Test
    fun aRestlessReturnHasALimit() {
        for (stuck in listOf(false, true)) {
            val h = Harness(charsPerSecond = 19.0, endless = { stuck && it == LookPrompt.RELEASE })
            var fitted = 0
            h.handle = {
                follow()
                if (step == Step.RETURN && protocol.guide == null && ++fitted % 15 == 0) right -= 6.0
            }
            val r = h.finish()
            assertEquals(false, r.movedSettled)
            val spent = assertNotNull(h.stepMillis[Step.RETURN]) / 1_000
            assertTrue(spent < 30_000 + 10_000, "$stuck: $spent ms")
        }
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
            Step.HAND_GUIDE to Stage.HAND,
            Step.HAND to Stage.HAND,
            Step.RETURN to Stage.RETURN,
            Step.MOVED to Stage.MOVED,
            Step.ARROWS to Stage.ARROWS,
        )
        for ((at, stage) in cases) for (turn in listOf(false, true)) {
            val name = "$at giro=$turn"
            val h = Harness()
            h.startTo(at)
            h.run(if (at in setOf(Step.RETURN, Step.HAND_GUIDE)) 0.4 else 2.5)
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
            val once = mapOf(Step.CALIBRATION to 9, Step.STILL to 24, Step.HAND to 5, Step.MOVED to 12, Step.ARROWS to 27)
            for ((s, n) in once) {
                val again = if (s == at) (if (s == Step.HAND) 0 else minOf(n, 2)) else if (at == Step.STILL && s == Step.CALIBRATION) n else 0
                assertEquals(n + again, h.lit(s).size, "$name $s")
            }
            // Já devolvido, não pede de novo: "meio palmo ao lado" duas vezes tiraria o rosto do quadro.
            assertEquals(if (at == Step.RETURN) 2 else 1, h.prompts.count { it == LookPrompt.RETURN }, name)
            assertTrue(assertNotNull(r.look).head.acceptedMillis in 11_000L..11_300L, "$name: quadros de antes do incidente ficaram")
        }
    }

    @Test
    fun turningThePhoneInTheHandForgetsThoseFramesAndHasALimit() {
        val h = Harness()
        h.startTo(Step.HAND)
        repeat(2) {
            h.runUntil { h.place == PhonePlace.TOP }
            h.protocol.onRotation(90)
            h.protocol.onRotation(0)
            h.runTo(Step.HAND)
            assertEquals(PhonePlace.MIDDLE, h.place) // do começo: o meio na mão pode ter mudado
        }
        assertEquals(2, h.prompts.count { it == LookPrompt.HAND_AGAIN })
        h.run(1.0)
        h.protocol.onRotation(270)
        assertEquals(Stage.RETURN, h.protocol.restartStage) // na 3ª, larga a etapa
        h.protocol.onRotation(0)
        val r = h.finish()
        assertEquals(3, r.interruptions)
        assertNull(r.hand)
        assertFalse(assertNotNull(r.look).head.measured)
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(24, assertNotNull(r.eightWay).totalHits)
    }

    @Test
    fun touchDoesNotPauseWhileTheHandIsOnThePhoneButTheSystemDoes() {
        val holding = setOf(Step.HAND_ASK, Step.HAND_GUIDE, Step.HAND, Step.RETURN)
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

    /** Continuar nos 12 alvos com o celular fora do lugar guia de volta, sem repetir o pedido; no lugar, só confere que está parado. */
    @Test
    fun resumingTheMovedTargetsWaitsForThePhoneToSettle() {
        val h = Harness()
        h.startTo(Step.MOVED)
        h.run(2.0)
        h.protocol.pause()
        h.right = 0.0
        h.handle = {}
        h.protocol.resume()
        h.run(8.0)
        assertEquals(Step.RETURN, h.step)
        assertEquals(PhoneSide.RIGHT, h.protocol.phoneArrow)
        assertEquals(LookPrompt.MORE_RIGHT, h.prompts.last())
        h.handle = { follow() }
        val r = h.finish()
        assertComplete(r)
        assertEquals(true, r.movedSettled)
        assertEquals(1, h.count(LookPrompt.RETURN))

        val there = Harness()
        there.startTo(Step.MOVED)
        there.protocol.pause()
        val said = there.prompts.size
        there.protocol.resume()
        there.runTo(Step.RETURN)
        there.run(1.7)
        assertEquals(Step.MOVED, there.step)
        assertEquals(said, there.prompts.size)
    }

    /** Encaixar no suporte não basta: manda soltar e espera 1,5 s parado depois da fala; mexeu ao soltar, espera de novo. */
    @Test
    fun theReturnWaitsForTheHandToLetGo() {
        val h = Harness(charsPerSecond = 19.0)
        h.startTo(Step.RETURN)
        h.runUntil { h.prompts.last() == LookPrompt.RELEASE }
        h.runUntil { !h.protocol.speaking }
        h.run(1.0)
        assertEquals(Step.RETURN, h.step)
        h.right += 2.0 // a mão soltou
        h.run(1.2)
        assertEquals(Step.RETURN, h.step)
        h.run(0.6)
        assertEquals(Step.MOVED, h.step)
        assertComplete(h.finish())
        // Passou pelo lugar sem parar: não encaixa.
        val passing = Harness(handle = { if (step == Step.RETURN) { up = 0.0; if (right < 25) right += 0.33 } else follow() })
        passing.startTo(Step.RETURN)
        passing.run(20.0)
        assertFalse(LookPrompt.RELEASE in passing.prompts)
    }

    @Test
    fun aPhoneThatNeverLeavesThePlaceIsMeasuredAsItIsAfterTheLimit() {
        val h = Harness(handle = { if (step == Step.RETURN) { right = 0.0; up = 0.0 } else follow() })
        val r = h.finish()
        assertEquals(false, r.movedSettled)
        assertTrue(assertNotNull(h.stepMillis[Step.RETURN]) / 1_000 in 30_000L..31_000L, "${h.stepMillis}")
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
        h.right = 6.0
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
