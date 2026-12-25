package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fala cujo fim nunca é avisado (1 h). */
private const val NEVER_MILLIS = 3_600_000L

/** Máquina de estados do roteiro guiado, com relógio e fala falsos e uma "pessoa" sintética. */
class GuidedOrientationProtocolTest {
    private class FakeOutput(private val clock: FakeClock) : GuidedOutput {
        val prompts = mutableListOf<GuidedPrompt>()
        /** Instante (ns do relógio falso) de cada fala de [prompts]. */
        val promptTimes = mutableListOf<Long>()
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
            promptTimes += clock.nowNanos()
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
        config: GuidedOrientationProtocol.Config = GuidedOrientationProtocol.Config(),
        /** Substitui a pessoa sintética (quadro para o olhar pedido); `null` = [person]. */
        var faceFor: ((ts: Long, gaze: Direction) -> FaceFeatures)? = null,
    ) {
        val clock = FakeClock()
        val out = FakeOutput(clock)
        private val gapMillis = config.gapAfterSpeechMillis
        val protocol = GuidedOrientationProtocol(clock, out, seed = 11L, initialRotation = rotation, config = config, order = order)
        private var frame = 0
        private var lastSpeechDone = 0L
        private var wasCollecting = false

        /** A câmera não entrega quadros; o roteiro só anda por [GuidedOrientationProtocol.onTick]. */
        var cameraOff = false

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
            if (cameraOff) return
            val ts = clock.nowNanos()
            val gaze = look(protocol)
            val f = when {
                noFace(protocol) -> FaceFeatures.noFace(ts)
                gaze == Direction.CENTER && irisOffCenter(protocol) -> face(ts, irisX = 0.06f, hBlend = 0f)
                faceFor != null -> faceFor!!(ts, gaze)
                else -> person(ts, gaze, frame % 2 == 0, weakRight(protocol))
            }
            frame++
            protocol.onFrame(f)
            // Nunca colhe enquanto fala; a coleta só começa depois do fim da fala + intervalo (200 ms).
            val collecting = protocol.collecting
            assertFalse(collecting && protocol.speaking, "colhendo durante a fala")
            if (collecting && !wasCollecting) {
                val gap = (clock.nowNanos() - lastSpeechDone) / 1_000_000L
                assertTrue(gap >= gapMillis, "coleta começou $gap ms depois da fala")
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
        // Teste: cada alvo é falado curto; o bipe de acerto/erro é a deixa para voltar ao centro (sem fala).
        val expectedTrial = DirectionAccuracyTrial(11L, scoreBlendshapes = true).targets.map { GuidedPrompt.TrialCue(it) }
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
        assertEquals(GuidedPrompt.TrialCue(target), h.out.prompts.last())
        assertEquals(target, h.protocol.displayTarget)
        assertFalse(h.protocol.collecting)
        assertEquals(0, h.out.beeps.count { it == GuidedBeep.TARGET })
        // A pessoa olha para o centro enquanto a voz fala: nada conta até o bipe do alvo.
        h.look = { Direction.CENTER }
        h.runUntil(maxSeconds = 5) { GuidedBeep.TARGET in h.out.beeps }
        assertEquals(GuidedOrientationProtocol.Step.TRIAL, h.protocol.step)
        h.runUntil(maxSeconds = 5) { GuidedBeep.MISS in h.out.beeps }
        // Sem "volte ao centro" falado: o descanso começa direto, com o ponto do centro.
        assertEquals(GuidedPrompt.TrialCue(target), h.out.prompts.last())
        assertFalse(h.protocol.speaking)
        assertEquals(Direction.CENTER, h.protocol.displayTarget)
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
    fun neverCenteringEndsThePartAfterThreeDiscardsInsteadOfLooping() {
        val h = Harness(rotation = 0)
        var trialStarted = false
        var trialStartNanos = 0L
        // Na 1ª orientação, a pessoa olha sempre para a esquerda no teste. Antes: 20 alvos descartados, 40 avisos
        // "olhe para o centro" e vários minutos. Agora: 3 alvos seguidos descartados encerram a parte e o roteiro segue.
        h.look = { p ->
            if (p.step == GuidedOrientationProtocol.Step.TRIAL && !trialStarted) {
                trialStarted = true
                trialStartNanos = h.clock.nowNanos()
            }
            if (trialStarted && h.out.finished.isEmpty()) Direction.LEFT else p.displayTarget ?: Direction.CENTER
        }
        h.protocol.start()
        h.runUntil(maxSeconds = 300) { h.out.finished.isNotEmpty() }
        val r = h.out.finished.first()
        assertTrue(r.stoppedForUnstableCenter)
        assertEquals(3, r.discarded)
        assertEquals(17, r.targetsNotRun)
        assertEquals(6, r.centerPrompts) // 2 avisos por alvo descartado (tentativas 2 e 3)
        val trialSeconds = (h.clock.nowNanos() - trialStartNanos) / 1_000_000_000L
        assertTrue(trialSeconds < 40, "parte presa no centro por $trialSeconds s")
        assertEquals(GuidedPrompt.CenterUnstable, h.out.prompts.last())
        r.results.forEach {
            assertEquals(0, it.total)
            assertEquals(20, it.planned)
        }
        // Diagnóstico do centro para o resumo: olhando para a esquerda, o horizontal nunca está no centro.
        val axes = r.centerAxes.getValue(SignalVariant.IRIS_ONLY)
        assertEquals(0f, axes.horizontalFraction)
        assertTrue(axes.horizontalMedianAbs > axes.threshold)
        // A 2ª parte roda inteira.
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED && !h.protocol.speaking }
        assertFalse(h.protocol.results[1].stoppedForUnstableCenter)
        h.protocol.results[1].results.forEach { assertEquals(20, it.hits) }
    }

    @Test
    fun nonConsecutiveDiscardsDoNotEndThePart() {
        // 2 descartes, 1 alvo terminado, mais 2 descartes: 4 no total, nunca 3 seguidos → a parte roda os 20 alvos.
        val h = Harness(rotation = 0, order = listOf(TestOrientation.PORTRAIT))
        fun lookCenters() = h.out.prompts.count { it == GuidedPrompt.LookCenter }
        fun answered() = h.out.beeps.count { it == GuidedBeep.HIT || it == GuidedBeep.MISS }
        h.look = { p ->
            val resting = p.step == GuidedOrientationProtocol.Step.TRIAL && p.displayTarget == Direction.CENTER
            // Avisos 1–4: alvos 1 e 2 descartados; o 5º cai no alvo 3, que centra na 2ª tentativa. Avisos 6–9: 3º e 4º
            // descartes; o 10º cai no alvo seguinte, que centra na 2ª tentativa.
            val offCenter = lookCenters() <= 4 || (answered() >= 1 && lookCenters() <= 9)
            if (resting && offCenter) Direction.LEFT else p.displayTarget ?: Direction.CENTER
        }
        h.protocol.start()
        h.runUntil { h.out.finished.isNotEmpty() }
        val r = h.out.finished.single()
        assertFalse(r.stoppedForUnstableCenter)
        assertEquals(4, r.discarded)
        assertEquals(0, r.targetsNotRun)
        r.results.forEach { assertEquals(16, it.total) }
        assertEquals(10, h.out.prompts.count { it == GuidedPrompt.LookCenter })
    }

    @Test
    fun narrowCalibratedSideNoLongerMakesTheCenterUnreachable() {
        // Reprodução do "só mandava olhar para o centro": íris com amplitude calibrada estreita (~4 MAD do ruído do
        // neutro) nos dois eixos; blendshapes bons. Olhando o ponto do centro, o ruído sozinho passa de 0,35 do lado
        // calibrado em ~35 % dos quadros de cada eixo; 300 ms seguidos nos 4 sinais quase nunca acontecem.
        fun run(policy: CenterStabilityPolicy): OrientationResult {
            val rnd = kotlin.random.Random(7)
            fun gauss(): Float {
                val u1 = rnd.nextDouble().coerceAtLeast(1e-12)
                val u2 = rnd.nextDouble()
                return (kotlin.math.sqrt(-2.0 * kotlin.math.ln(u1)) * kotlin.math.cos(2.0 * kotlin.math.PI * u2)).toFloat()
            }
            val sigma = 0.003f
            val span = 0.008f
            val h = Harness(
                rotation = 90,
                order = listOf(TestOrientation.LANDSCAPE),
                config = GuidedOrientationProtocol.Config(centerPolicy = policy),
            )
            h.faceFor = { ts, gaze ->
                val (x, y) = when (gaze) {
                    Direction.UP -> 0f to span
                    Direction.DOWN -> 0f to -span
                    Direction.LEFT -> -span to 0f
                    Direction.RIGHT -> span to 0f
                    else -> 0f to 0f
                }
                val (bh, up, down) = when (gaze) {
                    Direction.UP -> Triple(0f, 0.5f, 0f)
                    Direction.DOWN -> Triple(0f, 0f, 0.5f)
                    Direction.LEFT -> Triple(-0.4f, 0.1f, 0.1f)
                    Direction.RIGHT -> Triple(0.4f, 0.1f, 0.1f)
                    else -> Triple(0f, 0.1f, 0.1f)
                }
                face(ts, irisX = x + sigma * gauss(), irisY = y + sigma * gauss(), up = up, down = down, hBlend = bh + 0.005f * gauss())
            }
            h.protocol.start()
            h.runUntil(maxSeconds = 600) { h.out.finished.isNotEmpty() }
            return h.out.finished.single()
        }
        val before = run(CenterStabilityPolicy(noiseMads = 0f))
        assertTrue(before.stoppedForUnstableCenter, "sem piso de ruído o centro deveria travar: descartes ${before.discarded}")
        val irisBefore = before.centerAxes.getValue(SignalVariant.IRIS_ONLY)
        assertTrue(irisBefore.horizontalFraction < 0.8f && irisBefore.verticalFraction < 0.8f, "diagnóstico: $irisBefore")
        val after = run(CenterStabilityPolicy())
        assertFalse(after.stoppedForUnstableCenter)
        assertTrue(after.discarded <= 1, "descartes ${after.discarded}")
        assertEquals(0, after.targetsNotRun)
    }

    @Test
    fun centerPromptIsNeverRepeatedBackToBack() {
        // Esperas curtas de propósito: sem o intervalo mínimo, "olhe para o centro" sairia a cada ~0,5 s.
        val config = GuidedOrientationProtocol.Config(
            trial = DirectionAccuracyTrial.Config(
                restMillis = 0, firstRestMillis = 0, maxCenterWaitMillis = 400,
                pauseForCenterPrompt = true, pauseBeforeTarget = true,
            ),
        )
        val h = Harness(rotation = 0, config = config, speechMillis = 300)
        var trialStarted = false
        h.look = { p ->
            if (p.step == GuidedOrientationProtocol.Step.TRIAL) trialStarted = true
            if (trialStarted && h.out.finished.isEmpty()) Direction.LEFT else p.displayTarget ?: Direction.CENTER
        }
        h.protocol.start()
        h.runUntil(maxSeconds = 300) { h.out.finished.isNotEmpty() }
        val times = h.out.prompts.indices.filter { h.out.prompts[it] == GuidedPrompt.LookCenter }.map { h.out.promptTimes[it] }
        assertTrue(times.isNotEmpty())
        times.zipWithNext().forEach { (a, b) ->
            // Início a início ≥ fala (300 ms) + intervalo mínimo depois do fim dela.
            assertTrue((b - a) / 1_000_000L >= 300L + config.centerPromptGapMillis, "avisos de centro a ${(b - a) / 1_000_000L} ms")
        }
        val r = h.out.finished.first()
        assertTrue(r.skippedCenterPrompts > 0)
        assertTrue(r.stoppedForUnstableCenter)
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
        assertTrue(r.stoppedForUnstableCenter)
        assertEquals(3, r.discarded)
        val blend = r.centerFractionByVariant.getValue(SignalVariant.BLENDSHAPES)
        val iris = r.centerFractionByVariant.getValue(SignalVariant.IRIS_ONLY)
        assertTrue(blend > 0.9f && iris < 0.1f, "blend $blend íris $iris")
        r.results.forEach {
            assertEquals(0, it.total)
            assertEquals(20, it.planned)
            assertEquals(0.0, it.hitRateOverPlanned)
        }
    }

    @Test
    fun perfectRunWaitsLessAndSpeaksLess() {
        // Pessoa perfeita e fala instantânea: só as esperas do roteiro. Antes deste ajuste: 119,9 s e 105 falas
        // (38 "volte ao centro" no teste); agora ~80 s e 67 falas. Guarda contra voltar a ficar lento.
        val h = Harness(rotation = 0, speechMillis = 0)
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED && !h.protocol.speaking }
        val seconds = h.clock.nowNanos() / 1_000_000_000.0
        assertTrue(seconds < 85.0, "esperas do roteiro: $seconds s")
        assertEquals(67, h.out.prompts.size)
        // "Volte ao centro" só na calibração (3 por parte); no teste, o bipe de resposta é a deixa.
        assertEquals(6, h.out.prompts.count { it == GuidedPrompt.ReturnToCenter })
    }

