package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkProtocol.Mode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Peças reais (TK-243): pálpebra com rampa → [LongBlinkDetector] → [RapidBlinkCounter] → [RapidBlinkProtocol] → [RapidBlinkSummary]. */
class RapidBlinkProtocolTest {
    private val calibration = collect(calibrationSeries(seed = 7L)).result!!

    /** Uma pessoa, a câmera e a voz da guia. Os quadros têm outra base de tempo que o relógio, como no aparelho. */
    private inner class Lab(
        mode: Mode = Mode.TEST,
        val fps: Int = 25,
        previous: RapidBlinkTally = RapidBlinkTally(),
        /** Quantas piscadas a pessoa dá no pedido de número i. */
        val answer: (i: Int, rule: BlinkRule) -> Int = { _, rule -> rule.blinks },
    ) : RapidBlinkOutput {
        val clock = FakeClock(5_000_000_000L)
        val protocol = RapidBlinkProtocol(calibration, clock, this, mode, seed = 3L, previous = previous)
        val said = mutableListOf<RapidBlinkPrompt>()
        var endless: (RapidBlinkPrompt) -> Boolean = { false }
        var mute: (RapidBlinkPrompt) -> Boolean = { false }
        var faceAt: (RapidBlinkPrompt) -> Boolean = { true }
        var cameraOn = true
        var silenced = 0

        /** Começo de cada piscada, no relógio. */
        val blinks = mutableListOf<Long>()
        private var speaking: Int? = null
        private var saidAt = 0L
        private var asked = 0
        private var nextFrame = clock.nowNanos()

        val prompt get() = said.last()
        val seconds get() = (clock.nowNanos() - 5_000_000_000L) / 1e9

        override fun say(id: Int, prompt: RapidBlinkPrompt) {
            said += prompt
            speaking = id
            saidAt = clock.nowNanos()
            val rule = when (prompt) {
                RapidBlinkPrompt.THREE -> BlinkRule.THREE
                RapidBlinkPrompt.FOUR -> BlinkRule.FOUR
                else -> return
            }
            // Fala normal (~19 letras por segundo) e meio segundo para reagir.
            blinkFast(answer(asked++, rule), saidAt + speechNanos(prompt) + 500 * MILLI)
        }

        override fun stopSpeech() {
            silenced++
            speaking = null
        }

        fun blinkFast(n: Int, from: Long = clock.nowNanos()) = repeat(n) { blinks += from + it * 420 * MILLI }

        private fun speechNanos(p: RapidBlinkPrompt) = (p.text.length / 19.0 * 1e9).toLong()

        /** Pálpebra: fecha em 80 ms, fica 60 ms e reabre em 160 ms. */
        private fun lid(t: Long): Float {
            val at = blinks.lastOrNull { it <= t } ?: return 0f
            val ms = (t - at) / 1e6f
            return when {
                ms < 80f -> ms / 80f
                ms < 140f -> 1f
                ms < 300f -> (300f - ms) / 160f
                else -> 0f
            }
        }

        private fun frame(t: Long): FaceFeatures {
            val ts = t + 777_000_000_000L
            if (!faceAt(prompt)) return FaceFeatures.noFace(ts)
            val c = lid(t)
            return face(ts, open = 0.3f - 0.28f * c, blink = 0.05f + 0.85f * c)
        }

        fun run(untilSeconds: Double = 400.0, stop: () -> Boolean = { !protocol.running }): RapidBlinkResult? {
            if (said.isEmpty()) protocol.start()
            while (!stop() && seconds < untilSeconds) {
                clock.advanceMillis(10)
                val now = clock.nowNanos()
                val id = speaking
                if (id != null && !endless(prompt) && now - saidAt >= speechNanos(prompt)) {
                    speaking = null
                    protocol.onSpeechDone(id, audible = !mute(prompt))
                }
                if (now >= nextFrame) {
                    nextFrame += 1_000_000_000L / fps
                    if (cameraOn) protocol.onFrame(frame(now))
                }
                protocol.onTick()
            }
            return protocol.result
        }
    }

    @Test
    fun aGoodRunPassesBothRulesWithinThreeMinutes() {
        for (fps in listOf(15, 24, 28)) {
            val lab = Lab(fps = fps)
            val r = assertNotNull(lab.run())
            assertEquals(RapidBlinkEnd.COMPLETED, r.end)
            assertEquals(listOf(6, 6), BlinkRule.entries.map(r::hits), "a $fps")
            assertTrue(r.cues.all { it.closures == it.asked.blinks }, "${r.cues}")
            assertTrue(BlinkRule.entries.all { r.verdict(it) == Verdict.PASSED })
            assertTrue(r.durationMillis in 150_000..180_000, "durou ${r.durationMillis} ms")
            assertEquals(setOf(RapidBlinkPart.CUES, RapidBlinkPart.TALK, RapidBlinkPart.TV), r.parts.keys)
            assertTrue(r.parts.values.all { it.faceShare > 0.98f }, "${r.parts}")
            assertEquals(420f, r.medianIntervalMillis, 70f)
            val lines = RapidBlinkSummary.verdicts(r)
            assertEquals("3 piscadas: PASSA", lines[0].title)
            assertTrue(lines.all { RapidBlinkSummary.NOT_PROOF in it.detail })
            assertEquals(RapidBlinkPrompt.END, lab.prompt)
        }
    }

