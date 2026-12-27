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
 * Teste do olhar de ponta a ponta com as peças reais: roteiro → coletor → [LookTrial] → [EightWayTrial], com relógio e
 * fala falsos e uma pessoa do [EyeScene] que obedece à voz e olha o ponto aceso ou, nas setas, o lado que **ouviu**. Sanidade, não evidência.
 */
class LookTestProtocolTest {
    /**
     * A pessoa olha exatamente o ponto 250 ms depois do bipe e, nas setas, 4 cm além da borda 860 ms depois de ouvir o lado, sem usar a
     * tela; e longe do meio enquanto leva o celular. [noise] = ruído dos quadros.
     */
    private class Harness(
        seed: Long = 5L,
        private val charsPerSecond: Double = Double.POSITIVE_INFINITY,
        noise: Double = 0.0,
        rotation: Int = 0,
        /** O que faz com o celular quando a voz pede para mexer nele, a cada quadro: [right], [up], [yaw], [pitch]. */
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

        /** (etapa, alvo, seta) no instante de cada bipe de alvo ou lado falado. */
        val lit = mutableListOf<Triple<Step, GridTarget?, EightWay?>>()
        val stepMillis = LinkedHashMap<Step, Long>()
        var cameraOff = false

        /** Onde está o celular (cm, graus): na calibração, zero. */
        var right = 0.0
        var up = 0.0
        var yaw = 0.0
        var pitch = 0.0

        /** Para [lids]: graus somados à altura medida. */
        var pitchOffset = 0f
        private var towards: PhoneCue? = null

        /** Quadros que ainda anda depois de encaixar: para dentro da folga, não na beira. */
        private var inward = 0

        /** Instante de cada bipe do guia e se a voz falava ou não havia rosto. */
        val guideBeeps = mutableListOf<Pair<Long, Boolean>>()

        /** Instante em que cada fala começou. */
        val spokenAtMillis = mutableListOf<Pair<Long, LookPrompt>>()
        private var pendingId: Int? = null
        private var spokenAt = 0L
        private var gaze = at(GridTarget(0.5f, 0.5f))
        private var next = gaze
        private var arrivesAt = 0L

        /** (instante do fim da última fala, instante do quadro) de cada quadro aceito nas setas, em ms. */
        val arrowFrames = mutableListOf<Pair<Long, Long>>()
        private var saidAt = 0L

        val step get() = protocol.step
        val result get() = assertNotNull(protocol.result)

        override fun say(id: Int, prompt: LookPrompt) {
            prompts += prompt
            spokenAtMillis += clock.nowNanos() / 1_000_000 to prompt
            pendingId = id
            spokenAt = clock.nowNanos()
            val way = heard[prompt] ?: return
            lit += Triple(protocol.step, protocol.displayTarget, protocol.displayArrow)
            look(side(way), spokenAt + (prompt.text.length / charsPerSecond * 1e9).toLong() + 860_000_000L)
        }

        private fun look(at: Vec, arrives: Long) {
            if (clock.nowNanos() >= arrivesAt) gaze = next
            next = at
            arrivesAt = arrives
        }

        override fun stopSpeech() {
            pendingId = null
        }

        override fun beep(beep: GuidedBeep) {
            beeps += beep
            if (beep == GuidedBeep.GUIDE) guideBeeps += clock.nowNanos() / 1_000_000 to (protocol.speaking || protocol.guide?.seesFace != true)
            if (beep != GuidedBeep.TARGET) return
            lit += Triple(protocol.step, protocol.displayTarget, protocol.displayArrow)
            look(at(protocol.displayTarget ?: GridTarget(0.5f, 0.5f)), clock.nowNanos() + 250_000_000L)
        }

        private fun side(way: EightWay) =
            Vec(way.dx * (PHONE_PORTRAIT.widthCm / 2.0 + 4), way.dy * (PHONE_PORTRAIT.heightCm / 2.0 + 4), 0.0)

        private fun at(t: GridTarget) =
            Vec(PHONE_PORTRAIT.xCm(t.xFrac - 0.5f).toDouble(), -PHONE_PORTRAIT.yCm(t.yFrac - 0.5f).toDouble(), 0.0)

        /** Leva o celular para onde o guia manda, [cm] por quadro (~10 cm/s), até um pouco depois de encaixar; sem guia, de volta à calibração. */
        fun follow(cm: Double = 0.33) {
            if (step == Step.BACK_TO_PLACE) {
                right -= right.coerceIn(-cm, cm)
                up -= up.coerceIn(-cm, cm)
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

        fun step() {
            clock.advanceNanos(FRAME_NANOS_30FPS)
            stepMillis[step] = (stepMillis[step] ?: 0L) + FRAME_NANOS_30FPS / 1_000
            val now = clock.nowNanos()
            val id = pendingId
            if (id != null && !endless(prompts.last()) && now - spokenAt >= prompts.last().text.length / charsPerSecond * 1e9) {
                pendingId = null
                saidAt = now
                protocol.onSpeechDone(id, audible)
            }
            protocol.onTick()
            if (step in HANDS_ON) handle()
            scene.apply(Move(phoneRight = right, phoneUp = up, phoneYawDeg = yaw, phonePitchDeg = pitch))
            val at = if (protocol.guide != null) AWAY else if (now < arrivesAt) gaze else next
            val f = lids(this, scene.frame(at))
            if (!cameraOff) protocol.onFrame(if (noFace(this)) FaceFeatures.noFace(f.tsNanos) else f)
            if (step == Step.ARROWS && protocol.collector?.lastFrameAccepted == true && !protocol.speaking) arrowFrames += saidAt / 1_000_000 to now / 1_000_000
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
            val HANDS_ON = setOf(Step.ADJUST_PHONE, Step.BACK_TO_PLACE, Step.MOVE_PHONE)
            val AWAY = Vec(9.0, -12.0, 0.0)

            /** O que cada fala manda olhar, escrito aqui de novo: trocar duas falas no roteiro tem de aparecer como erro. */
            val heard = mapOf(
                "Meio." to EightWay.CENTER, "Cima." to EightWay.UP, "Cima e direita." to EightWay.UP_RIGHT, "Direita." to EightWay.RIGHT,
                "Baixo e direita." to EightWay.DOWN_RIGHT, "Baixo." to EightWay.DOWN, "Baixo e esquerda." to EightWay.DOWN_LEFT,
                "Esquerda." to EightWay.LEFT, "Cima e esquerda." to EightWay.UP_LEFT,
            ).mapKeys { (text, _) -> LookPrompt.entries.single { it.text == text } }
        }
    }

    private fun LookTestResult.measured(m: LookModel) = assertNotNull(look).models.getValue(m).let { it.still.measured to it.moved.measured }

    /** Tudo o que uma execução precisa entregar, também depois de um incidente. */
    private fun assertComplete(r: LookTestResult) {
        for (m in LookModel.entries) assertEquals(24 to 12, r.measured(m), "$m")
        val look = assertNotNull(r.look)
        // Pessoa exata: um alvo trocado, ou um quadro de outra posição no meio, apareceria como erro de vários cm.
        assertTrue(look.models.getValue(LookModel.TODAY).still.meanErrorCm < 0.6f, "${look.models[LookModel.TODAY]?.still}")
        assertTrue(look.models.getValue(LookModel.RECENTER).moved.meanErrorCm < 1.5f, "${look.models[LookModel.RECENTER]?.moved}")
        assertTrue(look.models.getValue(LookModel.TODAY).moved.meanErrorCm > 3f)
        assertTrue(assertNotNull(look.headRangeStill).horizontalDegrees < 0.5f, "o parado viu o celular andar: ${look.headRangeStill}")
        assertEquals(AreaScore(12, 12, 12), look.models.getValue(LookModel.TODAY).areas)
        val s = assertNotNull(r.eightWay)
        assertEquals(24, s.measured)
        assertEquals(24, s.totalHits, "$s")
        assertFalse(r.signalLost || r.endedEarly || r.leftPlace)
        assertEquals(listOf(Step.CALIBRATION, Step.STILL, Step.MOVED, Step.ARROWS), r.positions.keys.toList())
    }

    @Test
    fun oneRunMeasuresTheThreeModelsAndTheEightWays() {
        val h = Harness()
        val r = h.finish()
        assertComplete(r)
        assertEquals(
            listOf(LookPrompt.PREPARATION, LookPrompt.STILL_INTRO, LookPrompt.MOVE_PHONE, LookPrompt.RELEASE, LookPrompt.ARROWS, LookPrompt.FINISHED),
            h.prompts.filter { !it.name.startsWith("LOOK_") },
        )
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
        assertEquals(GRID_3X4_CENTERS.toSet(), h.lit(Step.MOVED).map { it.second }.toSet())
        assertEquals(12, h.lit(Step.MOVED).size)
        val arrows = h.lit(Step.ARROWS)
        assertEquals(27, arrows.size)
        assertEquals(arrows.map { (it.third ?: EightWay.CENTER).prompt }, h.prompts.filter { it.name.startsWith("LOOK_") })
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

    /** A medida de cada seta espera 1,0 s depois do **fim** da fala, também com fala lenta, e dura 0,8 s. */
    @Test
    fun arrowsAreMeasuredOneSecondAfterTheVoice() {
        for (speed in listOf(8.0, 19.0)) {
            val h = Harness(charsPerSecond = speed)
            assertComplete(h.finish())
            val each = h.arrowFrames.groupBy({ it.first }, { it.second }).toList()
            assertEquals(27, each.size)
            for ((said, frames) in each) {
                assertTrue(frames.first() - said in 1_000L..1_070L, "$speed: 1º quadro ${frames.first() - said} ms depois da fala")
                assertTrue(frames.last() - frames.first() in 730L..800L, "$speed: ${frames.last() - frames.first()} ms")
            }
        }
    }

    /** Velocidade é princípio do produto: com falas a ~19 caracteres/s (1,3×). */
    @Test
    fun aCleanRunTakesLessThan180Seconds() {
        val h = Harness(charsPerSecond = 19.0)
        val r = h.finish()
        println("OLHAR roteiro com fala: ${r.durationMillis} ms; por passo (s): " + h.stepMillis.entries.joinToString { "${it.key} ${cm(it.value / 1e6)}" })
        assertComplete(r)
        assertTrue(r.durationMillis in 120_000L..180_000L, "${r.durationMillis} ms")
        assertTrue(assertNotNull(h.stepMillis[Step.ARROWS]) < 70_000_000L, "${h.stepMillis}")
    }

    // --- levar o celular ao novo lugar ----------------------------------------------------------------------------

    /** Girar em vez de deslizar é dito antes das outras correções e nunca encaixa. */
    @Test
    fun turningInsteadOfSlidingIsToldAndNeverFits() {
        val h = Harness(charsPerSecond = 19.0, handle = { yaw = (yaw - 0.5).coerceAtLeast(-14.0) })
        val r = h.finish()
        assertTrue(h.count(LookPrompt.TURNED) >= 4, "${h.prompts}")
        assertFalse(LookPrompt.RELEASE in h.prompts)
        assertEquals(false, r.movedSettled)
        val asked = h.spokenAtMillis.first { it.second == LookPrompt.MOVE_PHONE }
        val warned = h.spokenAtMillis.first { it.second == LookPrompt.TURNED }
        assertTrue(warned.first - asked.first - LookPrompt.MOVE_PHONE.text.length / 19.0 * 1_000 in 1_900.0..2_300.0, "$asked $warned")
    }

    /** O limite só conta com o pedido já dito: fala lenta não rouba tempo de quem leva o celular. */
    @Test
    fun theLimitStartsAfterTheVoiceAsks() {
        for (speed in listOf(8.0, 19.0)) {
            val h = Harness(charsPerSecond = speed, handle = {})
            h.startTo(Step.MOVE_PHONE)
            val asked = h.clock.nowNanos()
            h.runTo(Step.MOVED)
            val guided = (h.clock.nowNanos() - asked) / 1e9 - LookPrompt.MOVE_PHONE.text.length / speed
            assertTrue(guided in 30.0..30.5, "$speed: $guided s")
        }
    }

    /** A correção não trava o guia: encaixou enquanto a voz falava, ela é cortada. */
    @Test
    fun fittingDuringACorrectionCutsIt() {
        val h = Harness(charsPerSecond = 4.0)
        h.handle = { if (prompts.last() != LookPrompt.MOVE_PHONE) follow(0.5) }
        h.startTo(Step.MOVE_PHONE)
        h.runUntil { h.prompts.last() == LookPrompt.MORE_RIGHT }
        val said = h.clock.nowNanos()
        h.runUntil { h.prompts.last() == LookPrompt.RELEASE }
        val cut = (h.clock.nowNanos() - said) / 1_000_000
        assertTrue(cut < 2_500, "$cut ms") // a fala inteira levaria 9 s
        assertComplete(h.finish())
    }

    @Test
    fun theGuideBeepsFasterNearThePlaceAndIsMuteWhenItShouldBe() {
        val h = Harness(charsPerSecond = 19.0, handle = { if (prompts.last() != LookPrompt.MOVE_PHONE || !protocol.speaking) follow(0.08) }, noFace = { it.step == Step.MOVE_PHONE && it.clock.nowNanos() / 500_000_000L % 7 == 0L })
        assertComplete(h.finish())
        assertTrue(h.guideBeeps.none { it.second }, "bipe com a voz falando ou sem rosto")
        val gaps = h.guideBeeps.zipWithNext { a, b -> b.first - a.first }
        assertTrue(gaps.all { it >= 200 } && gaps.any { it in 200..234 }, "$gaps")
        val still = Harness(handle = {})
        still.startTo(Step.MOVE_PHONE)
        still.runUntil { still.prompts.last() == LookPrompt.MORE_RIGHT }
        val far = still.guideBeeps.zipWithNext { a, b -> b.first - a.first }
        assertTrue(far.isNotEmpty() && far.all { it in 600..934 }, "$far")
    }

    /** A seta nunca contradiz a voz, e some quando o celular passou do lugar ou encaixou. */
    @Test
    fun theArrowSaysTheSameAsTheVoice() {
        val h = Harness(handle = {})
        h.startTo(Step.STILL)
        assertNull(h.protocol.phoneArrow)
        assertNull(h.protocol.inPlace)
        h.runTo(Step.MOVE_PHONE)
        h.run(0.2)
        assertEquals(PhoneSide.RIGHT, h.protocol.phoneArrow)
        assertEquals(false, h.protocol.inPlace)
        assertNull(h.protocol.displayTarget)
        h.right = 25.0 // passou do lugar
        h.run(0.2)
        assertNull(h.protocol.phoneArrow)
        h.runUntil { h.prompts.last() == LookPrompt.MORE_LEFT }
        assertEquals(PhoneSide.LEFT, h.protocol.phoneArrow)
        h.handle = { follow() }
        h.runUntil { h.prompts.last() == LookPrompt.RELEASE }
        h.run(0.1)
        assertNull(h.protocol.phoneArrow)
        assertNull(h.protocol.guide) // já no lugar, só o ponto do meio
        assertEquals(true, h.protocol.inPlace)
        assertEquals(GridTarget(0.5f, 0.5f), h.protocol.displayTarget)
        assertComplete(h.finish())
    }

    /** Sem a posição da cabeça não há como guiar nem conferir o lugar: mede como estiver e segue. */
    @Test
    fun aCameraWithoutHeadPoseSkipsTheGuide() {
        val r = Harness(lids = { _, f -> f.copy(headYaw = Float.NaN) }, handle = {}).finish()
        assertEquals(false, r.movedSettled)
        assertFalse(r.leftPlace)
        assertEquals(emptyMap(), r.positions)
        assertEquals(emptyList(), LookSummary.positionLines(r))
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(24, assertNotNull(r.eightWay).totalHits)
    }

    // --- posição do celular ---------------------------------------------------------------------------------------

    /** O conselho sai uma vez, antes dos 9 pontos, e nunca impede: quem não arruma espera 15 s; quem arruma e para, menos. */
    @Test
    fun thePhoneAdviceIsSaidOnceAndNeverBlocks() {
        fun tilted(degrees: Float, fixes: Boolean) = Harness(
            charsPerSecond = 19.0,
            lids = { h, f -> f.copy(headPitch = f.headPitch + if (fixes && h.step == Step.ADJUST_PHONE && !h.protocol.speaking) 0f else h.pitchOffset) },
        ).apply { pitchOffset = degrees }
        val ignores = tilted(40f, fixes = false)
        ignores.startTo(Step.CALIBRATION)
        assertEquals(listOf(LookPrompt.PREPARATION, LookPrompt.PHONE_LOW), ignores.prompts)
        val waited = assertNotNull(ignores.stepMillis[Step.ADJUST_PHONE]) / 1_000 - (LookPrompt.PHONE_LOW.text.length / 19.0 * 1_000).toLong()
        assertTrue(waited in 15_000L..15_400L, "$waited ms")
        assertComplete(ignores.finish())
        assertEquals(1, ignores.count(LookPrompt.PHONE_LOW))
        val fixes = tilted(40f, fixes = true)
        fixes.startTo(Step.CALIBRATION)
        val short = assertNotNull(fixes.stepMillis[Step.ADJUST_PHONE]) / 1_000 - (LookPrompt.PHONE_LOW.text.length / 19.0 * 1_000).toLong()
        assertTrue(short in 1_000L..1_500L, "$short ms")

        val advice = mapOf<(FaceFeatures) -> FaceFeatures, LookPrompt?>(
            { f: FaceFeatures -> f.copy(headPitch = -20f, headYaw = 0f, headRoll = 0f) } to LookPrompt.PHONE_HIGH,
            { f: FaceFeatures -> f.copy(headPitch = 0f, headYaw = 20f, headRoll = 0f) } to LookPrompt.PHONE_ASIDE,
            { f: FaceFeatures -> f.copy(headPitch = 0f, headYaw = 0f, headRoll = -20f) } to LookPrompt.PHONE_CROOKED,
            { f: FaceFeatures -> f.copy(headPitch = 14f, headYaw = 14f, headRoll = 14f) } to null,
        )
        for ((change, said) in advice) {
            val h = Harness(charsPerSecond = 19.0, lids = { _, f -> change(f) })
            h.startTo(Step.CALIBRATION)
            assertEquals(listOfNotNull(LookPrompt.PREPARATION, said), h.prompts)
        }
        // Um instante torto no meio da fala não é conselho; quase sem rosto, não se sabe.
        val moment = Harness(charsPerSecond = 19.0, lids = { h, f -> if (h.step == Step.PREPARATION && h.clock.nowNanos() < 2_000_000_000L) f.copy(headPitch = 40f) else f })
        moment.startTo(Step.CALIBRATION)
        assertEquals(listOf(LookPrompt.PREPARATION), moment.prompts)
        var seen = 0
        val hidden = Harness(charsPerSecond = 19.0, noFace = { it.step == Step.PREPARATION && ++seen > 4 }, lids = { _, f -> f.copy(headPitch = 40f) })
        hidden.startTo(Step.CALIBRATION)
        assertEquals(listOf(LookPrompt.PREPARATION), hidden.prompts)
    }

    /** Pausa no conselho volta à preparação; o toque de quem arruma o celular não pausa. */
    @Test
    fun pausingDuringTheAdviceStartsOver() {
        val h = Harness(charsPerSecond = 19.0, lids = { _, f -> f.copy(headPitch = 30f) })
        h.startTo(Step.ADJUST_PHONE)
        h.protocol.onTouch()
        assertEquals(Step.ADJUST_PHONE, h.step)
        h.protocol.pause()
        h.protocol.resume()
        assertEquals(listOf(LookPrompt.PREPARATION, LookPrompt.PHONE_LOW, LookPrompt.PREPARATION), h.prompts)
        assertComplete(h.finish())
        assertEquals(0, h.result.interruptions)
    }

    /** Saiu do lugar antes dos 24 alvos: a voz avisa, espera a volta e a execução vale. */
    @Test
    fun leavingThePlaceBeforeTheTargetsWaitsForTheReturn() {
        for ((r, u) in listOf(6.0 to 0.0, -6.0 to 0.0, 0.0 to 10.0, 0.0 to -10.0)) {
            val h = Harness(charsPerSecond = 19.0)
            h.startTo(Step.STILL_INTRO)
            h.right = r
            h.up = u
            assertComplete(h.finish())
            assertEquals(1, h.count(LookPrompt.LEFT_PLACE), "$r $u")
            assertNull(LookSummary.invalid(h.result))
            assertTrue(assertNotNull(h.stepMillis[Step.BACK_TO_PLACE]) < 6_000_000L, "${h.stepMillis}")
        }
        // Mudança pequena não avisa.
        val near = Harness(charsPerSecond = 19.0)
        near.startTo(Step.STILL_INTRO)
        near.right = 2.0
        near.runTo(Step.STILL)
        assertFalse(LookPrompt.LEFT_PLACE in near.prompts)
    }

    /** Não voltou: 10 s depois mede assim mesmo, e o resumo diz que a execução não vale. */
    @Test
    fun whoDoesNotReturnIsMeasuredAndTheRunDoesNotCount() {
        for (stuck in listOf(false, true)) {
            val h = Harness(charsPerSecond = 19.0, handle = { if (step == Step.MOVE_PHONE) follow() }, endless = { stuck && it == LookPrompt.LEFT_PLACE })
            h.startTo(Step.STILL_INTRO)
            h.right = 6.0
            h.runTo(Step.STILL)
            val said = if (stuck) 30_000L else (LookPrompt.LEFT_PLACE.text.length / 19.0 * 1_000).toLong()
            val waited = assertNotNull(h.stepMillis[Step.BACK_TO_PLACE]) / 1_000 - said
            assertTrue(waited in 10_000L..10_400L, "$stuck: $waited ms")
            val r = h.finish()
            assertTrue(r.leftPlace)
            assertEquals(24 to 12, r.measured(LookModel.TODAY))
            assertTrue(assertNotNull(LookSummary.invalid(r)).startsWith("Esta execução NÃO vale: "))
            // E não soma nas 8 direções, nem fica guardada para a próxima.
            val runs = EightWayRuns()
            assertEquals(1, assertNotNull(runs.add(r)).runs)
            assertFalse(runs.hasPrevious)
            assertEquals(1, assertNotNull(runs.add(r.copy(leftPlace = false))).runs)
            assertEquals(1, assertNotNull(runs.add(r)).runs)
            assertEquals(2, assertNotNull(runs.add(r.copy(leftPlace = false))).runs)
        }
    }

    /** Durante os 24 alvos nada para: até 1 s fora, vale; mais que isso, não. Rosto perdido não é sair do lugar. */
    @Test
    fun leavingDuringTheTargetsOnlyMarksTheRun() {
        for ((millis, counts) in listOf(900L to true, 1_200L to false)) {
            val h = Harness()
            h.startTo(Step.STILL)
            h.run(5.0)
            h.right = 6.0
            h.run(millis / 1_000.0)
            h.right = 0.0
            val r = h.finish()
            assertEquals(!counts, r.leftPlace, "$millis ms")
            assertFalse(LookPrompt.LEFT_PLACE in h.prompts)
            assertEquals(0, r.pauses)
        }
        val hidden = Harness(noFace = { it.step == Step.STILL && it.lit(Step.STILL).size in 5..6 })
        assertFalse(hidden.finish().leftPlace)
    }

    /** Pausar refaz os 9 pontos e os 24 alvos: o que saiu do lugar antes não conta mais. */
    @Test
    fun startingOverForgetsThatThePhoneLeft() {
        val h = Harness()
        h.startTo(Step.STILL)
        h.right = 6.0
        h.run(3.0)
        h.right = 0.0
        h.protocol.pause()
        h.protocol.resume()
        assertComplete(h.finish())
    }

    /** O resumo mostra altura, lado e distância de cada etapa. */
    @Test
    fun positionsPerStageAreTheMediansOfTheTargets() {
        val h = Harness(lids = { p, f -> if (p.step == Step.STILL) f.copy(headPitch = f.headPitch + 4f, headZ = 47f) else f })
        val r = h.finish()
        val nine = r.positions.getValue(Step.CALIBRATION)
        val still = r.positions.getValue(Step.STILL)
        assertEquals(nine.heightDegrees + 4f, still.heightDegrees, 0.3f)
        assertEquals(47f, still.distanceCm, 0.01f)
        val lines = LookSummary.positionLines(r)
        assertEquals("posição       altura   lado     distância", lines[0])
        assertEquals(listOf("9 pontos", "24 alvos", "12 alvos", "setas"), lines.subList(1, 5).map { it.take(14).trim() })
        assertTrue(lines[2].endsWith("47 cm") && lines.all { it.length <= 50 }, "$lines")
    }

    /** Pálpebra baixa depois de calibrar: aberta para o neutro desta pessoa, fechada para o limite fixo. Cada caso precisa de um dos neutros. */
    @Test
    fun targetsUseTheNeutralOfTheCalibration() {
        fun FaceFeatures.lids(open: Float, blink: Float) = copy(openLeft = open, openRight = open, eyeBlinkLeft = blink, eyeBlinkRight = blink)
        // Neutro 0,16 e 0,3: fechado abaixo de 0,08 e acima de 0,72.
        for ((open, blink) in listOf(0.09f to 0.9f, 0.05f to 0.6f)) {
            val r = Harness(lids = { h, f -> if (h.step == Step.CALIBRATION) f.lids(0.16f, 0.3f) else f.lids(open, blink) }).finish()
            assertEquals(0, r.rejectedEyesClosed, "$open $blink")
            for (m in LookModel.entries) assertEquals(24 to 12, r.measured(m), "$open $blink $m")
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
            assertTrue(reached || lost == Step.ADJUST_PHONE || lost == Step.BACK_TO_PLACE, name) // só com o celular fora do lugar
            if (!reached && lost in setOf(Step.ADJUST_PHONE, Step.BACK_TO_PLACE)) continue
            val before = lost in setOf(Step.WAIT_READY, Step.CALIBRATION, Step.STILL_INTRO, Step.STILL)
            if ((lost == Step.STILL_INTRO || lost == Step.ARROWS_INTRO) && !forever) {
                assertComplete(r) // só a fala não viu o rosto
            } else if (before) {
                assertTrue(r.look == null || r.look!!.models.getValue(LookModel.TODAY).still.measured == 0, name)
            } else {
                assertEquals(24, r.measured(LookModel.TODAY).first, name)
            }
            if (lost == Step.MOVE_PHONE) assertEquals(false, r.movedSettled, name)
            if (lost == Step.ARROWS || lost == Step.ARROWS_INTRO && forever) {
                assertTrue(r.signalLost, name)
                assertEquals(0, assertNotNull(r.eightWay).measured, name)
                assertEquals(24 to 12, r.measured(LookModel.RECENTER), name)
            }
        }
    }

    @Test
    fun aStoppedCameraPausesInEveryCollectingStep() {
        for (at in listOf(Step.CALIBRATION, Step.STILL, Step.BACK_TO_PLACE, Step.MOVE_PHONE, Step.MOVED, Step.ARROWS)) {
            val h = Harness(charsPerSecond = 19.0)
            if (at == Step.BACK_TO_PLACE) { h.startTo(Step.STILL_INTRO); h.right = 6.0 }
            h.startTo(at)
            h.cameraOff = true
            h.runUntil(maxSeconds = 15) { h.step == Step.PAUSED }
            assertEquals(PauseReason.NO_FRAMES, h.protocol.pauseReason)
            h.cameraOff = false
            if (at == Step.BACK_TO_PLACE) h.right = 0.0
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
        val said = listOf(LookPrompt.PREPARATION, LookPrompt.STILL_INTRO, LookPrompt.MOVE_PHONE, LookPrompt.RELEASE, LookPrompt.ARROWS, LookPrompt.LOOK_UP_LEFT)
        for (stuck in said) assertComplete(Harness(endless = { it == stuck }).finish())
        // Conselho, correção, aviso de giro e de rosto.
        assertComplete(Harness(charsPerSecond = 19.0, lids = { _, f -> f.copy(headPitch = 30f) }, endless = { it == LookPrompt.PHONE_LOW }).finish())
        for (h in listOf<Harness.() -> Unit>({}, { yaw = (yaw - 0.5).coerceAtLeast(-14.0) })) {
            val r = Harness(handle = h, endless = { it.name.startsWith("MORE") || it == LookPrompt.TURNED }).finish()
            assertEquals(24, assertNotNull(r.eightWay).totalHits)
            assertEquals(false, r.movedSettled)
        }
        val faceless = Harness(noFace = { it.step == Step.MOVE_PHONE }, endless = { it == LookPrompt.FACE_LOST }).finish()
        assertEquals(24, assertNotNull(faceless.eightWay).totalHits)
        // Nenhum fim de fala avisado: o teste acaba e ainda cabe na gravação de 10 min.
        val all = Harness(charsPerSecond = 19.0, endless = { true }).finish()
        assertComplete(all)
        println("OLHAR sem nenhum fim de fala: ${all.durationMillis} ms")
        assertTrue(all.durationMillis < 480_000L, "${all.durationMillis}")
        // Muito lenta: tudo é dito e medido.
        assertComplete(Harness(charsPerSecond = 8.0).finish())
    }

    /** Quem encaixa e sai sem parar não estica a espera além do limite, nem com a voz presa. */
    @Test
    fun aRestlessPhoneHasALimit() {
        for (stuck in listOf(false, true)) {
            val h = Harness(charsPerSecond = 19.0, endless = { stuck && it == LookPrompt.RELEASE })
            var fitted = 0
            h.handle = {
                follow()
                if (step == Step.MOVE_PHONE && protocol.guide == null && ++fitted % 15 == 0) right -= 6.0
            }
            val r = h.finish()
            assertEquals(false, r.movedSettled)
            val spent = assertNotNull(h.stepMillis[Step.MOVE_PHONE]) / 1_000
            assertTrue(spent < 30_000 + 15_000, "$stuck: $spent ms")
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
        h.runTo(Step.MOVE_PHONE)
        h.audible = false
        h.runTo(Step.PAUSED)
        h.audible = true
        h.protocol.resume()
        h.runTo(Step.ARROWS)
        assertEquals(2, h.count(LookPrompt.MOVE_PHONE))
        // Lado que ninguém ouviu: pausa em vez de medir.
        h.audible = false
        h.runTo(Step.PAUSED)
        assertEquals(PauseReason.NO_VOICE, h.protocol.pauseReason)
        h.audible = true
        h.protocol.resume()
        assertComplete(h.finish())
    }

    /** Pausa ou giro no meio de cada etapa: só ela é refeita, com amostras de uma posição só. */
    @Test
    fun pausingOrTurningRepeatsOnlyWhatCouldMixPositions() {
        val cases = listOf(
            Step.CALIBRATION to Stage.CALIBRATION,
            Step.STILL to Stage.CALIBRATION,
            Step.MOVE_PHONE to Stage.MOVE_PHONE,
            Step.MOVED to Stage.MOVED,
            Step.ARROWS to Stage.ARROWS,
        )
        for ((at, stage) in cases) for (turn in listOf(false, true)) {
            val name = "$at giro=$turn"
            val h = Harness()
            h.startTo(at)
            h.run(when (at) { Step.MOVE_PHONE -> 0.4; Step.ARROWS -> 3.0; else -> 2.5 }) // 2 alvos, onde há alvos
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
            // Alvos acesos: os de sempre, mais o começo (2 alvos) da etapa interrompida.
            val once = mapOf(Step.CALIBRATION to 9, Step.STILL to 24, Step.MOVED to 12, Step.ARROWS to 27)
            for ((s, n) in once) {
                val again = if (s == at) 2 else if (at == Step.STILL && s == Step.CALIBRATION) n else 0
                assertEquals(n + again, h.lit(s).size, "$name $s")
            }
            // Já levado, não pede de novo: "meio palmo ao lado" duas vezes tiraria o rosto do quadro.
            assertEquals(if (at == Step.MOVE_PHONE) 2 else 1, h.count(LookPrompt.MOVE_PHONE), name)
        }
    }

    @Test
    fun touchDoesNotPauseWhileThePhoneIsBeingMovedButTheSystemDoes() {
        for (at in Step.entries - setOf(Step.NOT_STARTED, Step.ADJUST_PHONE, Step.PAUSED, Step.FINISHED)) {
            val h = Harness(charsPerSecond = 19.0)
            if (at == Step.BACK_TO_PLACE) { h.startTo(Step.STILL_INTRO); h.right = 6.0 }
            h.startTo(at)
            h.run(0.3)
            h.protocol.onTouch()
            assertEquals(if (at == Step.BACK_TO_PLACE || at == Step.MOVE_PHONE) at else Step.PAUSED, h.step)
            if (at != Step.MOVE_PHONE) continue
            // Girou ao levar: a espera também é com a mão no celular.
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
    fun aFingerRestingSinceTheMoveDoesNotPauseTheTargets() {
        val h = Harness()
        h.startTo(Step.MOVE_PHONE)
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
        dragged.startTo(Step.MOVE_PHONE)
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
        assertEquals(Step.MOVE_PHONE, h.step)
        assertEquals(PhoneSide.RIGHT, h.protocol.phoneArrow)
        assertEquals(LookPrompt.MORE_RIGHT, h.prompts.last())
        h.handle = { follow() }
        val r = h.finish()
        assertComplete(r)
        assertEquals(true, r.movedSettled)
        assertEquals(1, h.count(LookPrompt.MOVE_PHONE))

        val there = Harness()
        there.startTo(Step.MOVED)
        there.protocol.pause()
        val said = there.prompts.size
        there.protocol.resume()
        there.runTo(Step.MOVE_PHONE)
        there.run(1.7)
        assertEquals(Step.MOVED, there.step)
        assertEquals(said, there.prompts.size)
    }

    /** Encaixar não basta: manda soltar e espera 1,5 s parado depois da fala; mexeu ao soltar, espera de novo. */
    @Test
    fun theTargetsWaitForTheHandToLetGo() {
        val h = Harness(charsPerSecond = 19.0)
        h.startTo(Step.MOVE_PHONE)
        h.runUntil { h.prompts.last() == LookPrompt.RELEASE }
        h.runUntil { !h.protocol.speaking }
        h.run(1.0)
        assertEquals(Step.MOVE_PHONE, h.step)
        h.right += 2.0 // a mão soltou
        h.run(1.2)
        assertEquals(Step.MOVE_PHONE, h.step)
        h.run(0.6)
        assertEquals(Step.MOVED, h.step)
        assertComplete(h.finish())
        // Passou pelo lugar sem parar: não encaixa.
        val passing = Harness(handle = { if (right < 25) right += 0.33 })
        passing.startTo(Step.MOVE_PHONE)
        passing.run(20.0)
        assertFalse(LookPrompt.RELEASE in passing.prompts)
    }

    @Test
    fun aPhoneThatNeverLeavesThePlaceIsMeasuredAsItIsAfterTheLimit() {
        val h = Harness(charsPerSecond = 19.0, handle = {})
        val r = h.finish()
        assertEquals(false, r.movedSettled)
        assertEquals(24 to 12, r.measured(LookModel.TODAY))
        assertEquals(Verdict.SMALL_MOVEMENT, assertNotNull(r.look).verdicts[LookChange.RECENTER])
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
        h.runTo(Step.MOVE_PHONE)
        h.run(0.5)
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
        assertEquals(24 to 12, late.result.measured(LookModel.RECENTER))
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