    private fun Harness.seconds(): Double = clock.nowNanos() / 1e9

    /** Roda até o fim e confere que foi o limite da espera, com uma única fala de aviso. Devolve quanto durou (s). */
    private fun Harness.runToWaitLimit(maxSeconds: Int): Double {
        val from = seconds()
        runUntil(maxSeconds) { protocol.step == GuidedOrientationProtocol.Step.FINISHED }
        assertEquals(GuidedOrientationProtocol.EndReason.WAIT_LIMIT, protocol.endReason)
        assertEquals<GuidedPrompt>(GuidedPrompt.EndedEarly(GuidedOrientationProtocol.EndReason.WAIT_LIMIT), out.prompts.last())
        val elapsed = seconds() - from
        // Uma fala atrasada (até muda) depois do fim não muda nada nem reabre o roteiro.
        val said = out.prompts.size
        repeat(out.prompts.size + 1) { protocol.onSpeechDone(it, audible = false) }
        repeat(30 * 60) { step() }
        assertEquals(GuidedOrientationProtocol.Step.FINISHED, protocol.step)
        assertEquals(said, out.prompts.size)
        assertFalse(GuidedPrompt.Finished in out.prompts)
        return elapsed
    }

    @Test
    fun waitingForOrientationOrFaceInTheFirstPartHasALimit() {
        var n = 0
        val cases = mapOf(
            "deitado" to Harness(rotation = 90, autoRotate = false),
            "sem rosto" to Harness(noFace = { true }),
            // Rosto que some 1 quadro a cada 0,5 s: nunca fica 1 s à vista, e não pode zerar o limite.
            "rosto piscando" to Harness(noFace = { n++ % 15 == 0 }),
            "sem quadros" to Harness().apply { cameraOff = true },
        )
        for ((name, h) in cases) {
            h.protocol.start()
            h.runUntil(maxSeconds = 10) { h.protocol.step == GuidedOrientationProtocol.Step.WAIT_ORIENTATION }
            val waited = h.runToWaitLimit(maxSeconds = 70)
            assertTrue(waited in 59.9..62.0, "$name: $waited s")
            assertTrue(h.protocol.results.isEmpty(), name)
        }
    }

