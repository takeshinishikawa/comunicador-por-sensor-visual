package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O modo só vertical com as peças reais: roteiro → disco → leitura do app → trava, com a pessoa e a câmera de [EyeScene]. */
class VerticalOnlyTest {
    private class Room(seed: Long = 2L, config: CalibrationGuide.Config = CalibrationGuide.Config(variant = AppDirectionReading.VARIANT)) :
        CalibrationGuide.Output, PositionGuard.Output {
        val scene = EyeScene(seed, Layout.PORTRAIT)
        val guide = CalibrationGuide(this, config)
        val guard = PositionGuard(this)
        val said = mutableListOf<String>()
        val results = mutableListOf<DirectionCalibration>()
        val resumed = mutableListOf<DirectionCalibration>()
        val seen = mutableSetOf<Direction>()
        var estimator: CalibratedDirectionEstimator? = null
        var speech: (String) -> Long? = { 250L + it.length * 42L }
        var face = true

        /** Lados a que o olho não chega. */
        val lost = mutableSetOf<Direction>()

        /** Tremor lateral, em íris: o olho salta para os lados a cada 0,4 s, sem a pessoa querer. */
        var tremor = 0f

        /** Para onde olha sem ninguém pedir. */
        var resting = Direction.CENTER
        private val rng = Random(seed)
        private var jump = 0f
        private var at = Direction.CENTER
        private var point = scene.lookAt(at)
        private var speaking: Pair<Int, Long?>? = null
        private var guarding = false
        private var wanted: Direction? = null
        private var wantedAt = 0L
        var millis = 5_000L
        val now get() = millis * 1_000_000L
        val waiting get() = guide.ui?.let { it.failed || it.weakSides.isNotEmpty() } ?: false

        private fun speak(id: Int, text: String) {
            said += text
            speaking = id to speech(text)?.let { millis + it }
        }

        override fun say(id: Int, text: String) { guarding = false; speak(id, text) }
        override fun say(id: Int, text: String, attention: Boolean) { guarding = true; speak(id, text) }
        override fun stopVoice() { speaking = null }
        override fun beep(beep: CalibrationGuide.Beep) = Unit
        override fun beep(beep: PositionGuard.Beep) = Unit
        override fun calibrated(calibration: DirectionCalibration) { results += calibration }
        override fun resume(calibration: DirectionCalibration) {
            resumed += calibration
            estimator = AppDirectionReading.estimator(calibration)
        }

        fun step() {
            millis += 33
            speaking?.let { (id, end) ->
                if (end != null && millis >= end) {
                    speaking = null
                    if (guarding) guard.speechEnded(id, true, now) else guide.speechEnded(id, true, now)
                }
            }
            val asked = if (guide.isActive) guide.ui?.step else guard.scene?.look
            if (asked != wanted) {
                wanted = asked
                wantedAt = millis + 400 // o tempo de a pessoa reagir
            }
            val look = if (millis >= wantedAt) (wanted ?: resting).takeIf { it !in lost } ?: Direction.CENTER else at
            if (look != at) {
                at = look
                point = scene.lookAt(at)
            }
            if (millis / 400 != (millis - 33) / 400) jump = tremor * (rng.nextFloat() * 2 - 1)
            val raw = scene.frame(point)
            val f = if (!face) FaceFeatures.noFace(raw.tsNanos) else raw.copy(irisLeftX = raw.irisLeftX + jump, irisRightX = raw.irisRightX + jump)
            if (guide.isActive) {
                guide.onFrame(f, now)
                guide.onTick(now)
            } else {
                guard.onFrame(f, now)
                last = if (guard.suspended) Direction.UNKNOWN else checkNotNull(estimator).update(f).direction
                if (!guard.suspended) seen += last
            }
        }

        private var last = Direction.UNKNOWN

        fun run(forMillis: Long, until: () -> Boolean = { false }): Long {
            val from = millis
            while (millis - from < forMillis && !until()) step()
            return millis - from
        }

        fun calibrate(mode: DirectionMode = DirectionMode.TWO_VERTICAL): Long {
            guide.start(now, mode)
            return run(120_000) { !guide.isActive || waiting }
        }

        /** Como no app: o que saiu do roteiro vai ao disco, volta e passa a valer. */
        fun use(calibration: DirectionCalibration = results.last()) {
            val stored = assertNotNull(DirectionCalibrationCodec.decode(DirectionCalibrationCodec.encode(calibration)))
            assertEquals(calibration, stored)
            estimator = AppDirectionReading.estimator(stored)
            guard.watch(stored)
        }

        fun reads(side: Direction): Direction {
            resting = side
            run(1_200)
            return last
        }
    }

