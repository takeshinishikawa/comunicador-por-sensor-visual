package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Celular no espaço e cabeça parada, sem nenhuma conta do guia: a câmera (7,4 cm acima do centro) vê os olhos em perspectiva e
 * o ângulo da cabeça é a frente do rosto escrita nos eixos da câmera. cm e graus; [right]/[up] de quem olha, [away] = afastado
 * do rosto; [yaw] > 0 vira a tela para a esquerda de quem olha, [pitch] > 0 para baixo (os eixos de [Vec.turned]).
 */
private data class Phone(
    val right: Double = 0.0,
    val up: Double = 0.0,
    val away: Double = 0.0,
    val yaw: Double = 0.0,
    val pitch: Double = 0.0,
    val roll: Double = 0.0,
) {
    fun see(eyes: Vec = EYES, ts: Long = 0L): FaceFeatures {
        val a = yaw / 180 * PI
        val b = pitch / 180 * PI
        val r = roll / 180 * PI
        fun inCamera(v: Vec) = v.unturned(a, b).let { Vec(it.x * cos(r) - it.y * sin(r), it.x * sin(r) + it.y * cos(r), it.z) }
        val camera = Vec(right, up, -away) + Vec(0.0, 7.4, 0.0).turned(a, b)
        val at = inCamera(eyes - camera)
        val front = inCamera(Vec(0.0, 0.0, -1.0)) // o rosto olha para o lado do celular
        val focal = 0.5 / tan(31.5 / 180 * PI)
        return face(ts).copy(
            faceX = (focal * at.x / at.z).toFloat(), faceY = (focal * at.y / at.z).toFloat(), headZ = at.z.toFloat(),
            headYaw = (atan2(front.x, -front.z) * 180 / PI).toFloat(), headPitch = (asin(front.y) * 180 / PI).toFloat(),
            headRoll = roll.toFloat(),
        )
    }

    fun pose(eyes: Vec = EYES): PhonePose = assertNotNull(PhonePose.of(see(eyes)))

    /** Faz por um quadro o que o guia mandou; "não gire" = volta para a inclinação de [home]. */
    fun obey(cue: PhoneCue, home: Phone): Phone = when (cue) {
        PhoneCue.RIGHT -> copy(right = right + STEP)
        PhoneCue.LEFT -> copy(right = right - STEP)
        PhoneCue.UP -> copy(up = up + STEP)
        PhoneCue.DOWN -> copy(up = up - STEP)
        PhoneCue.CLOSER -> copy(away = away - STEP)
        PhoneCue.FARTHER -> copy(away = away + STEP)
        PhoneCue.DO_NOT_TURN -> copy(
            yaw = yaw + (home.yaw - yaw).coerceIn(-1.0, 1.0), pitch = pitch + (home.pitch - pitch).coerceIn(-1.0, 1.0),
            roll = roll + (home.roll - roll).coerceIn(-1.0, 1.0),
        )
    }

    companion object {
        const val STEP = 0.3
        val EYES = Vec(0.0, 3.0, 40.0)
    }
}

class PhoneGuideTest {
    private val home = Phone()

    private fun read(target: GuideTarget, f: FaceFeatures) = PhoneGuide(target).also { it.update(f) }
    private fun read(target: GuideTarget, phone: Phone) = read(target, phone.see())
    private fun near(expected: Double, actual: Float, tolerance: Double) =
        assertTrue(abs(expected - actual) <= tolerance, "esperado $expected, veio $actual")

    private fun follow(target: GuideTarget, from: Phone, home: Phone, eyes: Vec = Phone.EYES): Phone {
        var phone = from
        val guide = PhoneGuide(target)
        repeat(400) {
            guide.update(phone.see(eyes))
            if (guide.fits) return phone
            phone = phone.obey(assertNotNull(guide.cue), home)
        }
        throw AssertionError("não chegou: de $from parou em $phone com ${guide.cue}")
    }

