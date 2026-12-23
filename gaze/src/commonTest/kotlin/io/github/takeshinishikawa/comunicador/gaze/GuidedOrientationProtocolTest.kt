package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Máquina de estados do roteiro guiado, com relógio e fala falsos e uma "pessoa" sintética. */
class GuidedOrientationProtocolTest {
    private class FakeOutput(private val clock: FakeClock) : GuidedOutput {
        val prompts = mutableListOf<GuidedPrompt>()
        val beeps = mutableListOf<GuidedBeep>()
        val finished = mutableListOf<OrientationResult>()
        var pendingId: Int? = null
        var startedAt = 0L
        var stops = 0

        /** `false` = a cadeia de fala caiu em texto + bipe (nenhuma voz). */
        var audible: (GuidedPrompt) -> Boolean = { true }
        var pendingPrompt: GuidedPrompt? = null

        override fun say(id: Int, prompt: GuidedPrompt) {
            prompts += prompt
            pendingPrompt = prompt
            pendingId = id
            startedAt = clock.nowNanos()
        }

        override fun stopSpeech() {
            stops++
            pendingId = null
        }

        override fun beep(beep: GuidedBeep) {
            beeps += beep
        }

        override fun orientationFinished(result: OrientationResult) {
            finished += result
        }
    }

    /** Pessoa olhando para [gaze]; [weakRight] = olha pouco para a direita (amplitude abaixo do mínimo). */
    private fun person(ts: Long, gaze: Direction, jitter: Boolean, weakRight: Boolean = false): FaceFeatures {
        val j = if (jitter) 0.002f else -0.002f
        return when (gaze) {
            Direction.UP -> face(ts, irisX = j, irisY = 0.06f, up = 0.5f, down = 0f)
            Direction.DOWN -> face(ts, irisX = j, irisY = -0.06f, up = 0f, down = 0.5f)
            Direction.LEFT -> face(ts, irisX = -0.06f + j, hBlend = -0.4f)
            Direction.RIGHT -> if (weakRight) face(ts, irisX = 0.002f + j, hBlend = 0.005f) else face(ts, irisX = 0.06f + j, hBlend = 0.4f)
            else -> face(ts, irisX = j, hBlend = j)
        }
    }