    private val vertical = listOf(Direction.CENTER, Direction.UP, Direction.CENTER, Direction.DOWN, Direction.CENTER)
    private val sideways = setOf(Direction.LEFT, Direction.RIGHT)
    private val three = listOf("Vamos calibrar. Olhe para o meio.", "Olhe para cima.", "Olhe para baixo.", "Pronto.")

    private fun DirectionCalibration.hasHorizontalOff() =
        irisOnly.horizontal.isOff && blendshapes?.horizontal?.isOff != false && horizontalBlendshapes?.isOff != false

    @Test
    fun threePointsAreEnoughToReadUpAndDown() {
        for (seed in 1L..6L) {
            val room = Room(seed)
            val took = room.calibrate()
            assertEquals(three, room.said)
            assertTrue(took < 12_000, "levou $took ms")
            val calibration = room.results.single()
            assertTrue(calibration.hasHorizontalOff() && calibration.blendshapes != null)
            assertEquals(sideways, AppDirectionReading.weakSides(calibration))
            room.use()
            for (side in vertical) assertEquals(side, room.reads(side), "semente $seed")
        }
    }

    /** O tremor chega ao dobro do alcance lateral normal. Com os quatro lados, vira ESQUERDA e DIREITA; só com o vertical, nunca. */
    @Test
    fun aStrongSidewaysTremorNeverBecomesASide() {
        fun seen(mode: DirectionMode): Set<Direction> {
            val room = Room()
            room.calibrate(mode)
            room.use()
            room.tremor = 0.3f
            for (side in vertical + sideways) {
                room.reads(side)
                room.run(10_000)
            }
            return room.seen
        }
        assertTrue(seen(DirectionMode.THREE).containsAll(sideways))
        assertEquals(setOf(Direction.CENTER, Direction.UP, Direction.DOWN), seen(DirectionMode.TWO_VERTICAL))
    }

    @Test
    fun aWeakDownFailsAndCanBeFixedAlone() {
        val room = Room()
        room.lost += Direction.DOWN
        room.calibrate()
        val ui = assertNotNull(room.guide.ui)
        assertTrue(ui.failed)
        assertEquals(setOf(Direction.DOWN), ui.weakSides)
        assertEquals(1, room.said.count { it == "De novo. Olhe para baixo." })
        assertTrue(room.results.isEmpty())

        room.lost.clear()
        val before = room.said.size
        room.guide.redo(Direction.DOWN, room.now)
        room.run(20_000) { !room.guide.isActive }
        assertEquals(listOf("De novo. Olhe para baixo.", "Pronto."), room.said.drop(before))
        assertTrue(CalibrationGuide.isUsable(room.results.single(), DirectionMode.TWO_VERTICAL))
    }

    /** Com quatro lados, estourar um limite refazendo só BAIXO aceita a calibração; aqui, não. */
    @Test
    fun aTimeoutWhileDownIsRedoneFailsToo() {
        for ((mode, accepted) in listOf(DirectionMode.THREE to 1, DirectionMode.TWO_VERTICAL to 0)) {
            for (trouble in listOf<Room.() -> Unit>({ face = false }, { speech = { null } })) {
                val limit = if (mode == DirectionMode.THREE) 23_000L else 15_000L
                val room = Room(config = CalibrationGuide.Config(variant = AppDirectionReading.VARIANT, totalLimitMillis = limit))
                room.lost += Direction.DOWN
                room.guide.start(room.now, mode)
                room.run(60_000) { "De novo. Olhe para baixo." in room.said }
                room.trouble()
                room.run(60_000) { room.waiting }
                assertEquals(accepted == 0, assertNotNull(room.guide.ui).failed, "$mode")
                assertEquals(accepted, room.results.size, "$mode")
            }
        }
    }

    @Test
    fun aWeakUpFailsAndSidesThatNeverMoveDoNotMatter() {
        val room = Room()
        room.lost += Direction.UP
        room.calibrate()
        assertTrue(assertNotNull(room.guide.ui).failed)
        assertEquals(setOf(Direction.UP), room.guide.ui?.weakSides)
        room.lost.clear()
        room.lost += sideways
        room.calibrate()
        assertNull(room.guide.ui)
        assertEquals(1, room.results.size)
    }