    @Test
    fun theRigSeesTheFaceGoAgainstThePhone() {
        val still = home.see()
        assertTrue(home.copy(right = 5.0).see().faceX < still.faceX - 0.05f)
        assertTrue(home.copy(up = 5.0).see().faceY < still.faceY - 0.05f)
        assertTrue(home.copy(away = 5.0).see().headZ > still.headZ + 4.9f)
        // Girar em vez de levar para a direita ou para cima: o rosto anda igual, e o ângulo da cabeça sobe junto.
        home.copy(yaw = -10.0).see().let { assertTrue(it.faceX < still.faceX - 0.1f && it.headYaw > still.headYaw + 9f) }
        home.copy(pitch = -10.0).see().let { assertTrue(it.faceY < still.faceY - 0.1f && it.headPitch > still.headPitch + 9f) }
    }

    @Test
    fun theCueSaysWhereThePhoneGoesOnTheFourSides() {
        val middle = home.pose()
        // De volta ao meio, de cada lado.
        val cues = mapOf(
            home.copy(right = -7.0) to PhoneCue.RIGHT, home.copy(right = 7.0) to PhoneCue.LEFT,
            home.copy(up = -7.0) to PhoneCue.UP, home.copy(up = 7.0) to PhoneCue.DOWN,
        )
        for ((phone, cue) in cues) assertEquals(cue, read(GuideTarget.middle(middle), phone).cue)
        assertEquals(PhoneCue.RIGHT, read(GuideTarget.stand(middle), home).cue)
        assertEquals(PhoneCue.LEFT, read(GuideTarget.stand(middle), home.copy(right = 16.0)).cue) // passou do lugar: volta
        // A maior falta é em relação à folga: no meio, de folgas iguais, manda o eixo que falta mais.
        assertEquals(PhoneCue.UP, read(GuideTarget.middle(middle), home.copy(right = 5.0, up = -6.0)).cue)
        assertEquals(PhoneCue.LEFT, read(GuideTarget.middle(middle), home.copy(right = 6.0, up = -5.0)).cue)
    }

    @Test
    fun followingTheCueArrivesFromAnywhere() {
        val starts = listOf(
            Phone(), Phone(right = -14.0, up = 9.0), Phone(right = 14.0, up = -12.0, away = 12.0), Phone(away = -12.0, yaw = 20.0),
            Phone(right = 6.0, yaw = -18.0, pitch = 14.0), Phone(up = 12.0, pitch = -20.0, roll = 25.0),
        )
        val faces = listOf(Phone.EYES, Vec(-5.0, 8.0, 38.0), Vec(5.0, -1.0, 46.0)) // calibração fora do centro
        for (eyes in faces) {
            val calibration = home.pose(eyes).copy(headRoll = Float.NaN)
            for (from in starts) {
                // De volta ao meio com a inclinação que a mão der, e de lá para o lado.
                val middle = follow(GuideTarget.middle(calibration), from, Phone(yaw = 7.0, pitch = -8.0, roll = 5.0), eyes)
                for (start in listOf(from, middle)) {
                    val stand = follow(GuideTarget.stand(calibration), start, home, eyes).right
                    assertTrue(stand in 3.0..17.0, "$start: $stand") // 11 cm a 40 cm; até 6° de giro aceito tiram ~4
                }
            }
        }
    }

    @Test
    fun turningInPlaceNeverFitsAndSaysDoNotTurn() {
        for (hand in listOf(home, Phone(right = 2.0, up = 3.0, yaw = 5.0, pitch = -4.0), Phone(yaw = -7.0, pitch = 6.0, roll = 4.0))) {
            val target = GuideTarget.stand(hand.pose())
            var passed = false
            for (step in 0..60) {
                val phone = hand.copy(yaw = hand.yaw - step * 0.5)
                val g = read(target, phone)
                assertFalse(g.fits, "girar no lugar encaixou: $phone")
                val f = phone.see()
                if (abs(f.faceX - target.faceX) <= target.fit.faceX && abs(f.faceY - target.faceY) <= target.fit.faceY) {
                    passed = true
                    assertTrue(g.turned && g.error > 1f, "$phone")
                    assertEquals(PhoneCue.DO_NOT_TURN, g.cue)
                    assertFalse(g.holds, "$phone")
                }
            }
            assertTrue(passed, "o rosto não passou pelo molde ao girar")
        }
    }

