package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A trava com as peças reais de `:gaze`: pessoa e câmera de [EyeScene], leitura do app, voz com duração, tempo virtual a 30 fps. */
class PositionGuardTest {
    private class Room(private val seed: Long = 1L, private val layout: Layout = Layout.PORTRAIT, config: PositionGuard.Config = PositionGuard.Config()) : PositionGuard.Output {
        val scene = EyeScene(seed, layout)
        val calibration = scene.calibrate()
        val guard = PositionGuard(this, config)
        var millis = 5_000L
        val now get() = millis * 1_000_000L

        /** Instante e texto. */
        val said = mutableListOf<Pair<Long, String>>()
        val attentions = mutableListOf<Long>()
        val beeps = mutableListOf<Pair<Long, PositionGuard.Beep>>()
        val resumed = mutableListOf<DirectionCalibration>()
        val texts get() = said.map { it.second }

        /** Quanto dura cada fala; `null` = nunca termina. */
        var speech: (String) -> Long? = { 250L + it.length * 42L }
        var audible = true
        var frames = true

        /** Altera o quadro já pronto: rosto que some, olho fechado. */
        var change: (FaceFeatures) -> FaceFeatures = { it }

        /** Para onde a pessoa olha, dado o que a trava pede ([asked], 400 ms depois do pedido): por padrão, obedece. */
        var looks: (Direction?) -> Direction = { it ?: Direction.CENTER }
        private var asked: Direction? = null
        private var heard: Direction? = null
        private var heardAt = 0L
        private var lookingAt = Direction.CENTER
        private var point = scene.lookAt(Direction.CENTER)

        /** O estimador do app e o que ele leu com o olhar valendo. */
        private var estimator = AppDirectionReading.estimator(calibration)
        var direction = Direction.UNKNOWN
        private var speaking: Pair<Int, Long?>? = null

        init {
            guard.watch(calibration)
        }

        override fun say(id: Int, text: String, attention: Boolean) {
            said += millis to text
            if (attention) attentions += millis
            speaking = id to speech(text)?.let { millis + it }
        }

        var cuts = 0
        override fun stopVoice() { speaking = null; cuts++ }
        override fun beep(beep: PositionGuard.Beep) { beeps += millis to beep }
        override fun resume(calibration: DirectionCalibration) {
            assertFalse(guard.suspended)
            resumed += calibration
            estimator = AppDirectionReading.estimator(calibration)
        }

        fun step() {
            millis += 33
            speaking?.let { (id, end) ->
                if (end != null && millis >= end) {
                    speaking = null
                    guard.speechEnded(id, audible, now)
                }
            }
            if (frames) {
                // Chega ao alvo 400 ms depois de a voz começar a pedir; sem pedido, volta sozinha ao meio.
                val wanted = guard.scene?.look
                if (wanted != asked) {
                    asked = wanted
                    heardAt = millis + 400
                }
                if (millis >= heardAt) heard = asked
                val at = looks(heard)
                if (at != lookingAt) {
                    lookingAt = at
                    point = scene.lookAt(at)
                }
                val f = change(scene.frame(point))
                guard.onFrame(f, now)
                direction = if (guard.suspended) Direction.UNKNOWN else estimator.update(f).direction
            }
            guard.onTick(now)
        }

        fun run(forMillis: Long, until: () -> Boolean = { false }): Long {
            val from = millis
            while (millis - from < forMillis && !until()) step()
            return millis - from
        }

        fun move(m: Move) = scene.apply(m)

        /** Move até a mudança medida chegar a [amount] ([Shift]), sem o ruído: cada pessoa e câmera medem de um jeito. */
        fun move(shift: Shift, amount: Float = shift.usual) = move(moveFor(shift, amount))

        fun moveFor(shift: Shift, amount: Float = shift.usual): Move {
            val calm = EyeScene(seed, layout, noise = 0.0)
            val at = calm.lookAt(Direction.CENTER)
            val from = calibration.neutralPose!!
            return generateSequence(0.0) { it + 0.1 }.map(shift.move)
                .first { calm.apply(it); abs(shift.measure(calm.frame(at), from)) >= amount }
        }

        /** Depois do acerto: o que se lê olhando cada lado, 1 s cada. */
        fun reads(at: Direction): Direction {
            looks = { at }
            run(1_000)
            return direction
        }
    }

    private enum class Shift(val usual: Float, val measure: (FaceFeatures, NeutralPose) -> Float, val move: (Double) -> Move) {
        PHONE_RIGHT(12f, PositionChange::sideDegrees, { Move(phoneRight = it) }),
        PHONE_LEFT(12f, PositionChange::sideDegrees, { Move(phoneRight = -it) }),
        PHONE_UP(11f, PositionChange::heightDegrees, { Move(phoneUp = it) }),
        PHONE_DOWN(11f, PositionChange::heightDegrees, { Move(phoneUp = -it) }),
        FARTHER(0.23f, PositionChange::distance, { Move(fartherCm = it) }),
        CLOSER(0.23f, PositionChange::distance, { Move(fartherCm = -it) }),
        HEAD_RIGHT(12f, PositionChange::sideDegrees, { Move(headYawDeg = it) }),
        HEAD_LEFT(12f, PositionChange::sideDegrees, { Move(headYawDeg = -it) }),
        CHIN_DOWN(10f, PositionChange::heightDegrees, { Move(headPitchDeg = -it) }),
    }