    /**
     * Celular na orientação errada com falas de [speechMillis]: passado o limite nenhum lembrete começa, e o roteiro
     * acaba assim que o lembrete em curso termina.
     */
    private fun assertWaitEndsWithSpeechOf(speechMillis: Long, cameraOff: Boolean = false) {
        val name = "fala de $speechMillis ms, câmera parada: $cameraOff"
        val h = Harness(rotation = 90, autoRotate = false, speechMillis = speechMillis)
        h.cameraOff = cameraOff
        h.protocol.start()
        h.runUntil(maxSeconds = 70) { h.protocol.step == GuidedOrientationProtocol.Step.WAIT_ORIENTATION }
        val from = h.seconds()
        // Fala sem conclusão conta como concluída em 30 s (speechTimeoutMillis).
        val longestSpeech = minOf(speechMillis / 1e3, 30.0)
        val waited = h.runToWaitLimit(maxSeconds = 120)
        assertTrue(waited in 59.9..60.5 + longestSpeech, "$name: $waited s")
        val reminders = h.out.prompts.indices.filter { h.out.prompts[it] is GuidedPrompt.WrongOrientation }
            .map { h.out.promptTimes[it] / 1e9 - from }
        assertTrue(reminders.size >= 2 && reminders.last() < 60.0, "$name: lembretes em $reminders")
    }