    /** Girar e refazer continuam no modo; a execução seguinte segue o que ela pedir, e sem pedir nada são os quatro lados. */
    @Test
    fun rotationAndRedoKeepTheModeAndTheNextStartChoosesItsOwn() {
        val room = Room()
        room.guide.start(room.now, DirectionMode.TWO_VERTICAL)
        room.run(30_000) { "Olhe para baixo." in room.said }
        room.guide.rotated(room.now)
        room.run(60_000) { !room.guide.isActive }
        assertEquals(listOf("O celular girou. Olhe para o meio.") + three.drop(1), room.said.takeLast(4))

        for (side in listOf(Direction.LEFT, Direction.CENTER)) { // um lado que o modo não colhe recomeça, e não quebra
            room.lost += Direction.DOWN
            room.calibrate()
            room.lost.clear()
            room.guide.redo(side, room.now)
            room.run(60_000) { !room.guide.isActive }
            assertEquals(three, room.said.takeLast(4))
        }

        room.said.clear()
        room.guide.start(room.now)
        room.run(60_000) { !room.guide.isActive }
        assertEquals(three.dropLast(1) + listOf("Olhe para a esquerda.", "Olhe para a direita.", "Pronto."), room.said)
        assertEquals(emptySet(), AppDirectionReading.weakSides(room.results.last()))
        room.said.clear()
        room.calibrate()
        assertEquals(three, room.said)
        assertTrue(room.results.last().hasHorizontalOff())
    }

    @Test
    fun whichCalibrationServesWhichMode() {
        val room = Room()
        room.calibrate(DirectionMode.THREE)
        val complete = room.results.last()
        room.calibrate()
        val threePoints = room.results.last()
        for (mode in DirectionMode.entries) {
            val vertical = mode == DirectionMode.TWO_VERTICAL
            assertTrue(CalibrationGuide.isUsable(complete, mode), "$mode")
            assertEquals(vertical, CalibrationGuide.isUsable(threePoints, mode), "$mode")
            assertEquals(vertical, CalibrationGuide.isUsable(complete.verticalOnly(), mode), "$mode")
            assertEquals(!vertical, CalibrationGuide.isUsable(setOf(Direction.DOWN), mode), "$mode")
            assertEquals(vertical, CalibrationGuide.isUsable(sideways, mode), "$mode")
            assertFalse(CalibrationGuide.isUsable(setOf(Direction.UP), mode), "$mode")
            assertFalse(CalibrationGuide.isUsable(threePoints.copy(neutralPose = null), mode), "$mode")
        }
        assertFalse(CalibrationGuide.isUsable(threePoints))
        assertEquals(complete.irisOnly.vertical, complete.verticalOnly().irisOnly.vertical)
        assertEquals(complete.neutralPose, complete.verticalOnly().neutralPose)
    }

    /** O celular sai do lugar: meio → cima → meio devolve o olhar, com o olho tremendo para os lados, e de novo na vez seguinte. */
    @Test
    fun theGazeComesBackWithoutHandsAfterThePhoneMoves() {
        for (seed in 2L..5L) for (converted in listOf(false, true)) for (tremor in listOf(0f, 0.3f)) {
            val case = "semente $seed, convertida $converted, tremor $tremor"
            val room = Room(seed)
            room.calibrate(if (converted) DirectionMode.THREE else DirectionMode.TWO_VERTICAL)
            room.use(room.results.last().let { if (converted) it.verticalOnly() else it })
            room.tremor = tremor
            room.run(1_000)
            for ((i, move) in listOf(Move(headYawDeg = 13.0), Move(headPitchDeg = -11.0), Move(headYawDeg = -13.0)).withIndex()) {
                room.resting = Direction.CENTER
                room.scene.apply(move)
                room.run(2_000) { room.guard.locked }
                assertTrue(room.guard.locked, case)
                room.run(30_000) { room.resumed.size > i }
                assertEquals(i + 1, room.resumed.size, "$case: ${room.said}")
                assertTrue(room.resumed.last().hasHorizontalOff(), case)
                for (side in vertical) assertEquals(side, room.reads(side), "$case, mudança $i")
            }
            assertTrue(room.seen.none { it in sideways }, case)
        }
    }