    @Test
    fun theSummaryFitsAndTellsTheNumbers() {
        val r = assertNotNull(Lab(answer = { i, rule -> if (i == 0) 2 else rule.blinks }).run())
        val first = RapidBlinkProtocol.draw(3L).first()
        assertEquals(5, r.hits(first))
        assertEquals(Verdict.PASSED, r.verdict(first), "5 de 6 bastam")
        assertEquals(2, r.cues.first().closures)
        assertNull(r.cues.first().seen, "acabou por tempo")
        val details = RapidBlinkSummary.details(r)
        assertTrue(details.any { it.startsWith("fechamentos vistos nos pedidos de ${first.blinks}: 2 ") }, "$details")
        assertTrue(details.size + RapidBlinkSummary.warnings(r).size <= 8)
        assertEquals(emptyList(), RapidBlinkSummary.warnings(r))
    }

    @Test
    fun withoutAnyAnswerItStillTakesLessThanThreeMinutes() {
        val r = assertNotNull(Lab(answer = { _, _ -> 0 }).run())
        assertTrue(r.durationMillis < 180_000, "${r.durationMillis}")
        assertTrue(r.medianClosureMillis.isNaN())
        assertEquals(listOf(Verdict.FAILED, Verdict.FAILED), BlinkRule.entries.map(r::verdict))
        assertTrue(RapidBlinkSummary.details(r).any { "piscada — ms" in it })
    }

    @Test
    fun fourOfSixFailsOnlyThatRule() {
        var missed = 0
        val r = assertNotNull(Lab(answer = { _, rule -> if (rule == BlinkRule.FOUR && missed++ < 2) 3 else rule.blinks }).run())
        assertEquals(4, r.hits(BlinkRule.FOUR))
        assertEquals(BlinkRule.THREE, r.cues.first { it.asked == BlinkRule.FOUR }.seen)
        assertEquals(Verdict.FAILED, r.verdict(BlinkRule.FOUR))
        assertEquals(Verdict.PASSED, r.verdict(BlinkRule.THREE))
        assertEquals("4 piscadas: REPROVA", RapidBlinkSummary.verdicts(r)[1].title)
    }

    @Test
    fun aSingleSeriesWhileTalkingOrWatchingTvFailsItsRule() {
        for ((prompt, part) in listOf(RapidBlinkPrompt.TALK to RapidBlinkPart.TALK, RapidBlinkPrompt.TV to RapidBlinkPart.TV)) {
            val lab = Lab()
            lab.run { lab.said.lastOrNull() == prompt }
            lab.blinkFast(4, lab.clock.nowNanos() + 20_000 * MILLI)
            val r = assertNotNull(lab.run())
            assertEquals(mapOf(BlinkRule.THREE to 0, BlinkRule.FOUR to 1), r.parts.getValue(part).falses)
            assertEquals(Verdict.FAILED, r.verdict(BlinkRule.FOUR))
            assertEquals(Verdict.PASSED, r.verdict(BlinkRule.THREE))
        }
    }

    @Test
    fun aSeriesAtTheVeryEndOfAPartIsStillCounted() {
        val lab = Lab()
        lab.run { lab.said.lastOrNull() == RapidBlinkPrompt.TV }
        lab.blinkFast(3, lab.clock.nowNanos() + (RapidBlinkPrompt.TV.text.length / 19.0 * 1_000 + 49_500).toLong() * MILLI)
        assertEquals(1, assertNotNull(lab.run()).parts.getValue(RapidBlinkPart.TV).falses[BlinkRule.THREE])
    }

    /** A mais longa que a regra de 4 aceita: começa no fim do trecho e só se confirma mais de 3 s depois. */
    @Test
    fun theSlowestSeriesOfFourAtTheVeryEndIsStillCounted() {
        val lab = Lab()
        lab.run { lab.said.lastOrNull() == RapidBlinkPrompt.TV }
        val from = lab.clock.nowNanos() + (RapidBlinkPrompt.TV.text.length / 19.0 * 1_000 + 49_900).toLong() * MILLI
        repeat(4) { lab.blinks += from + it * 650 * MILLI }
        assertEquals(1, assertNotNull(lab.run()).parts.getValue(RapidBlinkPart.TV).falses[BlinkRule.FOUR])
    }

