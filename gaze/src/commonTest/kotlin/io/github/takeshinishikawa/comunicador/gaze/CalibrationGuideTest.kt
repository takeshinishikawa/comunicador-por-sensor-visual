package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalibrationGuideTest {
    /** Uma pessoa que olha para onde a tela pede, uma voz com duração e uma câmera a 30 fps, em tempo virtual. */
    private class Room(config: CalibrationGuide.Config = CalibrationGuide.Config()) : CalibrationGuide.Output {
        val guide = CalibrationGuide(this, config)
        val said = mutableListOf<String>()
        val beeps = mutableListOf<CalibrationGuide.Beep>()
        val results = mutableListOf<DirectionCalibration>()
        var millis = 5_000L
        val now get() = millis * 1_000_000L

        /** Quanto dura cada fala; `null` = nunca termina. O padrão imita a voz do sistema em 1,6×. */
        var speech: (String) -> Long? = { 250L + it.length * 42L }
        var audible = true
        var frames = true
        var face = true

        /** Como o celular está posto: altera a pose do quadro. */
        var pose: (FaceFeatures) -> FaceFeatures = { it }

        /** Alcance do olhar em cada lado; 0 = a pessoa não chega lá. */
        val reach = mutableMapOf(Direction.UP to 1f, Direction.DOWN to 1f, Direction.LEFT to 1f, Direction.RIGHT to 1f)

        /** O mesmo só na íris, na vertical: 0 = os blendshapes veem o lado e a íris não. */
        val irisReach = mutableMapOf<Direction, Float>()
        val lookedAt = mutableListOf<Direction>()
        private var speaking: Pair<Int, Long?>? = null

        override fun say(id: Int, text: String) {
            said += text
            speaking = id to speech(text)?.let { millis + it }
        }

        override fun stopVoice() { speaking = null }
        override fun beep(beep: CalibrationGuide.Beep) { beeps += beep }
        override fun calibrated(calibration: DirectionCalibration) { results += calibration }

        fun step() {
            millis += 33
            speaking?.let { (id, end) ->
                if (end != null && millis >= end) {
                    speaking = null
                    guide.speechEnded(id, audible, now)
                }
            }
            if (frames) {
                val step = guide.ui?.step
                if (step != null && lookedAt.lastOrNull() != step) lookedAt += step
                guide.onFrame(pose(look(step ?: Direction.CENTER)), now)
            }
            guide.onTick(now)
        }

        // Outra base de tempo, de propósito: o roteiro não pode misturar as duas.
        private fun look(at: Direction): FaceFeatures {
            val ts = now + 777_000_000_000L
            if (!face) return FaceFeatures.noFace(ts)
            val noise = if (millis / 33 % 2 == 0L) 0.002f else -0.002f
            val r = reach[at] ?: 0f
            val iris = irisReach[at] ?: r
            return face(
                ts,
                irisX = noise + when (at) { Direction.LEFT -> -0.15f * r; Direction.RIGHT -> 0.15f * r; else -> 0f },
                irisY = noise + when (at) { Direction.UP -> 0.15f * iris; Direction.DOWN -> -0.15f * iris; else -> 0f },
                up = 0.1f + noise + if (at == Direction.UP) 0.4f * r else 0f,
                down = 0.1f + if (at == Direction.DOWN) 0.4f * r else 0f,
            )
        }

        fun run(forMillis: Long, until: () -> Boolean = { false }): Long {
            val from = millis
            while (millis - from < forMillis && !until()) step()
            return millis - from
        }

        /** Começa e vai até acabar ou esperar uma decisão. */
        fun calibrate(limit: Long = 120_000L): Long {
            guide.start(now)
            return run(limit) { !guide.isActive || waiting }
        }

        val waiting get() = guide.ui?.let { it.failed || it.weakSides.isNotEmpty() } ?: false
    }

    @Test
    fun asksEachTargetByVoiceAndEndsInUnderTwentySeconds() {
        val room = Room()
        val took = room.calibrate()
        assertEquals(
            listOf(
                "Vamos calibrar. Olhe para o meio.", "Olhe para cima.", "Olhe para baixo.", "Olhe para a esquerda.",
                "Olhe para a direita.", "Pronto.",
            ),
            room.said,
        )
        assertEquals(List(4) { CalibrationGuide.Beep.TARGET_DONE } + CalibrationGuide.Beep.FINISHED, room.beeps)
        assertEquals(emptySet(), room.results.single().weakSides())
        assertNull(room.guide.ui)
        assertTrue(took in 12_000..18_000, "levou $took ms")
    }

    /** O conselho sai uma vez, espera um pouco e a calibração segue, com o celular arrumado ou não. */
    @Test
    fun aBadlyPlacedPhoneIsToldOnceAndNeverBlocks() {
        for ((advice, tilt) in mapOf<PhoneAdvice, (FaceFeatures) -> FaceFeatures>(
            PhoneAdvice.LOW to { it.copy(headPitch = 22f) }, PhoneAdvice.HIGH to { it.copy(headPitch = -18f) },
            PhoneAdvice.ASIDE to { it.copy(headYaw = -20f) }, PhoneAdvice.CROOKED to { it.copy(headRoll = 20f) },
        )) {
            val aligned = Room().calibrate()
            val room = Room()
            room.pose = tilt
            val took = room.calibrate()
            assertEquals(1, room.results.size)
            assertEquals(listOf("Vamos calibrar. Olhe para o meio.", advice.text, "Olhe para o meio.", "Olhe para cima."), room.said.take(4))
            assertEquals(1, room.said.count { it == advice.text })
            val extra = took - aligned - (250 + advice.text.length * 42) - (250 + "Olhe para o meio.".length * 42)
            assertTrue(extra in 5_000..5_600, "$advice $extra")
        }
    }

    @Test
    fun straighteningThePhoneShortensTheWaitAndAStuckVoiceDoesNotHoldIt() {
        val room = Room()
        room.pose = { it.copy(headPitch = 22f) }
        room.guide.start(room.now)
        room.run(10_000) { room.said.last() == PhoneAdvice.LOW.text }
        room.run(4_000) // ainda ouvindo ou logo depois
        room.pose = { it.copy(headPitch = 8f) }
        assertTrue(room.run(10_000) { room.said.last() == "Olhe para o meio." } in 1_000..1_200)
        room.run(60_000) { !room.guide.isActive }
        assertEquals(8f, room.results.single().neutralPose?.headPitch)

        val hung = Room()
        hung.pose = { it.copy(headPitch = 22f) }
        hung.speech = { null }
        hung.calibrate()
        assertEquals(1, hung.results.size)

        val turned = Room() // girou: recomeça, sem repetir o conselho
        turned.pose = { it.copy(headPitch = 22f) }
        turned.guide.start(turned.now)
        turned.run(10_000) { turned.said.last() == PhoneAdvice.LOW.text }
        turned.guide.rotated(turned.now)
        turned.run(60_000) { !turned.guide.isActive }
        assertEquals(1, turned.said.count { it == PhoneAdvice.LOW.text })
        assertEquals(1, turned.results.size)
    }

    @Test
    fun withoutTheFacePositionTheMiddleIsRedoneAndThenFailsWithTheReason() {
        val room = Room()
        room.pose = { it.copy(headZ = Float.NaN) }
        room.calibrate()
        assertEquals(2, room.said.count { it == "De novo. Olhe para o meio." })
        assertTrue(assertNotNull(room.guide.ui).message.contains("posição do rosto"))
        assertTrue(room.results.isEmpty())

        room.pose = { it }
        room.calibrate()
        val good = room.results.single()
        assertTrue(CalibrationGuide.isUsable(good))
        assertFalse(CalibrationGuide.isUsable(good.copy(neutralPose = null)))
        assertFalse(CalibrationGuide.isUsable(assertNotNull(DirectionCalibrationCodec.decode(DirectionCalibrationCodec.encode(good.copy(neutralPose = null))))))
    }

    @Test
    fun oneWeakSideIsRedoneAloneOnceAndStillFitsInTwentySeconds() {
        val room = Room()
        room.reach[Direction.LEFT] = 0f
        room.guide.start(room.now)
        val from = room.millis
        room.run(60_000) { "De novo. Olhe para a esquerda." in room.said }
        room.reach[Direction.LEFT] = 1f
        room.run(60_000) { !room.guide.isActive }
        assertEquals(1, room.said.count { it.startsWith("De novo") })
        assertEquals(emptySet(), room.results.single().weakSides())
        assertTrue(room.millis - from <= 20_000, "levou ${room.millis - from} ms")
    }

    @Test
    fun onlyDownWeakIsUsableOffersARedoAndClosesByItself() {
        val room = Room()
        room.reach[Direction.DOWN] = 0f
        room.calibrate()
        val ui = assertNotNull(room.guide.ui)
        assertEquals(setOf(Direction.DOWN), ui.weakSides)
        assertFalse(ui.failed)
        assertEquals(1, room.results.size)
        assertEquals(1, room.said.count { it == "De novo. Olhe para baixo." })

        room.reach[Direction.DOWN] = 1f
        room.guide.redo(Direction.DOWN, room.now)
        room.run(10_000) { !room.guide.isActive }
        assertEquals(emptySet(), room.results.last().weakSides())
        assertEquals(2, room.results.size)

        room.reach[Direction.DOWN] = 0f
        room.calibrate()
        val waited = room.run(60_000) { !room.guide.isActive }
        assertTrue(waited in 11_000..13_000, "$waited")
        assertEquals(3, room.results.size)
    }

    @Test
    fun givingUpWhileOnlyDownIsRedoneKeepsWhatWasAlreadyCollected() {
        val troubles = listOf<Pair<String, Room.() -> Unit>>(
            "rosto sumiu" to { face = false },
            "câmera parou" to { frames = false },
            "roteiro estourou" to { speech = { null } },
        )
        troubles.forEach { (name, trouble) ->
            val limit = if (name == "roteiro estourou") 23_000L else 90_000L
            val room = Room(CalibrationGuide.Config(totalLimitMillis = limit))
            room.reach[Direction.DOWN] = 0f
            room.guide.start(room.now)
            room.run(60_000) { "De novo. Olhe para baixo." in room.said }
            assertTrue(room.results.isEmpty())
            room.trouble()
            room.run(60_000) { room.waiting }
            val ui = assertNotNull(room.guide.ui, name)
            assertFalse(ui.failed, name)
            assertEquals(setOf(Direction.DOWN), ui.weakSides, name)
            assertEquals(setOf(Direction.DOWN), room.results.single().weakSides(), name)
            assertEquals(CalibrationGuide.Beep.FINISHED, room.beeps.last(), name)
        }
    }

    @Test
    fun givingUpWhileAnotherSideIsRedoneOrOnANewRunIsStillAFailure() {
        val room = Room()
        room.reach[Direction.LEFT] = 0f
        room.guide.start(room.now)
        room.run(60_000) { "De novo. Olhe para a esquerda." in room.said }
        room.face = false
        room.run(60_000) { room.waiting }
        assertTrue(assertNotNull(room.guide.ui).failed)
        assertTrue(room.results.isEmpty())

        val again = Room()
        again.reach[Direction.DOWN] = 0f
        again.calibrate()
        again.guide.fail("Falta permitir a câmera.", again.now) // motivo de fora: não é o fim de uma coleta
        assertTrue(assertNotNull(again.guide.ui).failed)
        again.face = false
        again.calibrate()
        assertTrue(assertNotNull(again.guide.ui).failed)
        assertEquals(1, again.results.size)
    }

    @Test
    fun anotherWeakSideIsAFailureThatKeepsNothingAndCanBeFixedAlone() {
        val room = Room()
        room.reach[Direction.RIGHT] = 0f
        room.calibrate()
        val ui = assertNotNull(room.guide.ui)
        assertTrue(ui.failed)
        assertEquals(setOf(Direction.RIGHT), ui.weakSides)
        assertTrue(room.results.isEmpty())

        room.reach[Direction.RIGHT] = 1f
        val prompts = room.said.size
        room.guide.redo(Direction.RIGHT, room.now)
        room.run(10_000) { !room.guide.isActive }
        assertEquals(listOf("De novo. Olhe para a direita.", "Pronto."), room.said.drop(prompts))
        assertEquals(emptySet(), room.results.single().weakSides())
    }

    /** O lado fraco é o da leitura que o app usa: sem ela pedida, segue a principal (blendshapes). */
    @Test
    fun theWeakSideIsDecidedByTheReadingThatWillBeUsed() {
        fun room(side: Direction, variant: SignalVariant?) = Room(CalibrationGuide.Config(variant = variant)).apply {
            irisReach[side] = 0f
            calibrate()
        }
        for (side in listOf(Direction.UP, Direction.DOWN)) {
            val byDefault = room(side, null)
            assertEquals(1, byDefault.results.size)
            assertFalse(byDefault.waiting)
        }
        val up = room(Direction.UP, SignalVariant.IRIS_ONLY)
        assertEquals(1, up.said.count { it == "De novo. Olhe para cima." })
        assertTrue(assertNotNull(up.guide.ui).failed)
        assertEquals(setOf(Direction.UP), up.guide.ui?.weakSides)
        assertTrue(up.results.isEmpty())

        val down = room(Direction.DOWN, SignalVariant.IRIS_ONLY)
        assertEquals(setOf(Direction.DOWN), down.guide.ui?.weakSides)
        assertFalse(assertNotNull(down.guide.ui).failed)
        assertEquals(setOf(Direction.DOWN), AppDirectionReading.weakSides(down.results.single()))
    }

    @Test
    fun onlyNoWeakSideOrJustDownIsUsable() {
        assertTrue(CalibrationGuide.isUsable(emptySet()) && CalibrationGuide.isUsable(setOf(Direction.DOWN)))
        for (side in listOf(Direction.UP, Direction.LEFT, Direction.RIGHT)) {
            assertFalse(CalibrationGuide.isUsable(setOf(side)) || CalibrationGuide.isUsable(setOf(side, Direction.DOWN)))
        }
    }

    @Test
    fun threeWeakSidesFailAtOnceAndTheFailureClosesByItself() {
        val room = Room()
        listOf(Direction.UP, Direction.LEFT, Direction.RIGHT).forEach { room.reach[it] = 0f }
        assertTrue(room.calibrate() < 18_000)
        assertTrue(assertNotNull(room.guide.ui).failed)
        assertTrue(room.said.none { it.startsWith("De novo") })
        assertTrue(room.run(60_000) { !room.guide.isActive } in 29_000..31_000)
        assertNull(room.guide.ui)
    }

    @Test
    fun withoutAnyVoiceTheTextStaysLongEnoughToRead() {
        val room = Room()
        room.audible = false
        room.speech = { 400L }
        val took = room.calibrate()
        assertEquals(1, room.results.size)
        assertTrue(took in 17_000..22_000, "levou $took ms")
    }

    @Test
    fun slowSpeechIsWaitedForAndSpeechThatNeverEndsIsNot() {
        val slow = Room()
        slow.speech = { 6_000L }
        val slowTook = slow.calibrate()
        assertEquals(1, slow.results.size)
        assertTrue(slowTook >= 5 * 6_000 + 8_000, "colheu durante a fala: $slowTook ms")

        val hung = Room()
        hung.speech = { null }
        val hungTook = hung.calibrate()
        assertEquals(1, hung.results.size)
        assertTrue(hungTook in 28_000..34_000, "levou $hungTook ms")
    }

    @Test
    fun nothingIsCollectedWhileTheVoiceSpeaks() {
        // Durante a fala a pessoa ainda olha para outro lugar: se algum quadro entrasse, o lado sairia torto.
        val room = Room()
        room.speech = { 3_000L }
        room.guide.start(room.now)
        room.run(3_100)
        assertEquals(0, room.beeps.size)
        val collecting = room.run(10_000) { room.beeps.isNotEmpty() }
        assertTrue(collecting in 2_000..2_300, "$collecting") // 200 ms de folga + 2 s do centro
    }

    @Test
    fun missingFaceIsAskedForAndThenFails() {
        val room = Room()
        room.face = false
        val took = room.calibrate()
        assertTrue(took < 20_000, "$took")
        assertTrue(assertNotNull(room.guide.ui).message.contains("rosto"))
        assertTrue(room.results.isEmpty())

        val back = Room()
        back.face = false
        back.guide.start(back.now)
        back.run(6_000)
        assertEquals("Não vejo seu rosto. Fique de frente para a câmera.", back.said.last())
        back.face = true
        back.run(30_000) { !back.guide.isActive }
        assertEquals(1, back.results.size)
        assertEquals("Olhe para o meio.", back.said[2]) // pede de novo antes de colher
    }

    @Test
    fun framesThatStopRestartTheTargetOrFail() {
        val room = Room()
        room.guide.start(room.now)
        room.run(30_000) { room.beeps.size == 1 }
        room.run(2_200) // no meio do alvo de cima
        room.frames = false
        room.run(1_400)
        room.frames = true
        assertTrue(room.run(30_000) { room.beeps.size == 2 } >= 1_500) // o alvo inteiro de novo, não o resto dele
        room.run(30_000) { !room.guide.isActive }
        assertEquals(emptySet(), room.results.single().weakSides())

        val dead = Room()
        dead.guide.start(dead.now)
        dead.run(3_000)
        dead.frames = false
        assertTrue(dead.run(60_000) { dead.waiting } < 20_000)
        assertTrue(assertNotNull(dead.guide.ui).message.contains("imagem"))
    }

    @Test
    fun theWholeScriptHasALimitEvenWhileItAdvances() {
        val room = Room(CalibrationGuide.Config(totalLimitMillis = 8_000))
        assertTrue(room.calibrate() in 7_900..8_100)
        assertTrue(assertNotNull(room.guide.ui).failed)
    }

    @Test
    fun turningThePhoneStartsOverAndClosesAPendingDecision() {
        val room = Room()
        room.guide.start(room.now)
        room.run(30_000) { room.beeps.size == 3 }
        room.guide.rotated(room.now)
        assertEquals("O celular girou. Olhe para o meio.", room.said.last())
        room.run(30_000) { !room.guide.isActive }
        assertEquals(1, room.results.size)
        assertEquals(3 + 5, room.beeps.size)

        room.reach[Direction.RIGHT] = 0f
        room.calibrate()
        room.guide.rotated(room.now)
        assertFalse(room.guide.isActive)
        room.guide.rotated(room.now)
        assertFalse(room.guide.isActive) // parado, girar não começa nada
    }

    @Test
    fun cancelStopsEverythingAndALateSpeechEndIsIgnored() {
        val room = Room()
        room.guide.start(room.now)
        room.run(200)
        room.guide.cancel()
        assertNull(room.guide.ui)
        room.guide.speechEnded(1, true, room.now)
        room.run(5_000)
        assertFalse(room.guide.isActive)
        assertTrue(room.results.isEmpty() && room.beeps.isEmpty())

        room.speech = { null }
        room.guide.start(room.now)
        room.guide.speechEnded(1, true, room.now) // da fala cancelada
        room.run(5_000)
        assertTrue(room.beeps.isEmpty())
    }

    @Test
    fun codecRoundTripKeepsEveryNumberAndOnlyAggregates() {
        val room = Room()
        room.calibrate()
        val withPose = room.results.single()
        val blendAxis = AxisCalibration(0.1f, 0.6f, -0.4f, 0.01f)
        val cases = listOf(
            withPose,
            withPose.copy(neutralPose = null),
            withPose.copy(blendshapes = null, horizontalBlendshapes = null, neutralBlink = Float.NaN, downBlink = Float.NaN),
            withPose.copy(
                blendshapes = VariantCalibration(blendAxis, assertNotNull(withPose.blendshapes).vertical, HorizontalSource.BLENDSHAPES),
                horizontalBlendshapes = blendAxis,
            ),
        )
        cases.forEach { c ->
            val stored = DirectionCalibrationCodec.encode(c)
            assertEquals(26, stored.values.size)
            assertEquals(c, DirectionCalibrationCodec.decode(stored))
        }
    }

    /** O que já está gravado nos aparelhos: se este teste mudar, [DirectionCalibrationCodec.SCHEMA] tem de subir. */
    @Test
    fun codecOrderIsTheOneAlreadyOnDisk() {
        val horizontal = AxisCalibration(1f, 2f, 3f, 4f)
        val blendVertical = AxisCalibration(9f, 10f, 11f, 12f)
        val calibration = DirectionCalibration(
            blendshapes = VariantCalibration(horizontal, blendVertical),
            irisOnly = VariantCalibration(horizontal, AxisCalibration(5f, 6f, 7f, 8f)),
            neutralOpenness = 18f,
            neutralBlink = 19f,
            downOpenness = 20f,
            downBlink = 21f,
            horizontalBlendshapes = AxisCalibration(13f, 14f, 15f, 16f),
            neutralPose = NeutralPose(headYaw = 22f, headPitch = 23f, headZ = 24f, faceX = 25f, faceY = 26f),
        )
        val onDisk = StoredCalibration(1, List(26) { i -> if (i == 16) 0f else i + 1f })
        assertEquals(onDisk, DirectionCalibrationCodec.encode(calibration))
        assertEquals(calibration, DirectionCalibrationCodec.decode(onDisk))
        val byBlendshapes = DirectionCalibrationCodec.decode(onDisk.copy(values = onDisk.values.toMutableList().also { it[16] = 1f }))
        assertEquals(HorizontalSource.BLENDSHAPES, byBlendshapes?.blendshapes?.horizontalSource)
    }

    @Test
    fun codecRefusesWhatItCannotTrust() {
        val room = Room()
        room.calibrate()
        val good = DirectionCalibrationCodec.encode(room.results.single())
        assertNull(DirectionCalibrationCodec.decode(good.copy(schema = 2)))
        assertNull(DirectionCalibrationCodec.decode(StoredCalibration(1, good.values.dropLast(1))))
        assertNull(DirectionCalibrationCodec.decode(good.copy(values = listOf(Float.NaN) + good.values.drop(1))))
        val lostAxis = good.values.toMutableList().also { it[12] = Float.NaN; it[16] = 1f }
        assertNull(DirectionCalibrationCodec.decode(good.copy(values = lostAxis)))
    }
}