    /** O centro anda por soma de frações: o arredondamento não pode religar o eixo, senão o acerto seguinte nunca termina. */
    @Test
    fun anAxisStaysOffWhereverTheCenterGoes() {
        val rng = Random(7)
        val pose = NeutralPose(0f, 0f, 45f, 0f, 0f)
        val axis = AxisCalibration(-0.08f, 0.07f, -0.23f, 0.004f)
        var calibration = DirectionCalibration(null, VariantCalibration(AxisCalibration.off(0.0137f), axis), neutralPose = pose)
        repeat(1_000) {
            calibration = calibration.recentered(rng.nextFloat() * 0.3f - 0.15f, rng.nextFloat() * 0.3f - 0.15f, pose)
            assertTrue(calibration.irisOnly.horizontal.isOff)
        }
    }

    /** Desligado não conta; só fraco, mesmo sem movimento nenhum, continua barrando o acerto como antes. */
    @Test
    fun onlyAnAxisTurnedOffOnPurposeIsLeftOutOfTheCenter() {
        fun center(horizontal: AxisCalibration): DirectionCalibration? {
            val calibration = DirectionCalibration(
                null, VariantCalibration(horizontal, AxisCalibration(0f, 0.15f, -0.15f, 0.004f)), neutralOpenness = 0.3f, neutralBlink = 0.05f,
            )
            val reading = CenterReading(calibration, millis = 800, maxSides = 2f)
            var ts = 1_000_000_000L
            while (!reading.update(face(ts, irisX = 0.001f, irisY = 0.02f))) {
                ts += FRAME_NANOS_30FPS
                check(ts < 10_000_000_000L) { "não leu" }
            }
            return reading.result()
        }
        val off = assertNotNull(center(AxisCalibration.off(0f)))
        assertTrue(abs(off.irisOnly.vertical.neutral - 0.02f) < 1e-4f)
        val flat = AxisCalibration(0f, 0f, 0f, neutralMad = 0.004f)
        assertFalse(flat.isOff)
        assertNull(center(flat))
        assertNull(center(AxisCalibration(0f, 0.003f, -0.003f, neutralMad = 0.004f)))
    }

    /** Falhou só pelos lados: o que já foi medido serve para o modo, sem calibrar de novo. Qualquer outra falha não oferece nada. */
    @Test
    fun aCalibrationThatFailedOnlyOnTheSidesIsKeptForTheVerticalMode() {
        for (lost in listOf(setOf(Direction.LEFT), sideways)) {
            val room = Room()
            room.lost += lost
            room.calibrate(DirectionMode.THREE)
            assertEquals(lost, room.guide.ui?.weakSides)
            assertTrue(room.results.isEmpty())
            val kept = assertNotNull(room.guide.verticalOfFailed)
            assertTrue(kept.hasHorizontalOff() && CalibrationGuide.isUsable(kept, DirectionMode.TWO_VERTICAL))
            room.guide.cancel()
            assertNull(room.guide.verticalOfFailed)
            room.use(kept)
            room.reads(Direction.CENTER)
            assertEquals(Direction.UP, room.reads(Direction.UP))
            room.reads(Direction.CENTER)
            assertEquals(Direction.DOWN, room.reads(Direction.DOWN))
        }
        for (lost in listOf(setOf(Direction.UP), setOf(Direction.DOWN), setOf(Direction.LEFT, Direction.DOWN))) {
            val room = Room()
            room.lost += lost
            room.calibrate(DirectionMode.THREE)
            assertNull(room.guide.verticalOfFailed, "$lost")
        }
        val room = Room()
        room.calibrate(DirectionMode.THREE)
        room.guide.fail("Falta permitir a câmera.", room.now)
        assertNull(room.guide.verticalOfFailed, "a coleta era de antes")
    }

    /** Falha sem coleta, com o motivo de quem usa: refazer depois dela é no modo novo, e nada da coleta do modo antigo se aproveita. */
    @Test
    fun redoingAfterAFailureFromOutsideUsesTheModeItWasToldAbout() {
        val room = Room()
        room.calibrate(DirectionMode.THREE)
        room.results.clear()
        room.said.clear()
        room.guide.fail("Falta permitir a câmera.", room.now, DirectionMode.TWO_VERTICAL)
        room.guide.redo(Direction.UP, room.now)
        room.run(60_000) { !room.guide.isActive }
        assertTrue(room.results.single().hasHorizontalOff())
        assertTrue(room.said.none { "esquerda" in it || "direita" in it }, "${room.said}")
    }
}