    @Test
    fun waitLimitHoldsWhenRemindersTakeAsLongAsTheirInterval() {
        // 7,8 s + 200 ms = intervalo dos lembretes; 13 s: o último começa logo antes do limite; 24 s: teto da fala no lab.
        for (millis in listOf(7_800L, 8_000L, 10_000L, 13_000L, 24_000L)) assertWaitEndsWithSpeechOf(millis)
    }

    @Test
    fun waitLimitHoldsWhenSpeechNeverReportsItsEnd() {
        assertWaitEndsWithSpeechOf(NEVER_MILLIS)
        assertWaitEndsWithSpeechOf(NEVER_MILLIS, cameraOff = true)
    }

    @Test
    fun waitLimitInTheSecondPartKeepsTheFirstPart() {
        val h = Harness(rotation = 0, autoRotate = false) // ninguém deita o celular
        h.protocol.start()
        h.runUntil { h.out.finished.isNotEmpty() }
        assertTrue(h.runToWaitLimit(maxSeconds = 75) < 70.0)
        val r = h.protocol.results.single()
        assertEquals(TestOrientation.PORTRAIT, r.orientation)
        r.results.forEach { assertEquals(20, it.hits) }
        assertEquals(TestOrientation.LANDSCAPE, h.protocol.orientation) // o que ficou esperando
    }

