package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import io.github.takeshinishikawa.comunicador.gaze.GuidedOrientationProtocol.EndReason
import io.github.takeshinishikawa.comunicador.gaze.GuidedOrientationProtocol.PauseReason
import io.github.takeshinishikawa.comunicador.gaze.GuidedOrientationProtocol.Step
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Teste de movimento (TK-221) no [GuidedOrientationProtocol], com relógio, voz e pessoa falsos. */
class MovementTestProtocolTest {
    private class Harness(
        var rotation: Int = 0,
        /** Duração de cada fala; 1 h = o fim nunca é avisado. */
        val speech: (GuidedPrompt) -> Long = { 800L },
        plan: MovementPlan = MovementPlan(screenLongSideCm = 15.4f),
        seed: Long = 11L,
        /** Quadro da pessoa olhando [Direction], com o último movimento já pedido (`null` = nenhum). */
        val person: (ts: Long, gaze: Direction, move: TestMovement?) -> FaceFeatures = ::steady,
    ) : GuidedOutput {
        val clock = FakeClock()
        val prompts = mutableListOf<GuidedPrompt>()
        val beeps = mutableListOf<GuidedBeep>()
        val finished = mutableListOf<OrientationResult>()
        val protocol = GuidedOrientationProtocol(clock, this, seed, initialRotation = rotation, movement = plan)
        var audible = true
        var cameraOff = false
        var noFace = false

        /** A pessoa obedece aos pedidos de movimento. */
        var moves = true
        var look: (GuidedOrientationProtocol) -> Direction = { it.displayTarget ?: Direction.CENTER }
        private var pendingId: Int? = null
        private var startedAt = 0L

        override fun say(id: Int, prompt: GuidedPrompt) {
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

        override fun orientationFinished(result: OrientationResult) {
            finished += result
        }

        fun rotate(to: Int) {
            rotation = to
            protocol.onRotation(to)
        }

        fun step() {
            clock.advanceNanos(FRAME_NANOS_30FPS)
            pendingId?.let { id ->
                if (clock.nowNanos() - startedAt >= speech(prompts.last()) * 1_000_000L) {
                    pendingId = null
                    protocol.onSpeechDone(id, audible)
                }
            }
            protocol.onTick()
            if (cameraOff) return
            val ts = clock.nowNanos()
            val move = if (moves) prompts.filterIsInstance<GuidedPrompt.Move>().lastOrNull()?.movement else null
            protocol.onFrame(if (noFace) FaceFeatures.noFace(ts) else person(ts, look(protocol), move))
            assertFalse(protocol.collecting && protocol.speaking, "colhendo durante a fala")
        }

        fun seconds(): Double = clock.nowNanos() / 1e9

        fun runUntil(maxSeconds: Int = 900, done: () -> Boolean): Double {
            val from = seconds()
            while (!done() && seconds() - from < maxSeconds) step()
            assertTrue(done(), "não chegou; etapa ${protocol.step}, falas ${prompts.takeLast(5)}")
            return seconds() - from
        }

        fun runToEnd(maxSeconds: Int = 900) = runUntil(maxSeconds) { protocol.step == Step.FINISHED && !protocol.speaking }

        fun runToMoveWait(n: Int = 1) =
            runUntil { protocol.step == Step.MOVE_WAIT && prompts.count { it is GuidedPrompt.Move } == n }
    }

    private fun DirectionAccuracyTrial.VariantResult.line() = "$hits/$planned falso ${falseCenter} já ${alreadyThere}"

    @Test
    fun calibratesOnceMeasuresStillAndAfterEachMovementAndOnlyThenFinishes() {
        val h = Harness()
        h.protocol.start()
        h.runToEnd()
        val script = h.prompts.filter { it !is GuidedPrompt.TrialCue && it !is GuidedPrompt.LookAt && it != GuidedPrompt.ReturnToCenter }
        assertEquals<List<GuidedPrompt>>(
            listOf(
                GuidedPrompt.Preparation, GuidedPrompt.CalibrationIntro, GuidedPrompt.TrialIntro,
                GuidedPrompt.Move(TestMovement.CHIN_DOWN), GuidedPrompt.HoldStill,
                GuidedPrompt.Move(TestMovement.PHONE_ASIDE), GuidedPrompt.HoldStill,
                GuidedPrompt.Move(TestMovement.PHONE_FARTHER), GuidedPrompt.HoldStill, GuidedPrompt.Finished,
            ),
            script,
        )
        assertNull(h.protocol.endReason)
        assertEquals(1f, h.protocol.progress)
        val r = h.protocol.results
        assertEquals(listOf(null) + TestMovement.entries, r.map { assertNotNull(it.movement).movement })
        assertEquals(1, r.map { it.calibration }.distinct().size)
        for (stage in r) {
            assertEquals(
                listOf(SignalVariant.BLENDSHAPES to false, SignalVariant.IRIS_ONLY to false, SignalVariant.BLENDSHAPES to true, SignalVariant.IRIS_ONLY to true),
                stage.results.map { it.variant to it.compensated },
            )
            assertTrue(stage.results.all { it.planned == 12 && it.total == 12 })
            assertTrue(assertNotNull(stage.movement).settled)
            assertEquals(mapOf(Direction.UP to 3, Direction.DOWN to 3, Direction.LEFT to 3, Direction.RIGHT to 3), stage.results[0].totalByDirection)
        }
        // Parada, a pessoa perfeita acerta tudo nas quatro leituras.
        r[0].results.forEach { assertEquals(12, it.hits, it.line()) }
        // A pose de cada etapa é a da etapa, contra o neutro.
        val change = r.map { assertNotNull(assertNotNull(it.movement).poseChange) }
        assertEquals(listOf(0f, -8f, 0f, 0f), change.map { it.headPitch })
        assertEquals(listOf(0f, 0f, 0.18f, 0f), change.map { it.faceX })
        assertEquals(listOf(0f, 0f, 0f, 20f), change.map { it.headZ })
    }

    /** Duração com falas de ~19 caracteres por segundo (voz normal, 1,3×) + 0,3 s para começar; textos do `:lab:f0`. */
    @Test
    fun takesAboutFourMinutesWithNormalSpeech() {
        fun speech(p: GuidedPrompt): Long = 300L + 1_000L * when (p) {
            GuidedPrompt.Preparation -> 138
            GuidedPrompt.CalibrationIntro -> 105
            GuidedPrompt.TrialIntro -> 135
            is GuidedPrompt.Move -> 60
            GuidedPrompt.HoldStill -> 35
            is GuidedPrompt.LookAt -> 22
            GuidedPrompt.Finished -> 50
            else -> 9
        } / 19
        // Olho chega ao alvo 0,35 s depois do bipe e volta 0,35 s depois; movimento leva 2 s.
        for (people in listOf("acerta tudo" to false, "nenhum alvo acertado depois de mover" to true)) {
            var since = 0.0
            var last = Direction.CENTER
            var now = Direction.CENTER
            val h = Harness(speech = ::speech)
            h.look = { p ->
                val want = if (people.second && h.finished.isNotEmpty()) Direction.CENTER else if (p.collecting) p.displayTarget ?: Direction.CENTER else Direction.CENTER
                if (want != last) {
                    last = want
                    since = h.seconds()
                }
                if (h.seconds() - since >= 0.35) now = last
                now
            }
            h.protocol.start()
            val s = h.runToEnd()
            println("MOVIMENTO duração, ${people.first}: ${s.roundToInt()} s")
            assertTrue(s < if (people.second) 285 else 240, "${people.first}: $s s")
        }
    }

    /** Pessoa e câmera do [EyeScene]: a compensação ganha depois de mover e o previsto acompanha o medido. Sanidade. */
    @Test
    fun simulatedPeopleScoreBetterWithCompensationAndPredictedFollowsMeasured() {
        val names = listOf("parado") + TestMovement.entries.map { it.name }
        val offHits = IntArray(4); val onHits = IntArray(4); val offFalse = IntArray(4); val onFalse = IntArray(4); val total = IntArray(4)
        val measured = Array(4) { FloatSeries() }; val predicted = Array(4) { FloatSeries() }
        for (seed in 1L..12L) {
            val scene = EyeScene(seed * 7919L, Layout.PORTRAIT)
            var gaze = Direction.UNKNOWN
            var at = scene.lookAt(Direction.CENTER)
            val h = Harness(seed = seed, person = { _, d, move ->
                if (d != gaze) {
                    gaze = d
                    at = scene.lookAt(d)
                }
                scene.apply(
                    when (move) {
                        null -> Move()
                        TestMovement.CHIN_DOWN -> Move(headPitchDeg = -8.0)
                        TestMovement.PHONE_ASIDE -> Move(phoneRight = 10.0)
                        TestMovement.PHONE_FARTHER -> Move(fartherCm = 20.0)
                    },
                )
                scene.frame(at)
            })
            h.protocol.start()
            h.runToEnd()
            assertEquals(4, h.finished.size)
            h.finished.forEachIndexed { i, r ->
                assertEquals(0, r.discarded, "${names[i]}, pessoa $seed")
                r.results.forEach {
                    if (it.compensated) { onHits[i] += it.hits; onFalse[i] += it.falseCenter } else { offHits[i] += it.hits; offFalse[i] += it.falseCenter }
                    if (!it.compensated) total[i] += it.total
                }
                for (s in assertNotNull(r.movement).centerShift.values) {
                    val vertical = i == 1
                    measured[i].add(if (vertical) s.measuredVertical else s.measuredHorizontal)
                    predicted[i].add(if (vertical) s.predictedVertical else s.predictedHorizontal)
                }
            }
        }
        for (i in names.indices) println(
            "MOVIMENTO ${names[i]}: acerto sem ${offHits[i]} com ${onHits[i]} de ${total[i]}; falso no centro sem ${offFalse[i]} com ${onFalse[i]}; " +
                "centro medido ${measured[i].median()} previsto ${predicted[i].median()}",
        )
        assertTrue(offHits[0] >= total[0] * 95 / 100 && onHits[0] >= total[0] * 95 / 100)
        assertTrue(abs(measured[0].median()) < 0.1f && abs(predicted[0].median()) < 0.1f)
        for (i in 1..2) {
            assertTrue(onHits[i] > offHits[i], names[i])
            assertTrue(onFalse[i] * 2 < offFalse[i], names[i])
            val ratio = predicted[i].median() / measured[i].median()
            assertTrue(ratio in 0.5f..1.5f, "${names[i]}: previsto/medido $ratio")
        }
    }

    /** Neutro deslocado um extremo inteiro: a etapa mede os 12 alvos em vez de descartar, e o deslocado não acerta de graça. */
    @Test
    fun shiftedCenterNeitherDiscardsTargetsNorScoresByItself() {
        // Depois do 1º movimento, tudo é lido um extremo à direita, e a pessoa não olha para lado nenhum.
        val h = Harness(person = { ts, gaze, move ->
            if (move == null) steady(ts, gaze, null) else face(ts, irisX = 0.06f, hBlend = 0.4f)
        })
        h.protocol.start()
        h.runUntil { h.finished.size == 2 }
        val r = h.finished[1]
        assertEquals(0, r.discarded)
        assertFalse(r.stoppedForUnstableCenter)
        for (v in r.results) {
            assertEquals(0, v.hits, v.line())
            assertEquals(12, v.falseCenter, v.line())
            assertEquals(3, v.alreadyThere, v.line())
        }
        val shift = assertNotNull(r.movement).centerShift.getValue(SignalVariant.IRIS_ONLY)
        assertEquals(1f, shift.measuredHorizontal, 0.05f)
        assertEquals(0f, shift.predictedHorizontal, 0.01f) // a pose não mudou: a compensação não previu nada
        // Etapa sem movimento de verdade aparece pelos números.
        assertFalse(r.movement!!.settled)
        assertEquals(0f, r.movement!!.poseChange!!.headPitch)
    }

    @Test
    fun movingEyesDoNotStartATargetAndEndTheStageWithoutHanging() {
        var n = 0
        val h = Harness(person = { ts, gaze, move ->
            if (move != TestMovement.CHIN_DOWN) steady(ts, gaze, move) else steady(ts, if (n++ / 6 % 2 == 0) Direction.LEFT else Direction.RIGHT, move)
        })
        h.protocol.start()
        h.runToEnd()
        assertEquals(4, h.finished.size)
        assertTrue(h.finished[1].stoppedForUnstableCenter)
        assertEquals(3, h.finished[1].discarded)
        assertEquals(12, h.finished[2].results[0].total)
    }

    @Test
    fun waitForTheMovementHasALimitCountedFromTheEndOfTheSpeech() {
        // Fala normal, lenta (12 s, mais que o limite da espera) e que nunca termina (conta como terminada em 30 s).
        for (millis in listOf(800L, 12_000L, 3_600_000L)) {
            val h = Harness(speech = { if (it is GuidedPrompt.Move) millis else 200L })
            h.moves = false
            h.protocol.start()
            h.runUntil { h.protocol.step == Step.MOVE_PROMPT }
            val spoken = h.runUntil(maxSeconds = 40) { h.protocol.step == Step.MOVE_WAIT }
            assertTrue(spoken in 0.0..minOf(millis / 1e3, 30.0) + 0.4, "fala de $millis ms: $spoken s")
            val waited = h.runUntil(maxSeconds = 20) { h.protocol.step == Step.TRIAL_INTRO }
            assertTrue(waited in 9.9..10.2, "fala de $millis ms: $waited s")
            h.runToEnd()
            assertEquals(4, h.finished.size)
            assertTrue(h.finished.drop(1).none { assertNotNull(it.movement).settled })
        }
    }

    @Test
    fun everySpeechWithoutAnEndStillReachesTheSummary() {
        val h = Harness(speech = { 3_600_000L })
        h.protocol.start()
        h.runUntil(maxSeconds = 4_000) { h.protocol.step == Step.FINISHED }
        assertEquals(4, h.finished.size)
    }

    @Test
    fun waitEndsSoonAfterTheMovementStopsAndNotBeforeItStarts() {
        val h = Harness()
        h.moves = false
        h.protocol.start()
        h.runToMoveWait()
        repeat(4 * 30) { h.step() } // 4 s sem se mexer: parado, mas ainda não moveu
        assertEquals(Step.MOVE_WAIT, h.protocol.step)
        h.moves = true
        val s = h.runUntil(maxSeconds = 5) { h.protocol.step == Step.TRIAL_INTRO }
        assertTrue(s in 1.0..1.2, "$s s")
    }

    @Test
    fun lostFaceIsWarnedOnceAndTheTestGoesOn() {
        val h = Harness()
        h.protocol.start()
        h.runToMoveWait()
        h.noFace = true
        val waited = h.runUntil(maxSeconds = 40) { h.protocol.step == Step.TRIAL_INTRO }
        assertTrue(waited in 20.0..22.0, "$waited s")
        assertEquals(1, h.prompts.count { it == GuidedPrompt.NoFace })
        val lost = h.runUntil(maxSeconds = 60) { h.finished.size == 2 }
        println("MOVIMENTO sem rosto: etapa encerrada em ${lost.roundToInt()} s")
        assertTrue(h.finished[1].stoppedForUnstableCenter)
        assertNull(assertNotNull(h.finished[1].movement).poseChange)
        h.noFace = false
        h.runToEnd()
        assertEquals(4, h.finished.size)
        assertEquals(12, h.finished[3].results[0].hits)
    }

    @Test
    fun stoppedCameraPausesInsteadOfHanging() {
        val h = Harness()
        h.protocol.start()
        h.runToMoveWait()
        h.cameraOff = true
        h.runUntil(maxSeconds = 40) { h.protocol.step == Step.PAUSED }
        assertEquals(PauseReason.NO_FRAMES, h.protocol.pauseReason)
        h.cameraOff = false
        h.protocol.resume()
        h.runToEnd()
        assertEquals(4, h.finished.size)
    }

    @Test
    fun rotationAfterAMovementRepeatsTheStageWithTheSameCalibration() {
        for ((start, turned) in listOf(0 to 90, 90 to 270)) {
            val h = Harness(rotation = start)
            h.protocol.start()
            h.runUntil { h.finished.size == 1 && h.protocol.step == Step.TRIAL && h.beeps.last() == GuidedBeep.TARGET }
            h.rotate(turned)
            assertEquals<GuidedPrompt>(GuidedPrompt.MoveInterrupted, h.prompts.last())
            repeat(20 * 30) { h.step() } // na outra rotação nada anda, nem em 270° (também é paisagem)
            assertEquals(Step.WAIT_ORIENTATION, h.protocol.step)
            assertFalse(h.protocol.rotationOk)
            assertEquals(1, h.finished.size)
            h.rotate(start)
            h.runToEnd()
            assertEquals(1, h.prompts.count { it == GuidedPrompt.CalibrationIntro })
            assertEquals(2, h.prompts.count { it == GuidedPrompt.Move(TestMovement.CHIN_DOWN) })
            assertEquals(4, h.finished.size)
            assertEquals(12, h.finished[1].results[0].total)
            assertEquals(1, h.finished[1].interruptions)
            assertEquals(0, h.finished[2].interruptions)
            assertTrue(h.finished.all { it.rotationDegrees == start })
        }
    }

    @Test
    fun rotationNotUndoneEndsWithTheFinishedStages() {
        val h = Harness()
        h.protocol.start()
        h.runToMoveWait(n = 2)
        h.rotate(90)
        val s = h.runToEnd(maxSeconds = 100)
        assertTrue(s < 70, "$s s")
        assertEquals(EndReason.WAIT_LIMIT, h.protocol.endReason)
        assertEquals(2, h.protocol.results.size)
    }

    @Test
    fun rotationBeforeTheFirstMovementRecalibrates() {
        val h = Harness(rotation = 90)
        h.protocol.start()
        h.runUntil { h.protocol.step == Step.TRIAL }
        assertEquals(TestOrientation.LANDSCAPE, h.protocol.orientation)
        h.rotate(270)
        assertEquals<GuidedPrompt>(GuidedPrompt.Interrupted(TestOrientation.LANDSCAPE, flipped = true), h.prompts.last())
        h.runToEnd()
        assertEquals(2, h.prompts.count { it == GuidedPrompt.CalibrationIntro })
        assertTrue(h.finished.size == 4 && h.finished.all { it.rotationDegrees == 270 })
    }

    @Test
    fun rotationDuringAPauseRepeatsTheStageAndPauseRepeatsTheRequest() {
        val h = Harness()
        h.protocol.start()
        h.runToMoveWait()
        h.protocol.pause()
        h.protocol.resume()
        assertEquals<GuidedPrompt>(GuidedPrompt.Move(TestMovement.CHIN_DOWN), h.prompts.last())
        h.protocol.pause()
        h.rotate(90)
        h.protocol.resume()
        h.runUntil(maxSeconds = 5) { h.prompts.last() == GuidedPrompt.MoveInterrupted }
        h.rotate(0)
        h.runToEnd()
        assertEquals(1, h.prompts.count { it == GuidedPrompt.CalibrationIntro })
        assertEquals(4, h.finished.size)
    }

    @Test
    fun leavingOnPauseKeepsTheFinishedStages() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == Step.CALIBRATING }
        h.protocol.pause()
        h.protocol.endEarly()
        assertEquals(Step.PAUSED, h.protocol.step) // nada pronto ainda
        h.protocol.resume()
        h.runUntil { h.finished.size == 2 && h.protocol.step == Step.TRIAL }
        h.protocol.pause()
        h.protocol.endEarly()
        assertEquals(Step.FINISHED, h.protocol.step)
        assertEquals(EndReason.LEFT, h.protocol.endReason)
        assertEquals(2, h.protocol.results.size)
    }

    @Test
    fun movementThatCouldNotBeHeardPausesInsteadOfMeasuring() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == Step.MOVE_PROMPT }
        h.audible = false
        h.runUntil(maxSeconds = 5) { h.protocol.step == Step.PAUSED }
        assertEquals(PauseReason.NO_VOICE, h.protocol.pauseReason)
        h.audible = true
        h.protocol.resume()
        h.runToEnd()
        assertEquals(4, h.finished.size)
    }

    @Test
    fun failedCalibrationEndsTheTest() {
        val h = Harness()
        h.protocol.start()
        h.runUntil { h.protocol.step == Step.CALIBRATING }
        h.noFace = true
        h.runToEnd()
        assertEquals(1, h.finished.size)
        assertTrue(h.finished[0].calibrationFailed)
        assertNull(h.finished[0].movement)
        assertTrue(h.prompts.none { it is GuidedPrompt.Move })
    }

    // --- pontuação ---

    private fun trial() = DirectionAccuracyTrial(3L, scoreBlendshapes = true, config = MovementPlan().trial, scoreCompensated = true)

    /** Quatro leituras com sinais diferentes; [order] diz qual vai em cada posição. */
    private fun score(order: List<Int>): List<DirectionAccuracyTrial.VariantResult> {
        val t = trial()
        var ts = 0L
        var frame = 0
        while (t.phase != DirectionAccuracyTrial.Phase.DONE) {
            ts += FRAME_NANOS_30FPS
            frame++
            if (t.phase == DirectionAccuracyTrial.Phase.CUE) t.beginTargetAfterCue()
            val target = t.currentTarget
            val signals = listOf(
                target ?: Direction.CENTER, // perfeita
                Direction.RIGHT, // presa à direita
                if (target == Direction.UP) Direction.LEFT else target ?: Direction.CENTER, // troca cima por esquerda
                if (target == null && frame % 5 == 0) Direction.DOWN else target ?: Direction.CENTER, // às vezes lê baixo no centro
            )
            val s = order.map { signals[it] }
            t.onFrame(ts, s[0], s[1], centered = true, compensatedBlendshapes = s[2], compensatedIrisOnly = s[3])
        }
        return t.results()
    }

    @Test
    fun noReadingIsFavouredByItsPosition() {
        val base = score(listOf(0, 1, 2, 3))
        assertEquals(listOf(12, 0, 9, 9), base.map { it.hits })
        assertEquals(listOf(0, 12, 0, 12), base.map { it.falseCenter })
        assertEquals(listOf(0, 3, 0, 3), base.map { it.alreadyThere })
        for (order in listOf(listOf(1, 0, 3, 2), listOf(2, 3, 0, 1), listOf(3, 2, 1, 0))) {
            val r = score(order)
            order.forEachIndexed { at, signal ->
                assertEquals(
                    base[signal].copy(variant = r[at].variant, compensated = r[at].compensated), r[at], "$order posição $at",
                )
            }
        }
    }

    private companion object {
        /** Pessoa perfeita: olhos onde se pede, e só a pose muda com o movimento (a leitura dos olhos não). */
        fun steady(ts: Long, gaze: Direction, move: TestMovement?): FaceFeatures {
            val j = if (ts / FRAME_NANOS_30FPS % 2 == 0L) 0.002f else -0.002f
            val f = when (gaze) {
                Direction.UP -> face(ts, irisX = j, irisY = 0.06f, up = 0.5f, down = 0f)
                Direction.DOWN -> face(ts, irisX = j, irisY = -0.06f, up = 0f, down = 0.5f)
                Direction.LEFT -> face(ts, irisX = -0.06f + j, hBlend = -0.4f)
                Direction.RIGHT -> face(ts, irisX = 0.06f + j, hBlend = 0.4f)
                else -> face(ts, irisX = j, hBlend = j)
            }
            return when (move) {
                null -> f
                TestMovement.CHIN_DOWN -> f.copy(headPitch = -8f)
                TestMovement.PHONE_ASIDE -> f.copy(faceX = 0.18f)
                TestMovement.PHONE_FARTHER -> f.copy(headZ = 65f)
            }
        }
    }
}