    private val far = 32f // graus de lado: além do que um acerto resolve

    @Test
    fun standingStillNeverStopsTheGaze() {
        for (seed in 1L..4L) {
            val room = Room(seed)
            room.run(60_000) { room.guard.suspended }
            assertFalse(room.guard.suspended, "semente $seed")
            assertTrue(room.said.isEmpty())
        }
    }

    @Test
    fun everyMoveStopsTheGazeInAnInstantWithoutAWordAndLocksInASecond() {
        for (move in Shift.entries) {
            val name = move.name
            val room = Room()
            room.run(1_000)
            room.move(move)
            assertTrue(room.run(1_000) { room.guard.suspended } <= 170, name)
            assertFalse(room.guard.locked, name)
            assertNull(room.guard.scene, name)
            assertTrue(room.run(3_000) { room.guard.locked } <= 1_000, name)
            assertTrue(room.said.isEmpty() || room.said.first().first >= 6_990, name)
            assertNotNull(room.guard.scene, name)
        }
    }

    @Test
    fun comingBackBeforeASecondIsSilentAndAfterItUnlocksWithABeep() {
        val quick = Room()
        quick.run(1_000)
        quick.move(Shift.PHONE_RIGHT)
        quick.run(700)
        assertTrue(quick.guard.suspended)
        quick.move(Move())
        assertTrue(quick.run(3_000) { !quick.guard.suspended } in 860..1_100)
        quick.run(5_000)
        assertTrue(quick.said.isEmpty() && quick.beeps.isEmpty())
        assertSame(quick.calibration, quick.resumed.single())

        val late = Room()
        late.run(1_000)
        late.move(Shift.PHONE_RIGHT, far) // longe demais para acertar: só voltando
        late.run(20_000)
        assertTrue(late.guard.locked)
        late.move(Move())
        assertTrue(late.run(3_000) { !late.guard.suspended } in 860..1_100)
        assertSame(late.calibration, late.resumed.single())
        assertEquals(PositionGuard.Beep.BACK, late.beeps.last().second)
        assertEquals(Direction.CENTER, late.reads(Direction.CENTER))
    }

    /** Desloca todo olhar [sides] lados na vertical, sem mexer na posição: a mesma posição, outro centro. */
    private fun Room.crooked(sides: Float) {
        val iris = calibration.irisOnly.vertical
        val by = if (sides > 0) sides * iris.positiveSpan else -sides * iris.negativeSpan
        change = { it.copy(irisLeftY = it.irisLeftY + by, irisRightY = it.irisRightY + by) }
    }

    /** Sai, volta e o meio já é outro: em dúvida até o acerto. O centro novo fica no lugar do antigo, e não ao lado dele. */
    @Test
    fun aCrookedMiddleIsMeasuredAgainAndReplacesTheOldOneInThatPlace() {
        for (sides in listOf(-0.95f, 0.95f)) for (seed in 2L..4L) {
            val case = "$sides $seed"
            val room = Room(seed)
            room.run(1_000)
            room.move(Shift.PHONE_RIGHT, far)
            room.run(2_000)
            room.crooked(sides)
            room.move(Move())
            val took = room.run(30_000) { room.resumed.isNotEmpty() }
            assertTrue(took <= 9_000, "$case: $took ${room.said}")
            assertEquals(listOf("Olhe para o meio.", "Agora para cima.", "Pronto."), room.texts.takeLast(3), case)
            val new = room.resumed.single()
            assertTrue(new !== room.calibration, "$case: olhar para cima a pedido não prova o meio antigo")
            for (at in listOf(Direction.CENTER, Direction.UP, Direction.CENTER)) assertEquals(at, room.reads(at), case)

            // Acerta noutro lugar e volta: aqui vale o centro refeito aqui.
            room.looks = { it ?: Direction.CENTER }
            room.move(Shift.PHONE_RIGHT)
            room.run(20_000) { room.resumed.size == 2 }
            assertTrue(room.guard.calibration !== new, case)
            room.move(Move())
            val said = room.said.size
            room.run(200)
            assertTrue(room.guard.suspended, case)
            assertTrue(room.run(5_000) { !room.guard.suspended } <= 1_300, case)
            assertSame(new, room.guard.calibration, "$case: voltou a valer o centro errado")
            assertEquals(said, room.said.size, case)
        }
    }

    /** Com o centro já provado ali, o mais provável é a TV: o 1º pedido só pede o meio, e trocar o centro exige CIMA e a volta duas vezes. */
    @Test
    fun aProvenCenterIsOnlyReplacedAfterTwoRounds() {
        val room = Room(2L)
        room.run(1_000)
        room.crooked(0.95f)
        room.guard.doubtCenter()
        assertTrue(room.guard.suspended && room.guard.checkingCenter && !room.guard.locked)
        room.run(19_000)
        assertEquals(listOf("Olhe para o meio."), room.texts)
        room.run(20_000) { room.resumed.isNotEmpty() }
        assertEquals(listOf("Olhe para o meio.", "Olhe para o meio.", "Agora para cima.", "Mais uma vez, para cima.", "Pronto."), room.texts)
        for (at in listOf(Direction.CENTER, Direction.UP, Direction.CENTER)) assertEquals(at, room.reads(at))

        // Quem só imita uma vez não troca nada.
        val once = Room(2L)
        once.run(1_000)
        once.crooked(0.95f)
        once.looks = { if (once.texts.lastOrNull() == "Mais uma vez, para cima.") Direction.CENTER else it ?: Direction.CENTER }
        once.guard.doubtCenter()
        once.run(60_000)
        assertTrue("Mais uma vez, para cima." in once.texts && once.resumed.isEmpty(), "${once.said}")
    }