    /** Girar no sentido de quem gira em vez de deslizar: até 6°; no outro e na altura, 12°. No meio, 15° em qualquer um. */
    @Test
    fun turningWithTheMovementIsAcceptedUpToTwelveDegrees() {
        val middle = home.pose()
        val target = GuideTarget.stand(middle)
        fun at(yaw: Float, pitch: Float = 0f) = read(
            target,
            face(0L).copy(
                faceX = target.faceX, faceY = target.faceY, headZ = target.distanceCm, headYaw = middle.headYaw + yaw, headPitch = middle.headPitch + pitch,
            ),
        )
        assertTrue(at(-11.9f).fits)
        assertTrue(at(-12.1f).turned)
        assertTrue(at(5.9f).fits)
        assertTrue(at(6.1f).turned)
        assertFalse(at(6.1f).fits)
        for (s in listOf(-1, 1)) {
            assertFalse(at(0f, s * 11.9f).turned)
            assertTrue(at(0f, s * 12.1f).turned)
            val m = home.see()
            assertTrue(read(GuideTarget.middle(middle), m.copy(headYaw = m.headYaw + s * 14.9f)).fits)
            assertEquals(PhoneCue.DO_NOT_TURN, read(GuideTarget.middle(middle), m.copy(headPitch = m.headPitch + s * 15.1f)).cue)
        }
    }

    @Test
    fun turnComesBeforeAnyOtherCue() {
        val g = read(GuideTarget.stand(home.pose()), Phone(right = -20.0, away = 20.0, yaw = -13.0))
        assertEquals(PhoneCue.DO_NOT_TURN, g.cue)
    }

    @Test
    fun rollCountsOnlyWhenTheTargetKnowsIt() {
        val tilted = home.see().copy(headRoll = 13f)
        assertEquals(PhoneCue.DO_NOT_TURN, read(GuideTarget.middle(home.pose()), tilted).cue)
        val saved = home.see().let { NeutralPose(it.headYaw, it.headPitch, it.headZ, it.faceX, it.faceY) }
        val calibration = assertNotNull(PhonePose.of(saved))
        assertTrue(read(GuideTarget.middle(calibration), tilted).fits)
        assertTrue(read(GuideTarget.middle(calibration), tilted.copy(headRoll = Float.NaN)).fits)
        assertFalse(read(GuideTarget.middle(home.pose()), tilted.copy(headRoll = Float.NaN)).seesFace)
        assertNull(PhonePose.of(saved.copy(headZ = Float.NaN)))
        assertNull(PhonePose.of(null as NeutralPose?))
    }

    @Test
    fun distanceSaysCloserOrFarther() {
        val middle = GuideTarget.middle(home.pose())
        assertEquals(PhoneCue.CLOSER, read(middle, home.copy(away = 14.0)).cue)
        assertEquals(PhoneCue.FARTHER, read(middle, home.copy(away = -12.0)).cue)
        assertTrue(read(middle, home.copy(away = 7.6)).fits) // 19%
        assertFalse(read(middle, home.copy(away = 8.4)).fits) // 21%
    }

    @Test
    fun withoutFaceNothingFitsAndThereIsNoCue() {
        val good = home.see()
        val guide = PhoneGuide(GuideTarget.middle(home.pose()))
        val bad = listOf(
            FaceFeatures.noFace(0L), good.copy(facePresent = false), good.copy(headYaw = Float.NaN), good.copy(headPitch = Float.NaN),
            good.copy(headZ = Float.NaN), good.copy(headZ = 0f), good.copy(faceX = Float.NaN), good.copy(faceY = Float.POSITIVE_INFINITY),
        )
        for (f in bad) {
            guide.update(good)
            assertTrue(guide.fits && guide.holds && guide.seesFace)
            guide.update(f)
            assertFalse(guide.fits || guide.holds || guide.seesFace, "$f")
            guide.update(good.copy(headYaw = good.headYaw + 20f))
            assertTrue(guide.turned && guide.cue != null)
            guide.update(f)
            assertFalse(guide.fits || guide.holds || guide.seesFace || guide.turned, "$f")
            assertNull(guide.cue)
            assertTrue(guide.outlineX.isNaN() && guide.outlineY.isNaN() && guide.outlineDistanceCm.isNaN())
            assertNull(PhonePose.of(f))
        }
        guide.update(good)
        assertEquals(good.faceX, guide.outlineX) // recomeça onde o rosto está, sem arrastar o que havia antes
    }