    private inner class Harness(
        var rotation: Int = 0,
        private val speechMillis: Long = 800,
        /** Decide para onde a pessoa olha: padrão = o ponto da tela (ou o centro). */
        var look: (GuidedOrientationProtocol) -> Direction = { it.displayTarget ?: Direction.CENTER },
        var weakRight: (GuidedOrientationProtocol) -> Boolean = { false },
        /** Gira para a orientação pedida assim que ouve o pedido (e o aviso de orientação errada). */
        var autoRotate: Boolean = true,
        order: List<TestOrientation> = listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE),
        /** Rosto fora da câmera neste quadro. */
        var noFace: (GuidedOrientationProtocol) -> Boolean = { false },
        /** Íris parece olhar para a direita quando a pessoa olha o centro (blendshapes no centro). */
        var irisOffCenter: (GuidedOrientationProtocol) -> Boolean = { false },
    ) {
        val clock = FakeClock()
        val out = FakeOutput(clock)
        val protocol = GuidedOrientationProtocol(clock, out, seed = 11L, initialRotation = rotation, order = order)
        private var frame = 0
        private var lastSpeechDone = 0L
        private var wasCollecting = false

        fun step() {
            clock.advanceNanos(FRAME_NANOS_30FPS)
            val id = out.pendingId
            if (id != null && clock.nowNanos() - out.startedAt >= speechMillis * 1_000_000L) {
                out.pendingId = null
                lastSpeechDone = clock.nowNanos()
                protocol.onSpeechDone(id, audible = out.pendingPrompt?.let(out.audible) ?: true)
            }
            if (autoRotate) {
                val p = out.prompts.lastOrNull()
                val wanted = when (p) {
                    is GuidedPrompt.WrongOrientation -> p.expected
                    else -> null
                }
                if (wanted != null && !wanted.matches(rotation)) {
                    rotation = if (wanted == TestOrientation.PORTRAIT) 0 else 90
                    protocol.onRotation(rotation)
                }
            }
            protocol.onTick()
            val ts = clock.nowNanos()
            val gaze = look(protocol)
            val f = when {
                noFace(protocol) -> FaceFeatures.noFace(ts)
                gaze == Direction.CENTER && irisOffCenter(protocol) -> face(ts, irisX = 0.06f, hBlend = 0f)
                else -> person(ts, gaze, frame % 2 == 0, weakRight(protocol))
            }
            frame++
            protocol.onFrame(f)
            // Nunca colhe enquanto fala; a coleta só começa ≥ 300 ms depois do fim da fala.
            val collecting = protocol.collecting
            assertFalse(collecting && protocol.speaking, "colhendo durante a fala")
            if (collecting && !wasCollecting) {
                val gap = (clock.nowNanos() - lastSpeechDone) / 1_000_000L
                assertTrue(gap >= 300L, "coleta começou $gap ms depois da fala")
            }
            wasCollecting = collecting
        }

        fun runUntil(maxSeconds: Int = 600, done: () -> Boolean) {
            val maxFrames = maxSeconds * 30
            var n = 0
            while (!done() && n++ < maxFrames) step()
            assertTrue(done(), "não chegou ao estado esperado; etapa ${protocol.step}, falas ${out.prompts.takeLast(5)}")
        }
    }

    @Test
    fun fullScriptPortraitThenLandscape() {
        val h = Harness(rotation = 0)
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED && !h.protocol.speaking }
        val p = h.out.prompts
        assertEquals(GuidedPrompt.Preparation, p[0])
        assertEquals(GuidedPrompt.AskOrientation(TestOrientation.PORTRAIT, part = 1), p[1])
        assertEquals(GuidedPrompt.CalibrationIntro, p[2])
        // Calibração: centro e os lados além da borda, com "volte ao centro" entre um lado e outro.
        assertEquals<List<GuidedPrompt>>(
            listOf(
                GuidedPrompt.LookAt(Direction.CENTER, false), GuidedPrompt.LookAt(Direction.UP, false), GuidedPrompt.ReturnToCenter,
                GuidedPrompt.LookAt(Direction.DOWN, false), GuidedPrompt.ReturnToCenter, GuidedPrompt.LookAt(Direction.LEFT, false),
                GuidedPrompt.ReturnToCenter, GuidedPrompt.LookAt(Direction.RIGHT, false),
            ),
            p.subList(3, 11),
        )
        assertEquals(GuidedPrompt.TrialIntro, p[11])
        val done = p.indexOf(GuidedPrompt.OrientationDone(TestOrientation.PORTRAIT))
        // Teste: cada alvo é falado (além da borda) e seguido de "volte ao centro", menos o último.
        val expectedTrial = DirectionAccuracyTrial(11L, scoreBlendshapes = true).targets
            .flatMap { listOf(GuidedPrompt.LookAt(it, false), GuidedPrompt.ReturnToCenter) }.dropLast(1)
        assertEquals<List<GuidedPrompt>>(expectedTrial, p.subList(12, done))
        assertEquals(GuidedPrompt.AskOrientation(TestOrientation.LANDSCAPE, part = 2), p[done + 1])
        // Ainda em retrato: avisa por voz e espera girar.
        assertEquals(GuidedPrompt.WrongOrientation(TestOrientation.LANDSCAPE), p[done + 2])
        assertEquals(GuidedPrompt.CalibrationIntro, p[done + 3])
        assertEquals(GuidedPrompt.Finished, p.last())
        assertEquals(2, h.out.finished.size)
        assertEquals(listOf(TestOrientation.PORTRAIT, TestOrientation.LANDSCAPE), h.protocol.results.map { it.orientation })
        assertEquals(90, h.protocol.results[1].rotationDegrees)
        for ((i, r) in h.protocol.results.withIndex()) {
            assertEquals(i, r.partIndex)
            assertEquals(0, r.discarded)
            assertEquals(0, r.interruptions)
            assertTrue(r.redoneSides.isEmpty())
            assertEquals(setOf(SignalVariant.BLENDSHAPES, SignalVariant.IRIS_ONLY), r.weakSidesByVariant.keys)
            r.results.forEach { v ->
                assertEquals(20, v.hits, "${r.orientation} ${v.variant}")
                assertEquals(1.0, v.hitRateOverPlanned)
            }
            // Pose da cabeça: só medianas (a pessoa sintética fica a 45 cm, cabeça reta).
            assertEquals(45f, r.headPose.headZMedian)
            assertEquals(0f, r.headPose.yawMedian)
            assertTrue(r.headPose.frames > 100)
            assertTrue(r.centerFractionByVariant.values.all { it > 0.5f }, "centro: ${r.centerFractionByVariant}")
        }
        assertEquals(40, h.out.beeps.count { it == GuidedBeep.TARGET })
        assertEquals(40, h.out.beeps.count { it == GuidedBeep.HIT })
        assertEquals(2, h.out.beeps.count { it == GuidedBeep.END })
        assertEquals(1f, h.protocol.progress)
    }

    @Test
    fun trialTargetIsSpokenBeforeItsTimeStartsAndShownAsASideNotAPoint() {
        val h = Harness(rotation = 0)
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.TRIAL_CUE }
        val target = DirectionAccuracyTrial(11L, scoreBlendshapes = true).targets[0]
        assertEquals(GuidedPrompt.LookAt(target, false), h.out.prompts.last())
        assertEquals(target, h.protocol.displayTarget)
        assertFalse(h.protocol.collecting)
        assertEquals(0, h.out.beeps.count { it == GuidedBeep.TARGET })
        // A pessoa olha para o centro enquanto a voz fala: nada conta até o bipe do alvo.
        h.look = { Direction.CENTER }
        h.runUntil(maxSeconds = 5) { GuidedBeep.TARGET in h.out.beeps }
        assertEquals(GuidedOrientationProtocol.Step.TRIAL, h.protocol.step)
        h.runUntil(maxSeconds = 5) { GuidedBeep.MISS in h.out.beeps }
        assertEquals(GuidedPrompt.ReturnToCenter, h.out.prompts.last())
    }

    @Test
    fun wrongOrientationAtStartIsAnnouncedRepeatedAndWaitsForRotation() {
        val h = Harness(rotation = 90, autoRotate = false)
        h.protocol.start()
        h.runUntil(maxSeconds = 30) { h.out.prompts.count { it is GuidedPrompt.WrongOrientation } >= 2 }
        assertEquals(GuidedPrompt.WrongOrientation(TestOrientation.PORTRAIT), h.out.prompts[2])
        assertTrue(h.protocol.waitingForOrientation)
        assertFalse(GuidedPrompt.CalibrationIntro in h.out.prompts)
        h.rotation = 0
        h.protocol.onRotation(0)
        h.runUntil(maxSeconds = 10) { GuidedPrompt.CalibrationIntro in h.out.prompts }
    }

    @Test
    fun rotationDuringCalibrationInterruptsAndRestartsThatPart() {
        val h = Harness(rotation = 0, autoRotate = false)
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.CALIBRATING }
        h.rotation = 90
        h.protocol.onRotation(90)
        assertEquals(GuidedPrompt.Interrupted(TestOrientation.PORTRAIT, flipped = false), h.out.prompts.last())
        assertTrue(h.out.stops >= 1)
        assertEquals(GuidedOrientationProtocol.Step.WAIT_ORIENTATION, h.protocol.step)
        repeat(90) { h.step() }
        assertEquals(1, h.out.prompts.count { it == GuidedPrompt.CalibrationIntro })
        h.rotation = 0
        h.protocol.onRotation(0)
        h.runUntil(maxSeconds = 10) { h.out.prompts.count { it == GuidedPrompt.CalibrationIntro } == 2 }
    }

    @Test
    fun weakSideIsRedoneByVoiceInsteadOfAccepted() {
        var redone = false
        val h = Harness(rotation = 0)
        // Na 1ª coleta da direita a pessoa mal mexe os olhos; no "refaça" olha direito.
        h.weakRight = { p -> !redone && p.step == GuidedOrientationProtocol.Step.CALIBRATING }
        h.protocol.start()
        h.runUntil { h.out.prompts.lastOrNull() == GuidedPrompt.RedoSide(Direction.RIGHT) }
        redone = true
        h.runUntil { h.out.finished.isNotEmpty() }
        val r = h.out.finished.first()
        assertEquals(mapOf(Direction.RIGHT to 1), r.redoneSides)
        assertTrue(r.weakSides.isEmpty())
    }

    @Test
    fun persistentWeakSideIsRedoneTwiceThenAcceptedAndReported() {
        val h = Harness(rotation = 0)
        h.weakRight = { true }
        h.protocol.start()
        h.runUntil { h.out.finished.isNotEmpty() }
        val r = h.out.finished.first()
        assertEquals(2, h.out.prompts.count { it == GuidedPrompt.RedoSide(Direction.RIGHT) })
        assertEquals(mapOf(Direction.RIGHT to 2), r.redoneSides)
        assertEquals(setOf(Direction.RIGHT), r.weakSides)
    }

    @Test
    fun unstableCenterIsPromptedByVoiceAndDiscardsWithoutEndingTheTest() {
        val h = Harness(rotation = 0)
        // No teste, a pessoa só volta ao centro depois do 2º aviso por voz.
        var trialStarted = false
        h.look = { p ->
            if (p.step == GuidedOrientationProtocol.Step.TRIAL) trialStarted = true
            if (trialStarted && h.out.finished.isEmpty() && p.displayTarget == Direction.CENTER && h.out.prompts.count { it == GuidedPrompt.LookCenter } < 2) {
                Direction.LEFT
            } else {
                p.displayTarget ?: Direction.CENTER
            }
        }
        h.protocol.start()
        h.runUntil { h.out.finished.isNotEmpty() }
        val r = h.out.finished.first()
        // Tentativas 1 e 2 perdidas (um aviso antes de cada nova tentativa); na 3ª a pessoa volta ao centro.
        assertEquals(2, r.centerPrompts)
        assertEquals(2, h.out.prompts.count { it == GuidedPrompt.LookCenter })
        r.results.forEach { assertEquals(20, it.total) }
        assertEquals(0, r.discarded)
    }

    @Test
    fun neverCenteringDiscardsTargetsButTheTestStillEnds() {
        val h = Harness(rotation = 0)
        var trialStarted = false
        // Na 1ª orientação, a pessoa olha sempre para a esquerda no teste: todos os alvos descartados, teste termina.
        h.look = { p ->
            if (p.step == GuidedOrientationProtocol.Step.TRIAL) trialStarted = true
            if (trialStarted && h.out.finished.isEmpty()) Direction.LEFT else p.displayTarget ?: Direction.CENTER
        }
        h.protocol.start()
        h.runUntil(maxSeconds = 1_200) { h.out.finished.isNotEmpty() }
        val r = h.out.finished.first()
        assertEquals(20, r.discarded)
        assertEquals(40, r.centerPrompts) // 2 avisos por alvo (tentativas 2 e 3)
        assertEquals(GuidedOrientationProtocol.Step.ORIENTATION_DONE, h.protocol.step)
    }

    @Test
    fun pauseStopsSpeechAndResumeRepeatsTheCurrentTarget() {
        val h = Harness(rotation = 0)
        h.protocol.start()
        h.runUntil { h.out.prompts.lastOrNull() == GuidedPrompt.LookAt(Direction.UP, false) && h.protocol.step == GuidedOrientationProtocol.Step.CALIBRATING }
        val stopsBefore = h.out.stops
        h.protocol.pause()
        assertEquals(GuidedOrientationProtocol.Step.PAUSED, h.protocol.step)
        assertEquals(stopsBefore + 1, h.out.stops)
        val promptsBefore = h.out.prompts.size
        repeat(300) { h.step() }
        assertEquals(promptsBefore, h.out.prompts.size)
        assertFalse(h.protocol.collecting)
        h.protocol.resume()
        assertEquals(GuidedPrompt.Resumed, h.out.prompts.last())
        h.runUntil(maxSeconds = 10) { h.out.prompts.size == promptsBefore + 2 }
        assertEquals(GuidedPrompt.LookAt(Direction.UP, false), h.out.prompts.last())
        h.runUntil { h.out.finished.isNotEmpty() }
    }

    @Test
    fun stuckSpeechTimesOutInsteadOfFreezingTheScript() {
        val h = Harness(rotation = 0, speechMillis = 120_000)
        h.protocol.start()
        h.runUntil(maxSeconds = 40) { h.out.prompts.size >= 2 }
        assertEquals(GuidedPrompt.AskOrientation(TestOrientation.PORTRAIT), h.out.prompts[1])
    }

    @Test
    fun flipBetween90And270DuringLandscapeIsAnInterruptionAndRecalibrates() {
        val h = Harness(rotation = 90, autoRotate = false, order = listOf(TestOrientation.LANDSCAPE, TestOrientation.PORTRAIT))
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.TRIAL }
        assertEquals(GuidedPrompt.AskOrientation(TestOrientation.LANDSCAPE, part = 1), h.out.prompts[1])
        // Continua "paisagem", mas a câmera trocou de lado: para, avisa e refaz a calibração.
        h.rotation = 270
        h.protocol.onRotation(270)
        assertEquals(GuidedPrompt.Interrupted(TestOrientation.LANDSCAPE, flipped = true), h.out.prompts.last())
        assertEquals(GuidedOrientationProtocol.Step.WAIT_ORIENTATION, h.protocol.step)
        assertFalse(h.protocol.collecting)
        h.runUntil { h.out.finished.isNotEmpty() }
        assertEquals(2, h.out.prompts.count { it == GuidedPrompt.CalibrationIntro })
        val r = h.out.finished.single()
        assertEquals(TestOrientation.LANDSCAPE, r.orientation)
        assertEquals(270, r.rotationDegrees)
        assertEquals(1, r.interruptions)
        assertEquals(0, r.partIndex)
    }

    @Test
    fun landscapeFirstOrderAsksLandscapeThenPortrait() {
        val h = Harness(rotation = 0, order = listOf(TestOrientation.LANDSCAPE, TestOrientation.PORTRAIT))
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED && !h.protocol.speaking }
        assertEquals(GuidedPrompt.AskOrientation(TestOrientation.LANDSCAPE, part = 1), h.out.prompts[1])
        assertTrue(GuidedPrompt.AskOrientation(TestOrientation.PORTRAIT, part = 2) in h.out.prompts)
        assertEquals(listOf(TestOrientation.LANDSCAPE, TestOrientation.PORTRAIT), h.protocol.results.map { it.orientation })
        assertEquals(listOf(0, 1), h.protocol.results.map { it.partIndex })
    }

    @Test
    fun fallbackToTextDuringCollectionPausesInsteadOfCollecting() {
        val h = Harness(rotation = 0)
        var voiceBack = false
        // A voz some só na fala do alvo de cima (etapa de coleta): o roteiro pausa, nunca colhe com texto na tela.
        h.out.audible = { p -> voiceBack || p != GuidedPrompt.LookAt(Direction.UP, false) }
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.PAUSED }
        assertEquals(GuidedOrientationProtocol.PauseReason.NO_VOICE, h.protocol.pauseReason)
        assertFalse(h.protocol.collecting)
        val promptsBefore = h.out.prompts.size
        repeat(150) { h.step() }
        assertEquals(promptsBefore, h.out.prompts.size)
        voiceBack = true
        h.protocol.resume()
        assertEquals(null, h.protocol.pauseReason)
        h.runUntil { h.out.finished.isNotEmpty() }
        val r = h.out.finished.first()
        assertEquals(1, r.noVoicePauses)
        assertEquals(1, r.pauses)
    }

    @Test
    fun fallbackToTextOutsideCollectionDoesNotPause() {
        val h = Harness(rotation = 0)
        h.out.audible = { p -> p != GuidedPrompt.Preparation }
        h.protocol.start()
        h.runUntil { GuidedPrompt.CalibrationIntro in h.out.prompts }
        assertTrue(h.protocol.step != GuidedOrientationProtocol.Step.PAUSED)
    }

    @Test
    fun calibrationGivesUpAfterThreeRestartsAndMovesToTheNextPart() {
        val h = Harness(rotation = 0)
        // Na 1ª parte o rosto some sempre que a coleta da calibração está valendo.
        h.noFace = { p -> h.out.finished.isEmpty() && p.step == GuidedOrientationProtocol.Step.CALIBRATING && p.collecting }
        h.protocol.start()
        h.runUntil(maxSeconds = 1_200) { h.out.finished.isNotEmpty() }
        assertEquals(3, h.out.prompts.count { it == GuidedPrompt.CalibrationRestart })
        assertEquals(1, h.out.prompts.count { it == GuidedPrompt.CalibrationGaveUp })
        val r = h.out.finished.single()
        assertTrue(r.calibrationFailed)
        assertEquals(3, r.calibrationRestarts)
        assertTrue(r.results.isEmpty())
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED && !h.protocol.speaking }
        assertEquals(2, h.protocol.results.size)
        assertFalse(h.protocol.results[1].calibrationFailed)
        assertEquals(0, h.protocol.results[1].calibrationRestarts)
    }

    @Test
    fun centerRuleIsNeutralBothScoredVariantsMustBeCentered() {
        val h = Harness(rotation = 0)
        var trialStarted = false
        // No teste da 1ª parte, olhando o centro, os blendshapes dizem centro mas a íris diz direita: com a regra
        // neutra o alvo não aparece (antes, só a variante blend decidia e o alvo aparecia).
        h.irisOffCenter = { p ->
            if (p.step == GuidedOrientationProtocol.Step.TRIAL) trialStarted = true
            trialStarted && h.out.finished.isEmpty()
        }
        h.protocol.start()
        h.runUntil(maxSeconds = 1_200) { h.out.finished.isNotEmpty() }
        val r = h.out.finished.single()
        assertEquals(20, r.discarded)
        val blend = r.centerFractionByVariant.getValue(SignalVariant.BLENDSHAPES)
        val iris = r.centerFractionByVariant.getValue(SignalVariant.IRIS_ONLY)
        assertTrue(blend > 0.9f && iris < 0.1f, "blend $blend íris $iris")
        r.results.forEach {
            assertEquals(0, it.total)
            assertEquals(20, it.planned)
            assertEquals(0.0, it.hitRateOverPlanned)
        }
    }
}