    @Test
    fun onlyASeriesThatStartedAfterTheRequestAnswersIt() {
        // No fim da fala de abertura a pessoa já está piscando; a resposta ao 1º pedido não vem.
        val lab = Lab(answer = { i, rule -> if (i == 0) 0 else rule.blinks })
        lab.protocol.start()
        lab.blinkFast(RapidBlinkProtocol.draw(3L).first().blinks, lab.clock.nowNanos() + (RapidBlinkPrompt.INTRO.text.length / 19.0 * 1_000 - 200).toLong() * MILLI)
        val cue = assertNotNull(lab.run()).cues.first()
        assertNull(cue.seen)
        assertEquals(cue.asked.blinks - 1, cue.closures, "a que já estava em curso não é deste pedido")
    }

    @Test
    fun aVoiceThatNeverEndsIsCutAndTheTestGoesOn() {
        for (stuck in RapidBlinkPrompt.entries.filter { it != RapidBlinkPrompt.LONG && it != RapidBlinkPrompt.STOPPED }) {
            val lab = Lab()
            lab.endless = { it == stuck }
            val r = assertNotNull(lab.run(), "$stuck")
            assertEquals(RapidBlinkEnd.COMPLETED, r.end)
            assertTrue(r.durationMillis < 260_000, "$stuck: ${r.durationMillis}")
            lab.run(untilSeconds = lab.seconds + 16) { false }
            assertTrue(lab.silenced > 0, "$stuck foi cortada")
        }
    }

    @Test
    fun anInaudibleVoiceEndsTheTestAtOnce() {
        val lab = Lab()
        lab.mute = { it == RapidBlinkPrompt.FOUR }
        val r = assertNotNull(lab.run())
        assertEquals(RapidBlinkEnd.NO_VOICE, r.end)
        assertEquals(RapidBlinkPrompt.FOUR, lab.prompt, "não fala de novo")
        assertEquals("3 piscadas: NÃO VALE, refaça", RapidBlinkSummary.verdicts(r)[0].title)
    }

    @Test
    fun interruptionsInvalidateAndSilenceTheVoice() {
        for (reason in listOf(RapidBlinkEnd.USER, RapidBlinkEnd.BACKGROUND, RapidBlinkEnd.ROTATION)) {
            val lab = Lab()
            lab.run { lab.said.lastOrNull() == RapidBlinkPrompt.TV }
            lab.protocol.stop(reason)
            assertEquals(1, lab.silenced, "a fala em curso cala")
            val r = assertNotNull(lab.protocol.result)
            assertEquals(reason, r.end)
            assertEquals(12, r.cues.size, "o parcial fica")
            assertTrue(BlinkRule.entries.all { r.verdict(it) == Verdict.NOT_MEASURED })
            assertEquals(if (reason == RapidBlinkEnd.ROTATION) RapidBlinkPrompt.STOPPED else RapidBlinkPrompt.TV, lab.prompt)
            lab.run(untilSeconds = lab.seconds + 5) { false }
            assertEquals(r, lab.protocol.result, "nada muda depois do fim")
        }
        // Segundo plano logo depois do fim: a fala do fim também cala.
        val done = Lab()
        done.run()
        done.protocol.stop(RapidBlinkEnd.BACKGROUND)
        assertEquals(1, done.silenced)
        assertEquals(RapidBlinkEnd.COMPLETED, done.protocol.result?.end)
    }

    @Test
    fun aStoppedCameraOrAMissingFaceEndsSoon() {
        val stopped = Lab()
        stopped.run { stopped.said.lastOrNull() == RapidBlinkPrompt.TALK }
        stopped.cameraOn = false
        val at = stopped.seconds
        assertEquals(RapidBlinkEnd.NO_FRAMES, stopped.run()?.end)
        assertEquals(3.0, stopped.seconds - at, 0.1)

        val faceless = Lab()
        faceless.faceAt = { false }
        assertEquals(RapidBlinkEnd.NO_FACE, faceless.run()?.end)
        assertEquals(10.0, faceless.seconds, 0.1)
        assertEquals(RapidBlinkPrompt.STOPPED, faceless.prompt)
    }

    @Test
    fun lessThanEightyPercentOfFaceInOnePartInvalidates() {
        val lab = Lab()
        var n = 0
        lab.faceAt = { it != RapidBlinkPrompt.TV || n++ % 100 < 75 }
        val r = assertNotNull(lab.run())
        assertEquals(RapidBlinkEnd.COMPLETED, r.end)
        assertEquals(listOf(RapidBlinkPart.TV), r.faceless)
        assertEquals(Verdict.NOT_MEASURED, r.verdict(BlinkRule.THREE))
        assertTrue(RapidBlinkSummary.warnings(r).any { "TV" in it })
    }

