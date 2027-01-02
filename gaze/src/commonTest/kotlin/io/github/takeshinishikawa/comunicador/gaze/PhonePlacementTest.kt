package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhonePlacementTest {
    private val place = PhonePlacement()
    private var now = 1_000_000_000L
    private var lux = Float.NaN

    /** Quadros a 30 fps por [millis]; devolve o que foi dito no caminho, sem repetir. */
    private fun see(millis: Long = 1_500, frame: (Int) -> FaceFeatures): List<Placement> {
        val said = mutableListOf(place.current)
        repeat((millis * 1_000_000L / FRAME_NANOS_30FPS).toInt()) {
            now += FRAME_NANOS_30FPS
            place.onFrame(frame(it), lux, now)
            if (place.current != said.last()) said += place.current
        }
        return said
    }

    private fun at(z: Float = 45f, x: Float = 0f, y: Float = 0f, yaw: Float = 0f, pitch: Float = 0f, roll: Float = 0f) =
        face(now).copy(headZ = z, faceX = x, faceY = y, headYaw = yaw, headPitch = pitch, headRoll = roll)

    private fun after(frame: FaceFeatures, millis: Long = 2_000): Placement {
        see(millis) { frame }
        return place.current
    }

    private val noFace = FaceFeatures.noFace(0L)

    @Test
    fun saysOneThingAtATimeInTheOrderOfTheTable() {
        assertEquals(Placement.WAITING, place.current)
        lux = 10f
        assertEquals(Placement.DARK, after(noFace))
        lux = 300f
        assertEquals(Placement.NO_FACE, after(noFace))
        // Tudo errado ao mesmo tempo; conserta-se um por vez.
        lux = 10f
        assertEquals(Placement.FAR, after(at(z = 70f, x = 0.3f, pitch = 20f)))
        assertEquals(Placement.NEAR, after(at(z = 25f, x = 0.3f, pitch = 20f)))
        assertEquals(Placement.OFF_CENTER, after(at(x = 0.3f, pitch = 20f)))
        assertEquals(Placement.LOW, after(at(pitch = 20f)))
        assertEquals(Placement.DARK, after(at()))
        lux = 300f
        assertEquals(Placement.GOOD, after(at()))
    }

    @Test
    fun everyAngleTheCalibrationComplainsAboutIsSaidInTheSameWords() {
        for (frame in listOf(at(pitch = 16f), at(pitch = -16f), at(yaw = 16f), at(yaw = -16f), at(roll = 16f), at(roll = -16f))) {
            val complaint = assertNotNull(PhoneAdvice.of(frame.headYaw, frame.headPitch, frame.headRoll))
            assertEquals(complaint.text, after(frame).text)
            assertEquals(Placement.GOOD, after(at()))
        }
    }

    /** Meio grau acima do limite e tremendo: a mediana, que é o que a calibração lê, já reclama. */
    @Test
    fun aTremblingAngleJustOverTheLimitIsNeverGood() {
        after(at())
        fun trembling(i: Int) = at(pitch = 15.5f + listOf(-1.5f, 1f, 0.2f, -0.8f, 1.1f)[i % 5])
        see(2_000, ::trembling)
        assertEquals(Placement.LOW, place.current)
        assertEquals(listOf(Placement.LOW), see(10_000, ::trembling))
        // Balançando de longe em longe para dentro do limite, sem nunca ficar meio segundo fora dele.
        after(at())
        see(4_000) { at(pitch = if (it % 15 < 12) 17f else 11f) }
        assertEquals(Placement.LOW, place.current)
    }

    @Test
    fun eachLimitHasSlackToLeave() {
        fun slack(warning: Placement, out: FaceFeatures, border: FaceFeatures, back: FaceFeatures) {
            assertEquals(Placement.GOOD, after(at()))
            assertEquals(Placement.GOOD, after(border), "$warning antes da hora")
            assertEquals(warning, after(out))
            assertEquals(warning, after(border), "$warning saiu cedo")
            assertEquals(Placement.GOOD, after(back), "$warning não saiu")
        }
        slack(Placement.FAR, at(z = 56f), at(z = 53.5f), at(z = 51f))
        slack(Placement.NEAR, at(z = 29f), at(z = 31f), at(z = 33f))
        slack(Placement.OFF_CENTER, at(x = -0.27f), at(x = -0.22f), at(x = -0.19f))
        slack(Placement.OFF_CENTER, at(y = 0.27f), at(y = 0.22f), at(y = 0.19f))
        slack(Placement.LOW, at(pitch = 15.5f), at(pitch = 14f), at(pitch = 12.5f))
        lux = 60f
        assertEquals(Placement.GOOD, after(at()))
        lux = 40f
        assertEquals(Placement.DARK, after(at()))
        lux = 60f
        assertEquals(Placement.DARK, after(at()))
        lux = 75f
        assertEquals(Placement.GOOD, after(at()))
    }

    @Test
    fun doesNotBlinkOnTheBorderNorOnAPassingFrame() {
        after(at())
        // Um limite que oscila nos dois lados, devagar e a cada quadro.
        for (period in listOf(1, 5, 12)) {
            val said = see(20_000) { at(z = if (it / period % 2 == 0) 53f else 57f) }
            assertTrue(said.size <= 2, "período $period: $said")
            after(at())
        }
        assertEquals(listOf(Placement.GOOD), see(300) { noFace })
        assertEquals(listOf(Placement.GOOD), see(3_000) { if (it % 10 == 0) noFace else at() })
    }

    /** Dois defeitos que se revezam não podem deixar "boa" na tela. */
    @Test
    fun twoProblemsTakingTurnsStillTakeTheGoodAway() {
        after(at())
        see(1_000) { if (it % 2 == 0) noFace else at(z = 70f) }
        assertTrue(place.current != Placement.GOOD)
    }

    @Test
    fun theArrowTakesThePhoneToWhereTheFaceIs() {
        val sides = mapOf(at(x = 0.3f) to PhoneSide.RIGHT, at(x = -0.3f) to PhoneSide.LEFT, at(y = 0.3f) to PhoneSide.UP, at(y = -0.3f) to PhoneSide.DOWN)
        for ((frame, side) in sides) {
            assertEquals(Placement.OFF_CENTER, after(frame))
            assertEquals(side, place.arrow)
        }
        after(at(x = 0.3f, y = 0.27f))
        val arrows = mutableSetOf<PhoneSide?>()
        see(2_000) { arrows += place.arrow; if (it / 10 % 2 == 0) at(x = 0.3f, y = 0.32f) else at(x = 0.32f, y = 0.3f) }
        assertEquals(setOf<PhoneSide?>(PhoneSide.RIGHT), arrows)
        after(at())
        assertNull(place.arrow)
    }

    @Test
    fun whatIsNotKnownIsNotSaid() {
        assertEquals(Placement.GOOD, after(at(roll = Float.NaN)))
        assertEquals(Placement.GOOD, after(at())) // luz NaN o tempo todo
        assertEquals(Placement.CROOKED, after(at(roll = 20f)), "o tombo voltou a ser conhecido")
        assertEquals(Placement.NO_FACE, after(at(z = Float.NaN)))
        assertNull(place.outline)
        assertEquals(Placement.NO_FACE, after(at(pitch = Float.NaN)))
        assertEquals(Placement.GOOD, after(at()))
    }

    @Test
    fun withoutFramesItForgetsAndStartsFromWaiting() {
        after(at())
        place.onTick(now + 900_000_000L)
        assertEquals(Placement.GOOD, place.current)
        place.onTick(now + 1_000_000_000L)
        assertEquals(Placement.WAITING, place.current)
        assertNull(place.outline)
        // Sem ninguém chamar o tempo no intervalo, dá no mesmo.
        after(at())
        now += 5_000_000_000L
        assertEquals(listOf(Placement.GOOD, Placement.WAITING), see(200) { at(z = 70f) })
        assertEquals(Placement.FAR, after(at(z = 70f)))
    }

    @Test
    fun theOutlineFollowsTheFaceSmoothly() {
        after(at())
        now += FRAME_NANOS_30FPS
        place.onFrame(at(x = 0.2f), lux, now)
        assertTrue(assertNotNull(place.outline).right in 0.01f..0.1f)
        after(at(x = 0.2f))
        assertEquals(0.2f, assertNotNull(place.outline).right, 0.001f)
        assertTrue(assertNotNull(place.outline).width < PhonePlacement.MOLD.width) // a 45 cm, pouco menor que o molde
    }
}