    @Test
    fun waitAfterARotationHasItsOwnFullLimit() {
        val h = Harness(rotation = 90, autoRotate = false)
        fun turn(rotation: Int) {
            h.rotation = rotation
            h.protocol.onRotation(rotation)
        }
        h.protocol.start()
        // 50 s na 1ª espera não descontam da espera de depois do giro.
        h.runUntil(maxSeconds = 60) { h.seconds() >= 50.0 }
        turn(0)
        h.runUntil(maxSeconds = 60) { h.protocol.step == GuidedOrientationProtocol.Step.TRIAL }
        turn(90)
        assertEquals(GuidedPrompt.Interrupted(TestOrientation.PORTRAIT), h.out.prompts.last())
        val waited = h.runToWaitLimit(maxSeconds = 75)
        assertTrue(waited in 60.0..63.0, "$waited s")
        assertTrue(h.protocol.results.isEmpty())
    }

    @Test
    fun turningThePhoneJustBeforeTheLimitStillStartsThePart() {
        val h = Harness(rotation = 90, autoRotate = false)
        h.protocol.start()
        h.runUntil(maxSeconds = 10) { h.protocol.step == GuidedOrientationProtocol.Step.WAIT_ORIENTATION }
        val end = h.seconds() + 58.0
        h.runUntil(maxSeconds = 60) { h.seconds() >= end }
        h.rotation = 0
        h.protocol.onRotation(0)
        h.runUntil(maxSeconds = 5) { GuidedPrompt.CalibrationIntro in h.out.prompts }
        h.runUntil { h.out.finished.isNotEmpty() }
    }