    /** Lugar acertado na borda do que um acerto alcança: dali um pouco para fora, a dúvida ainda se resolve, em vez de emudecer. */
    @Test
    fun aDoubtAtTheEdgeOfTheReachIsStillSolved() {
        val room = Room(2L)
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT, 21f)
        room.run(20_000) { room.resumed.isNotEmpty() }
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT, 32f)
        room.run(300)
        room.crooked(0.95f)
        room.move(Shift.PHONE_RIGHT, 23.5f)
        room.run(1_000)
        assertTrue(room.guard.checkingCenter)
        val before = room.resumed.size
        assertTrue(room.run(30_000) { room.resumed.size > before } <= 12_000, "${room.said}")
        for (at in listOf(Direction.CENTER, Direction.UP, Direction.CENTER)) assertEquals(at, room.reads(at))
    }

    /** Em dúvida e sem atender por uma hora: pedidos espaçados, a oferta de calibrar, e nada de cuidador nem de "saiu do lugar". */
    @Test
    fun theDoubtAsksRarelyAndNeverCallsTheCaregiver() {
        for (paused in listOf(false, true)) {
            val room = Room()
            room.guard.paused = paused
            room.run(1_000)
            room.looks = { Direction.RIGHT }
            room.guard.doubtCenter()
            room.run(39_000)
            assertFalse(room.guard.suggestsCalibration)
            room.run(3_600_000)
            assertTrue(room.guard.suggestsCalibration)
            assertTrue(room.attentions.isEmpty() && room.texts.none { "saiu" in it })
            val asked = room.said.filter { it.second == "Olhe para o meio." }.zipWithNext { a, b -> b.first - a.first }
            assertTrue(asked.drop(2).all { it in if (paused) 300_000..301_000 else 120_000..121_000 }, "$asked")
            assertTrue(asked.first() >= if (paused) 300_000 else 20_000, "$asked")
            assertTrue(room.resumed.isEmpty())
            // Sair do lugar em dúvida é a trava de sempre.
            room.guard.paused = false
            room.move(Shift.PHONE_LEFT, far)
            room.run(20_000)
            assertTrue(room.guard.locked && room.attentions.isNotEmpty())
        }
    }

    /** Travado, o rosto que volta depois de sumir não corta o chamado ao cuidador. */
    @Test
    fun theFaceComingBackDoesNotCutTheCallToTheCaregiver() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT, far)
        room.run(5_000)
        assertTrue(room.guard.locked)
        val calls = room.attentions.size
        room.change = { FaceFeatures.noFace(it.tsNanos) }
        room.run(60_000) { room.attentions.size > calls }
        assertEquals(calls + 1, room.attentions.size)
        val cuts = room.cuts
        room.change = { it }
        room.run(1_000)
        assertEquals(cuts, room.cuts)
    }

    /** Piscar não apaga o que já se olhou no meio; fechar os olhos, sim. */
    @Test
    fun blinksDoNotDelayTheCheckAndShutEyesNeverPassIt() {
        val room = Room()
        room.run(1_000)
        room.looks = { Direction.RIGHT }
        room.guard.doubtCenter()
        room.run(5_000)
        room.looks = { Direction.CENTER }
        room.run(200)
        assertTrue(room.guard.suspended)
        room.change = ::shut
        room.run(150)
        room.change = { it }
        assertTrue(room.run(3_000) { !room.guard.suspended } <= 450)

        val asleep = Room()
        asleep.run(1_000)
        asleep.change = ::shut
        asleep.guard.doubtCenter()
        asleep.run(300_000)
        assertTrue(asleep.guard.suspended && asleep.resumed.isEmpty())
        assertTrue(asleep.said.isEmpty(), "${asleep.said}")
        asleep.looks = { Direction.RIGHT }
        asleep.change = { it }
        assertTrue(asleep.run(5_000) { asleep.said.isNotEmpty() } <= 600)
        // Piscar devagar não adia o pedido para sempre.
        val slow = Room()
        slow.run(1_000)
        slow.looks = { Direction.RIGHT }
        slow.guard.unwatched()
        slow.change = { if (slow.millis % 2_500 < 1_000) shut(it) else it }
        assertTrue(slow.run(20_000) { slow.said.isNotEmpty() } <= 6_000)
    }

    @Test
    fun oneLookAtTheMiddleAndOneUpBringTheGazeBackInTheNewPlace() {
        for (layout in Layout.entries) for (move in Shift.entries) for (seed in 2L..4L) { // a 1 treme demais até sem sair do lugar
            val case = "$layout $move $seed"
            val room = Room(seed, layout)
            room.run(1_000)
            room.move(move)
            val took = room.run(20_000) { room.resumed.isNotEmpty() }
            assertEquals(listOf("O celular saiu do lugar.", "Olhe para o meio.", "Agora para cima.", "Pronto."), room.texts, case)
            assertTrue(took in 5_000..9_000, "$case: $took ms")
            assertTrue(room.attentions.isEmpty(), case)
            val new = room.resumed.single()
            assertSame(new, room.guard.calibration)
            assertNull(new.blendshapes)
            assertEquals(room.calibration.downOpenness, new.downOpenness)
            for (at in listOf(Direction.CENTER, Direction.UP, Direction.CENTER)) assertEquals(at, room.reads(at), case)
            assertFalse(room.guard.suspended, case)
        }
    }

    /** Refazer o centro não inventa outra escala: centro e extremos andam juntos. */
    @Test
    fun onlyTheCenterMoves() {
        val c = Room().calibration
        val pose = NeutralPose(1f, 2f, 40f, 0f, 0f)
        val new = c.recentered(0.2f, -0.3f, pose)
        assertEquals(0.2f, new.irisOnly.horizontal.neutral)
        assertEquals(-0.3f, new.irisOnly.vertical.neutral)
        for ((a, b) in listOf(c.irisOnly.horizontal to new.irisOnly.horizontal, c.irisOnly.vertical to new.irisOnly.vertical)) {
            assertEquals(a.positiveSpan, b.positiveSpan, 1e-5f)
            assertEquals(a.negativeSpan, b.negativeSpan, 1e-5f)
            assertEquals(a.neutralMad, b.neutralMad)
        }
        assertEquals(pose, new.neutralPose)
    }

    /** Fora do lugar a íris de um olho quase fechado pode ser lida em qualquer lado: na dúvida, fechado, e não vira centro. */
    @Test
    fun aHalfShutEyeOrAWanderingOneIsNeverTheMiddle() {
        val c = Room().calibration
        val iris = c.irisOnly
        fun reads(open: Float, blink: Float, vertical: (Int) -> Float): Boolean {
            val reading = CenterReading(c, 800L, 2f)
            return (0..90).any { i ->
                val y = iris.vertical.neutral + vertical(i) * iris.vertical.positiveSpan
                val f = face(i * FRAME_NANOS_30FPS, irisX = iris.horizontal.neutral, irisY = y, open = open, blink = blink)
                reading.update(f)
            }
        }
        for (at in listOf(-1.2f, 0f, 1.2f)) {
            assertTrue(reads(0.3f, 0.05f) { at }, "aberto em $at")
            assertFalse(reads(0.17f, 0.05f) { at }, "pela abertura em $at")
            assertFalse(reads(0.3f, 0.5f) { at }, "pelo eyeBlink em $at")
        }
        assertFalse(reads(0.3f, 0.05f) { it * 0.03f }, "olhar que anda devagar")
        assertFalse(reads(0.3f, 0.05f) { if (it / 15 % 2 == 0) 0f else 1f }, "olhar que salta")
    }

    /** Quem não atende, ou olha para outro lugar, nunca recebe o olhar de volta: seria um centro errado, e o app falaria sozinho. */
    @Test
    fun whoDoesNotFollowIsNeverConfirmed() {
        val people = mapOf<String, Room.() -> Unit>(
            "olha sempre o meio" to { looks = { Direction.CENTER } },
            "olha sempre para o lado" to { looks = { Direction.RIGHT } },
            "olha sempre para cima" to { looks = { Direction.UP } },
            "olha para baixo no meio e depois a tela" to { looks = { if (asksMiddle() && it == Direction.CENTER) Direction.DOWN else Direction.CENTER } },
            "olha para baixo no meio e depois para cima" to { looks = { if (asksMiddle() && it == Direction.CENTER) Direction.DOWN else it ?: Direction.CENTER } },
            "olha para o lado no meio e depois para cima" to { looks = { if (asksMiddle() && it == Direction.CENTER) Direction.LEFT else it ?: Direction.CENTER } },
            "olhos fechados" to { change = ::shut },
            "olhos fechados pela metade" to { change = { shut(it).copy(openLeft = 0.17f, openRight = 0.17f, eyeBlinkLeft = 0.05f, eyeBlinkRight = 0.05f) } },
        )
        for ((name, person) in people) for (seed in 1L..4L) for (move in listOf(Shift.PHONE_RIGHT, Shift.PHONE_DOWN)) {
            val room = Room(seed)
            room.run(1_000)
            room.person()
            room.move(move)
            room.run(120_000)
            assertTrue(room.resumed.isEmpty(), "$name $seed: ${room.texts}")
            assertTrue(room.guard.locked && room.guard.suggestsCalibration, "$name $seed $move: ${room.said}")
            assertEquals(1, room.texts.count { it == "De novo. Olhe para o meio." }, name)
            assertTrue(room.attentions.isNotEmpty(), name)
        }
    }

    /** O pedido em curso é o do meio a medir, e não o da volta. */
    private fun Room.asksMiddle() = texts.lastOrNull()?.endsWith("Olhe para o meio.") == true

    private fun shut(f: FaceFeatures) = f.copy(
        openLeft = 0.03f, openRight = 0.03f, eyeBlinkLeft = 0.9f, eyeBlinkRight = 0.9f, irisLeftY = f.irisLeftY - 0.1f, irisRightY = f.irisRightY - 0.1f,
    )

    @Test
    fun aLateAnswerIsAskedAgainOnceAndWorks() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.looks = { if (it == Direction.UP && room.texts.none { t -> t.startsWith("De novo") }) Direction.CENTER else it ?: Direction.CENTER }
        room.run(40_000) { room.resumed.isNotEmpty() }
        assertEquals(2, room.texts.count { "Olhe para o meio." in it })
        assertEquals("Pronto.", room.texts.last())
        assertTrue(room.attentions.isEmpty())
    }

    @Test
    fun aPersonWhoWaitsLookingUpIsAskedToComeBack() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.looks = { if (room.texts.lastOrNull() == "Agora para cima." || it == Direction.UP) Direction.UP else Direction.CENTER }
        room.run(30_000) { room.resumed.isNotEmpty() }
        assertEquals(listOf("Agora para cima.", "E de volta ao meio.", "Pronto."), room.texts.takeLast(3))
    }

    @Test
    fun tooFarCallsTheCaregiverAndTheGuideLeadsBack() {
        val room = Room()
        room.run(1_000)
        val start = room.moveFor(Shift.PHONE_RIGHT, far).phoneRight
        val end = room.moveFor(Shift.PHONE_RIGHT, 14f).phoneRight
        room.move(Move(phoneRight = start))
        room.run(2_000)
        assertEquals(listOf("O celular saiu do lugar. Ponha na frente do rosto."), room.texts)
        assertEquals(1, room.attentions.size)
        room.run(4_000)
        val scene = assertNotNull(room.guard.scene)
        assertNull(scene.look)
        assertNotNull(scene.mold)
        assertNotNull(scene.outline)
        assertEquals(PhoneSide.LEFT, scene.arrow)
        val still = room.beeps.size
        room.run(3_000)
        assertEquals(still, room.beeps.size, "parado, sem bipe")

        // O cuidador leva o celular de volta, devagar, e larga antes do lugar exato.
        for (i in 0..200) {
            room.move(Move(phoneRight = start + (end - start) * i / 200))
            room.step()
        }
        assertTrue(room.beeps.any { it.second == PositionGuard.Beep.GUIDE })
        assertTrue("Mais para o lado esquerdo de quem olha." in room.texts, "${room.texts}")
        val took = room.run(20_000) { room.resumed.isNotEmpty() }
        assertTrue(took <= 9_000, "$took: ${room.texts}")
        assertEquals("Pronto.", room.texts.last())
    }

    @Test
    fun callsAreSpacedOutAndNeverStopNorPileUp() {
        fun calls(room: Room, millis: Long): List<Long> {
            room.run(1_000)
            room.looks = { Direction.CENTER }
            room.run(millis)
            return room.attentions.zipWithNext { a, b -> b - a }
        }
        for ((name, breakIt) in mapOf<String, Room.() -> Unit>(
            "longe" to { move(Shift.PHONE_RIGHT, far) },
            "perto, sem atender" to { move(Shift.PHONE_RIGHT) },
            "sem rosto" to { move(Shift.PHONE_RIGHT); run(1_300); change = { FaceFeatures.noFace(it.tsNanos) } },
            "câmera parada" to { move(Shift.PHONE_RIGHT); run(1_300); frames = false },
            "posição sem número" to { change = { it.copy(headYaw = Float.NaN) } },
        )) {
            val room = Room()
            room.breakIt()
            val gaps = calls(room, 20 * 60_000L)
            assertTrue(gaps.size in 10..14, "$name $gaps")
            assertTrue(gaps.take(4).all { it in 30_000..48_000 }, "$name $gaps")
            assertTrue(gaps.drop(4).all { it in 120_000..138_000 }, "$name $gaps")
            assertTrue(room.resumed.isEmpty(), name)

            val resting = Room()
            resting.guard.paused = true
            resting.breakIt()
            assertTrue(calls(resting, 20 * 60_000L).all { it in 300_000..318_000 }, name)
        }
    }

    /** Celular torto, com o rosto na borda da imagem, ou suporte que cai: sem ver o rosto direito, trava e chama do mesmo jeito. */
    @Test
    fun aFaceThatFlickersOrVanishesAfterTheMoveStillLocksAndCalls() {
        for (every in listOf(100L, 300L, 600L, 900L)) {
            val room = Room()
            room.run(1_000)
            room.move(Shift.PHONE_RIGHT, far)
            assertTrue(room.run(1_000) { room.guard.suspended } <= 170)
            var lostAt = room.millis
            room.change = { f -> if (room.millis - lostAt >= every) FaceFeatures.noFace(f.tsNanos).also { lostAt = room.millis } else f }
            assertTrue(room.run(5_000) { room.guard.locked } <= 1_100, "pisca a cada $every ms")
            room.run(3_000)
            assertEquals(1, room.attentions.size, "pisca a cada $every ms: ${room.texts}")
        }
        for (after in listOf(150L, 300L, 600L, 900L)) {
            val room = Room()
            room.run(1_000)
            room.move(Shift.PHONE_RIGHT, far)
            room.run(after)
            assertTrue(room.guard.suspended && !room.guard.locked)
            room.change = { FaceFeatures.noFace(it.tsNanos) }
            assertTrue(room.run(5_000) { room.guard.locked } <= 1_100, "some depois de $after ms")
            room.run(3_000)
            assertEquals(1, room.attentions.size, "some depois de $after ms: ${room.texts}")
        }
    }

    /** Onde o molde já encaixa, mas a altura somada passa do que um acerto resolve, a voz e a seta ainda dizem o que falta. */
    @Test
    fun theGuideNeverGoesQuietWhereTheAdjustmentIsRefused() {
        for ((pitch, faceY) in listOf(12.5f to 0.07f, 13f to 0.06f, 13f to 0.07f)) for (sign in listOf(1f, -1f)) {
            val case = "${sign * pitch}° e ${sign * faceY}"
            val room = Room()
            room.run(1_000)
            // O cuidador traz o celular de longe e larga ali.
            var left = 1f
            room.change = { it.copy(headPitch = it.headPitch + sign * pitch, faceY = it.faceY + sign * (faceY + 0.25f * left)) }
            room.run(3_000)
            while (left > 0f) {
                left -= 0.01f
                room.step()
            }
            left = 0f
            val said = room.said.size
            room.run(7_000)
            assertTrue(room.guard.locked, case)
            assertEquals(if (sign > 0) PhoneSide.UP else PhoneSide.DOWN, assertNotNull(room.guard.scene).arrow, case)
            val cue = if (sign > 0) "Um pouco mais para cima." else "Um pouco mais para baixo."
            assertTrue(cue in room.texts.drop(said), "$case ${room.said}")
            assertTrue(room.guard.locked && room.resumed.isEmpty(), case)

            // Obedecendo, chega a um lugar que aceita o acerto.
            room.change = { it.copy(headPitch = it.headPitch + sign * pitch, faceY = it.faceY - sign * 0.02f) }
            assertTrue(room.run(5_000) { room.guard.scene?.look == Direction.CENTER } < 5_000, "$case ${room.texts}")
        }
    }

    /** Em toda posição que o acerto recusa há o que dizer, também se um dia mudarem as folgas do molde ou os limites. */
    @Test
    fun everyPlaceTheAdjustmentRefusesHasACorrection() {
        val from = NeutralPose(0f, 0f, 40f, 0f, 0f)
        val guide = PhoneGuide(GuideTarget.middle(checkNotNull(PhonePose.of(from))))
        for (yaw in -20..20 step 5) for (pitch in -20..20 step 1) for (x in -10..10 step 4) for (y in -10..10 step 1) for (z in listOf(31f, 33f, 40f, 47f, 49f)) {
            val f = face(0L).copy(headYaw = yaw.toFloat(), headPitch = pitch.toFloat(), faceX = x / 100f, faceY = y / 100f, headZ = z)
            guide.update(f)
            if (!PositionChange.isWithin(PositionLimits.RECENTER, f, from)) assertNotNull(PositionGuard.cueTo(f, guide, from), "$yaw $pitch $x $y $z")
        }
    }

    /** Um olhar além de [PositionGuard.Config.maxSides] não é a pessoa atendendo: nem como meio, nem como CIMA. */
    @Test
    fun anImplausibleMiddleOrUpIsRefused() {
        val c = Room().calibration
        for (axis in listOf(c.irisOnly.horizontal, c.irisOnly.vertical)) for (side in listOf(axis.positiveSpan, axis.negativeSpan)) {
            fun center(sides: Float): DirectionCalibration? {
                val reading = CenterReading(c, 800L, 2f)
                val x = c.irisOnly.horizontal.neutral + if (axis === c.irisOnly.horizontal) sides * side else 0f
                val y = c.irisOnly.vertical.neutral + if (axis === c.irisOnly.vertical) sides * side else 0f
                assertTrue((0..90).any { reading.update(face(it * FRAME_NANOS_30FPS, irisX = x, irisY = y, open = 0.3f, blink = 0.05f)) })
                return reading.result()
            }
            assertNotNull(center(1.9f))
            assertNull(center(2.1f))
        }

        for (beyond in listOf(0f, 1.5f)) {
            val room = Room()
            room.run(1_000)
            room.move(Shift.PHONE_RIGHT)
            val more = beyond * c.irisOnly.vertical.positiveSpan
            room.change = { if (room.guard.scene?.look == Direction.UP) it.copy(irisLeftY = it.irisLeftY + more, irisRightY = it.irisRightY + more) else it }
            room.run(60_000)
            assertEquals(beyond == 0f, room.resumed.isNotEmpty(), "CIMA $beyond lado além: ${room.texts}")
        }
    }

    /** Pessoa que não para quieta: o app não vira um falatório. */
    @Test
    fun aRestlessHeadDoesNotTurnIntoEndlessTalk() {
        val room = Room()
        room.run(1_000)
        room.looks = { Direction.LEFT }
        val start = room.millis
        while (room.millis - start < 30 * 60_000L) {
            // 6 a 18° de lado, mudando a cada 4 s: parada o bastante para tentar, longe da calibração.
            room.move(Move(headYawDeg = 6.0 + 4 * ((room.millis / 4_000) % 4)))
            room.step()
        }
        assertTrue(room.resumed.isEmpty())
        val late = room.said.count { it.first > start + 5 * 60_000L }
        assertTrue(late <= 25 * 5, "$late falas em 25 min")
        val beeps = room.beeps.count { it.first > start + 5 * 60_000L && it.second == PositionGuard.Beep.GUIDE }
        assertTrue(beeps <= 13 * 125, "$beeps bipes em 25 min")
    }

    /** Celular balançando sem parar: o bipe e as correções têm um tempo por chamado, e um toque o renova. */
    @Test
    fun theGuideSoundRunsOutUntilTheNextCallOrTouch() {
        val room = Room()
        room.run(1_000)
        val swing = (0..20).map { room.moveFor(Shift.PHONE_RIGHT, 24f + it) }
        fun shake(millis: Long) {
            val from = room.millis
            while (room.millis - from < millis) {
                val i = (room.millis / 66 % 40).toInt()
                room.move(swing[if (i <= 20) i else 40 - i])
                room.step()
            }
        }
        fun beeps(from: Long) = room.beeps.count { it.first >= from }
        shake(29_500) // o 1º chamado sai em 1 s e o 2º, 30 s depois de ele acabar
        assertEquals(1, room.attentions.size)
        assertTrue(room.beeps.any { it.first > room.attentions[0] + 5_000 })
        val spent = room.millis
        shake(3_000)
        assertEquals(0, beeps(spent), "o tempo do bipe acabou")
        room.guard.touched(room.now)
        shake(8_000)
        assertTrue(beeps(spent) > 0, "depois do toque, o guia volta")
    }

    /** Vira para conversar e volta, muitas vezes: destrava sozinho e não anuncia cada virada. */
    @Test
    fun turningAwayAndBackAnnouncesOnlyTheFirstTime() {
        val room = Room()
        room.run(1_000)
        repeat(10) {
            room.move(Move(headYawDeg = 30.0))
            room.run(3_000)
            assertTrue(room.guard.locked)
            room.move(Move())
            room.run(4_000)
            assertFalse(room.guard.suspended)
            assertEquals(Direction.CENTER, room.direction)
        }
        assertEquals(1, room.said.size, "${room.texts}")
        assertEquals(1, room.beeps.size)
        assertTrue(room.resumed.all { it === room.calibration })

        // Mais demorado, sem parar: três avisos e silêncio. E quem fica fora continua sendo atendido.
        repeat(10) {
            room.move(Move(headYawDeg = 30.0))
            room.run(7_000)
            room.move(Move())
            room.run(2_000)
        }
        assertTrue(room.said.size <= 4, "${room.said}")
        room.move(Shift.PHONE_RIGHT, far) // e desta vez saiu mesmo do lugar
        val waited = room.said.size
        assertTrue(room.run(30_000) { room.said.size > waited } <= 9_200, "sem olhar e sem voz")
        room.move(Move())
        room.run(2_000)
        room.looks = { it ?: Direction.CENTER }
        room.move(Shift.PHONE_RIGHT)
        assertTrue(room.run(60_000) { room.guard.calibration !== room.calibration } <= 30_000)
    }

    @Test
    fun bellPaceAndTouchKeepItQuiet() {
        for ((name, quiet) in mapOf<String, PositionGuard.(Boolean) -> Unit>(
            "campainha" to { bellRinging = it }, "Ritmo" to { adjusting = it }, "fala da pessoa" to { personSpeaking = it },
        )) {
            val room = Room()
            room.run(1_000)
            room.guard.quiet(true)
            room.move(Shift.PHONE_RIGHT)
            room.run(60_000)
            assertTrue(room.guard.locked && room.said.isEmpty() && room.beeps.isEmpty(), name)
            room.guard.quiet(false)
            assertTrue(room.run(30_000) { room.resumed.isNotEmpty() } < 9_000, name)

            // No meio do acerto: cala na hora, e recomeça depois sem contar como falha.
            room.move(Shift.PHONE_LEFT)
            room.run(20_000) { room.guard.scene?.look == Direction.UP }
            val before = room.said.size
            room.guard.quiet(true)
            room.run(10_000)
            assertEquals(before, room.said.size, name)
            assertEquals(1, room.resumed.size, name)
            room.guard.quiet(false)
            assertTrue(room.run(30_000) { room.resumed.size == 2 } < 9_000, "$name ${room.texts}")
            assertFalse(room.guard.suggestsCalibration)
        }
        // Avisado, volta sozinho com a campainha soando: destrava calado.
        for (ringing in listOf(true, false)) {
            val back = Room()
            back.run(1_000)
            back.move(Shift.PHONE_RIGHT, far)
            back.run(6_000)
            back.guard.bellRinging = ringing
            back.move(Move())
            back.run(1_000)
            assertFalse(back.guard.suspended)
            assertEquals(if (ringing) 0 else 1, back.beeps.count { it.second == PositionGuard.Beep.BACK })
        }
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT, far)
        val touches = room.millis
        while (room.millis - touches < 20_000) {
            if ((room.millis - touches) % 2_000 < 33) room.guard.touched(room.now)
            room.step()
        }
        assertTrue(room.said.isEmpty())
        room.run(3_500)
        assertEquals(1, room.said.size)
    }

    @Test
    fun aVoiceThatNeverEndsOrIsSlowOrMuteStillGetsThere() {
        val hung = Room()
        hung.speech = { null }
        hung.run(1_000)
        hung.move(Shift.PHONE_RIGHT)
        val hungTook = hung.run(60_000) { hung.resumed.isNotEmpty() }
        assertTrue(hungTook in 15_000..24_000, "$hungTook")

        val slow = Room()
        slow.speech = { 6_000L }
        slow.run(1_000)
        slow.move(Shift.PHONE_RIGHT)
        val slowTook = slow.run(60_000) { slow.resumed.isNotEmpty() }
        assertTrue(slowTook in 20_000..26_000, "$slowTook: ${slow.texts}")

        val mute = Room()
        mute.speech = { 30L }
        mute.audible = false
        mute.run(1_000)
        mute.move(Shift.PHONE_RIGHT)
        val muteTook = mute.run(60_000) { mute.resumed.isNotEmpty() }
        assertTrue(muteTook in 8_000..12_000, "$muteTook: ${mute.texts}")
    }

    /** O olhar durante a fala não conta: a pessoa ainda está ouvindo o pedido. */
    @Test
    fun nothingIsReadWhileTheVoiceSpeaks() {
        val room = Room()
        room.speech = { if ("meio" in it) 5_000L else 500L }
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.run(20_000) { room.said.any { "meio" in it.second } }
        val asked = room.millis
        room.run(20_000) { room.beeps.isNotEmpty() }
        assertTrue(room.millis - asked >= 5_000 + 200 + 800, "${room.millis - asked}")
    }

    @Test
    fun faceOrCameraLostInTheMiddleTriesAgainWithoutBlamingThePerson() {
        for ((name, lose) in mapOf<String, Room.(Boolean) -> Unit>(
            "rosto" to { lost -> change = { if (lost) FaceFeatures.noFace(it.tsNanos) else it } }, "câmera" to { lost -> frames = !lost },
        )) for (look in listOf(Direction.CENTER, Direction.UP)) {
            val room = Room()
            room.run(1_000)
            room.move(Shift.PHONE_RIGHT)
            room.run(20_000) { room.guard.scene?.look == look }
            room.lose(true)
            room.run(10_000)
            assertTrue(room.guard.locked && room.resumed.isEmpty(), "$name $look")
            assertNull(assertNotNull(room.guard.scene).look, "$name $look")
            assertFalse(room.guard.suggestsCalibration, "$name $look")
            room.lose(false)
            val took = room.run(60_000) { room.resumed.isNotEmpty() }
            assertTrue(took <= 12_000, "$name $look $took ${room.texts}")
        }
    }

    @Test
    fun movingAgainDuringTheAdjustmentStartsOver() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.run(20_000) { room.guard.scene?.look == Direction.UP }
        room.move(Shift.PHONE_LEFT)
        room.run(1_000)
        assertNull(assertNotNull(room.guard.scene).look)
        room.run(20_000) { room.resumed.isNotEmpty() }
        assertEquals(1, room.resumed.size)
        for (at in listOf(Direction.CENTER, Direction.UP, Direction.CENTER)) assertEquals(at, room.reads(at))
    }

    @Test
    fun aSecondLockStartsFromTheCalibrationAndBothPlacesAreRemembered() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.run(20_000) { room.resumed.size == 1 }
        val first = room.resumed.last()
        room.run(3_000)

        room.move(Move()) // de volta ao lugar da calibração
        room.run(3_000)
        assertSame(room.calibration, room.guard.calibration)
        assertFalse(room.guard.suspended)
        room.looks = { it ?: Direction.CENTER }
        room.move(Shift.PHONE_RIGHT) // e ao do acerto: sem ritual
        val talked = room.said.size
        room.run(3_000)
        assertSame(first, room.guard.calibration)
        assertEquals(talked, room.said.size)

        room.move(Shift.PHONE_LEFT)
        room.run(20_000) { room.guard.calibration !== first && !room.guard.suspended }
        for (at in listOf(Direction.CENTER, Direction.UP, Direction.CENTER)) assertEquals(at, room.reads(at))
        room.looks = { it ?: Direction.CENTER }
        room.move(Shift.PHONE_RIGHT, far) // o limite do acerto conta da calibração, não do último acerto
        room.run(5_000)
        assertTrue(room.attentions.isNotEmpty())
    }

    @Test
    fun calibratingSilencesTheGuardAndANewCalibrationIsTheNewReference() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.run(20_000) { room.guard.scene?.look == Direction.CENTER }
        room.guard.calibrating = true
        val said = room.said.size
        room.run(20_000)
        assertNull(room.guard.scene)
        assertEquals(said, room.said.size)
        room.guard.calibrating = false // cancelada: continua travado
        assertTrue(room.guard.locked)
        room.guard.watch(room.scene.calibrate())
        room.guard.calibrating = false
        room.run(5_000)
        assertFalse(room.guard.suspended)

        room.guard.watch(null)
        room.move(Move())
        room.run(5_000)
        assertFalse(room.guard.suspended)
        room.guard.watch(room.calibration.copy(neutralPose = null))
        assertTrue(room.guard.suspended && !room.guard.locked)
    }

    @Test
    fun leavingTheAppStopsTheVoiceAndComesBackLocked() {
        val room = Room()
        room.run(1_000)
        room.move(Shift.PHONE_RIGHT)
        room.run(20_000) { room.guard.scene?.look == Direction.UP }
        room.guard.interrupt()
        room.millis += 3_600_000
        assertTrue(room.guard.locked)
        assertTrue(room.run(30_000) { room.resumed.isNotEmpty() } <= 12_000, "${room.texts}")
    }

    /** Parado, com o olhar no meio, a leitura depois do acerto fica perto do zero em todas as pessoas simuladas. */
    @Test
    fun theNewCenterIsWhereThePersonLooks() {
        val errors = (1L..20L).flatMap { seed ->
            listOf(Shift.PHONE_RIGHT, Shift.PHONE_DOWN).mapNotNull { move ->
                val room = Room(seed)
                room.run(1_000)
                room.move(move)
                room.run(30_000) { room.resumed.isNotEmpty() }
                val new = room.resumed.singleOrNull() ?: return@mapNotNull null
                val reading = AppDirectionReading.estimator(new)
                val at = room.scene.lookAt(Direction.CENTER)
                val v = List(60) { room.scene.frame(at).let(reading::update); reading.lastNormalizedVertical }.sorted()[30]
                abs(v)
            }
        }
        assertEquals(40, errors.size)
        assertTrue(errors.max() < 0.4f, "${errors.max()}")
    }
}