    @Test
    fun measuringToleratesMoreThanArriving() {
        val middle = home.pose()
        val limits = mapOf( // folga da medida por eixo: lado, altura, distância
            GuideTarget.middle(middle) to Triple(0.10f, 0.10f, 0.25f), GuideTarget.stand(middle) to Triple(0.09f, 0.15f, 0.25f),
        )
        for ((target, limit) in limits) {
            val there = home.see().copy(faceX = target.faceX, faceY = target.faceY, headZ = target.distanceCm)
            fun off(k: Float) = listOf(
                there.copy(faceX = there.faceX + k * limit.first), there.copy(faceY = there.faceY - k * limit.second),
                there.copy(headZ = there.headZ * (1 + k * limit.third)),
            )
            for (f in off(0.98f)) read(target, f).let { assertTrue(it.holds); assertFalse(it.fits) }
            for (f in off(1.02f)) assertFalse(read(target, f).holds)
        }
        val right = GuideTarget.stand(middle)
        val there = home.see().copy(faceX = right.faceX)
        read(right, there.copy(headYaw = middle.headYaw + 7.9f)).let { assertTrue(it.holds && it.turned) }
        assertFalse(read(right, there.copy(headYaw = middle.headYaw + 8.1f)).holds)
    }

    @Test
    fun theMoldNeverLeavesTheImage() {
        val edge = home.pose().copy(faceX = -0.25f, faceY = 0.30f)
        assertEquals(-0.33f, GuideTarget.stand(edge).faceX)
        assertEquals(0.42f, GuideTarget.middle(edge.copy(faceY = 0.5f)).faceY)
        assertEquals(-0.42f, GuideTarget.stand(edge.copy(faceY = -0.5f)).faceY)
        assertEquals(0.33f, GuideTarget.middle(edge.copy(faceX = 0.4f)).faceX)
        near(0.076, GuideTarget.stand(edge.copy(faceX = 0.3f)).faceX, 1e-6)
    }

    @Test
    fun theBeepErrorFallsOnTheWayAndIsOneAtTheEdge() {
        val target = GuideTarget.stand(home.pose())
        val errors = (0..9).map { read(target, home.copy(right = it.toDouble())).error }
        assertEquals(errors.sortedDescending(), errors)
        near(0.224 / 0.06, errors.first(), 0.01)
        val at = home.see().copy(faceX = target.faceX)
        near(1.0, read(target, at.copy(faceX = target.faceX + 0.06f)).error, 1e-4)
        near(2.0, read(target, at.copy(headYaw = at.headYaw + 12f)).error, 1e-4)
        near(2.0, read(target, at.copy(headZ = at.headZ * 1.4f)).error, 1e-4)
    }

    @Test
    fun theDrawnOutlineIsSmoothedButTheDecisionIsNot() {
        val middle = home.pose()
        val guide = PhoneGuide(GuideTarget.middle(middle))
        guide.update(home.see(ts = 0L))
        val moved = home.copy(right = 10.0)
        guide.update(moved.see(ts = FRAME_NANOS_30FPS))
        assertFalse(guide.fits)
        assertTrue(guide.outlineX < middle.faceX && guide.outlineX > moved.see().faceX + 0.05f)
        for (i in 2..30) guide.update(moved.see(ts = i * FRAME_NANOS_30FPS))
        near(moved.see().faceX.toDouble(), guide.outlineX, 0.001)
    }
}