    @Test
    fun stoppedCameraInCalibrationAndTrialPausesByVoiceAndResumes() {
        val h = Harness(order = listOf(TestOrientation.PORTRAIT))
        h.protocol.start()
        for ((i, at) in listOf(GuidedOrientationProtocol.Step.CALIBRATING, GuidedOrientationProtocol.Step.TRIAL).withIndex()) {
            h.runUntil { h.protocol.step == at && h.protocol.collecting }
            h.cameraOff = true
            val from = h.seconds()
            h.runUntil(maxSeconds = 4) { h.protocol.step == GuidedOrientationProtocol.Step.PAUSED }
            assertTrue(h.seconds() - from in 2.9..3.1, "$at: ${h.seconds() - from} s")
            assertEquals(GuidedOrientationProtocol.PauseReason.NO_FRAMES, h.protocol.pauseReason)
            assertEquals<GuidedPrompt>(GuidedPrompt.CameraStopped, h.out.prompts.last())
            // O fim (mudo) dessa fala não mexe na pausa nem no motivo.
            h.out.audible = { it != GuidedPrompt.CameraStopped }
            repeat(60) { h.step() }
            assertEquals(GuidedOrientationProtocol.PauseReason.NO_FRAMES, h.protocol.pauseReason)
            // Continuar com a câmera ainda parada: avisa de novo, sem ficar preso.
            h.protocol.resume()
            h.runUntil(maxSeconds = 10) { h.protocol.step == GuidedOrientationProtocol.Step.PAUSED }
            assertEquals(2 * (i + 1), h.out.prompts.count { it == GuidedPrompt.CameraStopped })
            h.cameraOff = false
            h.protocol.resume() // por cima da fala da pausa
            assertNull(h.protocol.pauseReason)
        }
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED }
        assertNull(h.protocol.endReason)
        val r = h.protocol.results.single()
        assertEquals(4, r.pauses)
        assertEquals(0, r.noVoicePauses)
        r.results.forEach { assertEquals(20, it.hits) }
    }

    @Test
    fun cameraGapShorterThanTheLimitChangesNothing() {
        val h = Harness(order = listOf(TestOrientation.PORTRAIT))
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.TRIAL }
        h.cameraOff = true
        repeat(30 * 2) { h.step() }
        h.cameraOff = false
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.FINISHED }
        assertEquals(0, h.protocol.results.single().pauses)
    }

    @Test
    fun longPauseTriggersNeitherTheWaitLimitNorTheStoppedCamera() {
        val h = Harness(rotation = 90, autoRotate = false)
        h.protocol.start()
        h.runUntil(maxSeconds = 60) { h.seconds() >= 50.0 }
        h.protocol.pause()
        h.clock.advanceNanos(600_000_000_000L) // 10 min em segundo plano: nem tique nem quadro
        h.protocol.resume()
        val resumed = h.seconds()
        h.runUntil(maxSeconds = 60) { h.seconds() >= resumed + 50.0 }
        assertTrue(h.protocol.waitingForOrientation)
        h.rotation = 0
        h.protocol.onRotation(0)
        for (at in listOf(GuidedOrientationProtocol.Step.CALIBRATING, GuidedOrientationProtocol.Step.TRIAL)) {
            h.runUntil { h.protocol.step == at && h.protocol.collecting }
            h.protocol.pause()
            h.clock.advanceNanos(600_000_000_000L)
            h.protocol.resume()
            // A câmera só volta 2 s depois de a coleta recomeçar.
            h.cameraOff = true
            h.runUntil(maxSeconds = 10) { h.protocol.collecting }
            repeat(30 * 2) { h.step() }
            h.cameraOff = false
        }
        h.runUntil { h.out.finished.isNotEmpty() }
        assertFalse(GuidedPrompt.CameraStopped in h.out.prompts)
        assertEquals(3, h.out.finished.single().pauses)
    }

    @Test
    fun leavingOnPauseShowsTheFinishedPartsAndOnlyThem() {
        val h = Harness(rotation = 0)
        h.protocol.start()
        h.runUntil { h.protocol.step == GuidedOrientationProtocol.Step.TRIAL }
        h.protocol.endEarly()
        assertEquals(GuidedOrientationProtocol.Step.TRIAL, h.protocol.step) // só na pausa
        h.protocol.pause()
        h.protocol.endEarly()
        assertEquals(GuidedOrientationProtocol.Step.PAUSED, h.protocol.step) // nada pronto: quem usa sai
        assertNull(h.protocol.endReason)
        h.protocol.resume()
        h.runUntil { h.out.finished.isNotEmpty() }
        // Na 2ª parte, no meio do teste.
        h.runUntil { h.protocol.results.size == 1 && h.protocol.step == GuidedOrientationProtocol.Step.TRIAL }
        h.protocol.pause()
        h.protocol.endEarly()
        assertEquals(GuidedOrientationProtocol.Step.FINISHED, h.protocol.step)
        assertEquals(GuidedOrientationProtocol.EndReason.LEFT, h.protocol.endReason)
        assertEquals<GuidedPrompt>(GuidedPrompt.EndedEarly(GuidedOrientationProtocol.EndReason.LEFT), h.out.prompts.last())
        assertNull(h.protocol.pauseReason)
        val r = h.protocol.results.single()
        assertEquals(TestOrientation.PORTRAIT, r.orientation)
        r.results.forEach { assertEquals(20, it.hits) }
        // "Continuar" que chega depois (a voz foi procurada de novo) não reabre.
        h.protocol.resume()
        repeat(90) { h.step() }
        assertEquals(GuidedOrientationProtocol.Step.FINISHED, h.protocol.step)
    }

    @Test
    fun leavingAfterTheLastPartIsAWholeTest() {
        val h = Harness(rotation = 0)
        h.protocol.start()
        h.runUntil { h.out.finished.size == 2 }
        assertEquals(GuidedOrientationProtocol.Step.ORIENTATION_DONE, h.protocol.step)
        h.protocol.pause()
        h.protocol.endEarly()
        assertNull(h.protocol.endReason)
        assertEquals<GuidedPrompt>(GuidedPrompt.Finished, h.out.prompts.last())
        assertEquals(2, h.protocol.results.size)
    }

    @Test
    fun cameraFailureReportedByTheCallerPausesTheWaitToo() {
        val h = Harness(rotation = 90, autoRotate = false)
        h.protocol.start()
        h.runUntil(maxSeconds = 10) { h.protocol.step == GuidedOrientationProtocol.Step.WAIT_ORIENTATION }
        h.protocol.pause(GuidedOrientationProtocol.PauseReason.NO_FRAMES)
        assertEquals(GuidedOrientationProtocol.PauseReason.NO_FRAMES, h.protocol.pauseReason)
        assertEquals<GuidedPrompt>(GuidedPrompt.CameraStopped, h.out.prompts.last())
        repeat(30 * 90) { h.step() }
        assertEquals(GuidedOrientationProtocol.Step.PAUSED, h.protocol.step) // na pausa o limite não corre
        h.protocol.resume()
        assertEquals<GuidedPrompt>(GuidedPrompt.AskOrientation(TestOrientation.PORTRAIT), h.out.prompts.last())
    }
}