    @Test
    fun aSlowCameraIsWarned() {
        val r = assertNotNull(Lab(fps = 10).run())
        assertTrue(RapidBlinkSummary.warnings(r).any { "15 quadros" in it })
    }

    @Test
    fun theDrawIsBalancedAndRepeatable() {
        val orders = (0L until 200L).map(RapidBlinkProtocol::draw)
        for (o in orders) {
            assertEquals(6, o.count { it == BlinkRule.THREE })
            assertEquals(12, o.size)
            assertTrue(o.windowed(3).none { it.toSet().size == 1 }, "$o")
        }
        assertEquals(orders, (0L until 200L).map(RapidBlinkProtocol::draw))
        assertTrue(orders.toSet().size > 50)
    }

    @Test
    fun theLongCountIsSilentAndStopsAtThirtyMinutesWithFace() {
        val lab = Lab(Mode.LONG, previous = RapidBlinkTally(1, 28 * 60_000L, mapOf(BlinkRule.THREE to 2, BlinkRule.FOUR to 0)))
        lab.protocol.start()
        lab.blinkFast(3, lab.clock.nowNanos() + 30_000 * MILLI)
        // Um minuto fora da câmera não encerra nem conta.
        lab.faceAt = { lab.seconds !in 40.0..100.0 }
        val r = assertNotNull(lab.run())
        assertEquals(RapidBlinkEnd.COMPLETED, r.end)
        assertEquals(listOf(RapidBlinkPrompt.LONG, RapidBlinkPrompt.END), lab.said)
        assertEquals(183.0, lab.seconds, 1.5)
        val t = assertNotNull(r.tally)
        assertTrue(t.complete)
        assertEquals(2, t.sessions)
        assertEquals(mapOf(BlinkRule.THREE to 3, BlinkRule.FOUR to 0), t.falses)
        assertEquals(listOf("3 piscadas: na meta, sem prova", "4 piscadas: meta provada"), RapidBlinkSummary.verdicts(r).map { it.title })
    }

    @Test
    fun theLongCountKeepsThePartialAndNeverWaitsForever() {
        val lab = Lab(Mode.LONG)
        lab.run(untilSeconds = 70.0) { false }
        lab.protocol.stop(RapidBlinkEnd.USER)
        val r = assertNotNull(lab.protocol.result)
        assertEquals(66_900f, assertNotNull(r.tally).faceMillis.toFloat(), 200f)
        assertEquals("3 piscadas: faltam 29 min", RapidBlinkSummary.verdicts(r)[0].title)

        val gone = Lab(Mode.LONG)
        gone.faceAt = { false }
        assertEquals(RapidBlinkEnd.NO_FACE, gone.run()?.end)
        assertEquals(300.0, gone.seconds, 0.1)
        assertEquals(RapidBlinkTally(), gone.protocol.result?.tally, "sem rosto, nada soma")
    }

    @Test
    fun theLongVerdictsFollowTheTable() {
        fun title(millis: Long, falses: Int): String {
            val t = RapidBlinkTally(1, millis, BlinkRule.entries.associateWith { falses })
            return RapidBlinkSummary.verdicts(RapidBlinkResult(RapidBlinkEnd.USER, emptyList(), Float.NaN, Float.NaN, emptyMap(), t, 0))[0].title
        }
        val full = RapidBlinkTally.TARGET_MILLIS
        assertEquals("3 piscadas: meta provada", title(full, 0))
        assertEquals("3 piscadas: na meta, sem prova", title(full, 1))
        assertEquals("3 piscadas: na meta, sem prova", title(full, 3))
        assertEquals("3 piscadas: reprova", title(full, 4))
        assertEquals("3 piscadas: faltam 1 min", title(full - 1, 0))
        assertEquals("3 piscadas: faltam 20 min, e já reprovaria", title(10 * 60_000L, 4))
    }

    @Test
    fun repeatedFramesAreNotALiveCameraAndNothingRunsBeforeStart() {
        val lab = Lab()
        assertFalse(lab.protocol.running)
        lab.protocol.onFrame(face(1L))
        lab.protocol.onTick()
        assertEquals(emptyList(), lab.said)
        lab.protocol.start()
        lab.protocol.start()
        assertEquals(listOf(RapidBlinkPrompt.INTRO), lab.said, "toque duplo")
        repeat(301) {
            lab.clock.advanceMillis(10)
            lab.protocol.onFrame(face(9L))
            lab.protocol.onTick()
        }
        assertEquals(RapidBlinkEnd.NO_FRAMES, lab.protocol.result?.end)
    }

    private companion object {
        const val MILLI = 1_000_000L
    }
}
