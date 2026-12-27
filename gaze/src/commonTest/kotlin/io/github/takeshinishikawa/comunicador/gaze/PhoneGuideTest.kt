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
        val cues = mapOf(
            PhoneSide.RIGHT to PhoneCue.RIGHT, PhoneSide.LEFT to PhoneCue.LEFT, PhoneSide.UP to PhoneCue.UP, PhoneSide.DOWN to PhoneCue.DOWN,
        )
        for ((side, cue) in cues) assertEquals(cue, read(GuideTarget.side(side, middle), home).cue)
        assertEquals(PhoneCue.RIGHT, read(GuideTarget.stand(middle), home).cue)
        // Passou do lugar: volta.
        assertEquals(PhoneCue.LEFT, read(GuideTarget.side(PhoneSide.RIGHT, middle), home.copy(right = 13.0)).cue)
        assertEquals(PhoneCue.DOWN, read(GuideTarget.side(PhoneSide.UP, middle), home.copy(up = 13.0)).cue)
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
            // Na mão a inclinação é outra; os lados partem dela.
            val held = Phone(yaw = 7.0, pitch = -8.0, roll = 5.0)
            for (from in starts) {
                val middle = follow(GuideTarget.middle(calibration), from.copy(roll = 5.0), held, eyes)
                val hand = middle.pose(eyes)
                var phone = middle
                val arrived = PhoneSide.entries.associateWith { side ->
                    follow(GuideTarget.side(side, hand), phone, middle, eyes).also { phone = it }
                }
                // ~9 cm (10 a 46 cm); folga, 15% de distância e câmera inclinada até 15° tiram ou somam alguns.
                fun moved(cm: Double) = assertTrue(cm in 4.5..14.0, "$from, rosto a ${hand.distanceCm}: $cm")
                moved(arrived.getValue(PhoneSide.RIGHT).right - middle.right)
                moved(middle.right - arrived.getValue(PhoneSide.LEFT).right)
                moved(arrived.getValue(PhoneSide.UP).up - middle.up)
                moved(middle.up - arrived.getValue(PhoneSide.DOWN).up)
                for (start in listOf(from, phone)) {
                    val stand = follow(GuideTarget.stand(calibration), start, home, eyes).right
                    assertTrue(stand in 3.0..17.0, "$start: $stand") // 11 cm a 40 cm; até 6° de giro aceito tiram ~4
                }
            }
        }
    }

    @Test
    fun turningInPlaceNeverFitsAndSaysDoNotTurn() {
        for (hand in listOf(home, Phone(right = 2.0, up = 3.0, yaw = 5.0, pitch = -4.0), Phone(yaw = -7.0, pitch = 6.0, roll = 4.0))) {
            val middle = hand.pose()
            val turns: List<Pair<GuideTarget, (Double) -> Phone>> = listOf(
                GuideTarget.side(PhoneSide.RIGHT, middle) to { d -> hand.copy(yaw = hand.yaw - d) },
                GuideTarget.side(PhoneSide.LEFT, middle) to { d -> hand.copy(yaw = hand.yaw + d) },
                GuideTarget.side(PhoneSide.UP, middle) to { d -> hand.copy(pitch = hand.pitch - d) },
                GuideTarget.side(PhoneSide.DOWN, middle) to { d -> hand.copy(pitch = hand.pitch + d) },
                GuideTarget.stand(middle) to { d -> hand.copy(yaw = hand.yaw - d) },
            )
            for ((target, turnedBy) in turns) {
                var passed = false
                for (step in 0..60) {
                    val phone = turnedBy(step * 0.5)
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
    }

    /** Pior caso aceito: cada lado com quase 6° de giro no lugar de deslize, parado na primeira posição que encaixa. */
    @Test
    fun fivePositionsWithTheWorstAcceptedTurnStillVaryEnough() {
        val middle = home.pose()
        val turn = 5.9
        val phones = listOf(home) + listOf(
            PhoneSide.RIGHT to Phone(yaw = -turn), PhoneSide.LEFT to Phone(yaw = turn),
            PhoneSide.UP to Phone(pitch = -turn), PhoneSide.DOWN to Phone(pitch = turn),
        ).map { (side, start) ->
            follow(GuideTarget.side(side, middle), start, home).also { assertEquals(start.yaw to start.pitch, it.yaw to it.pitch) }
        }
        val all = HeadMotion(config = HeadMotion.Config(minMillis = 8_000))
        for (phone in phones) {
            val one = HeadMotion()
            for (i in 0..66) one.onFrame(phone.see(ts = i * FRAME_NANOS_30FPS))
            assertTrue(all.append(one))
        }
        assertTrue(all.horizontalSpanDegrees >= 6f && all.verticalSpanDegrees >= 6f, "${all.horizontalSpanDegrees} ${all.verticalSpanDegrees}")
        assertTrue(all.hasEnough)
        // Só girando não haveria o que aprender.
        val turning = HeadMotion()
        for (i in 0..120) turning.onFrame(Phone(yaw = -15 + i * 0.25).see(ts = i * FRAME_NANOS_30FPS))
        assertTrue(turning.horizontalSpanDegrees < 2f, "${turning.horizontalSpanDegrees}")
    }

    @Test
    fun turningWithTheMovementIsAcceptedUpToTwelveDegrees() {
        val middle = home.pose()
        for ((side, sign) in listOf(PhoneSide.RIGHT to -1f, PhoneSide.LEFT to 1f, PhoneSide.UP to -1f, PhoneSide.DOWN to 1f)) {
            val target = GuideTarget.side(side, middle)
            val sideways = side == PhoneSide.RIGHT || side == PhoneSide.LEFT
            fun at(degrees: Float) = read(
                target,
                face(0L).copy(
                    faceX = target.faceX, faceY = target.faceY, headZ = target.distanceCm,
                    headYaw = middle.headYaw + if (sideways) degrees else 0f, headPitch = middle.headPitch + if (sideways) 0f else degrees,
                ),
            )
            assertTrue(at(sign * 11.9f).fits)
            assertTrue(at(sign * 12.1f).turned)
            assertTrue(at(-sign * 5.9f).fits)
            assertTrue(at(-sign * 6.1f).turned)
            assertFalse(at(-sign * 6.1f).fits)
        }
        // No outro eixo, 12° nos dois sentidos; no meio, 15°.
        val right = home.copy(right = 9.0)
        for (s in listOf(-1, 1)) {
            val f = right.see()
            assertFalse(read(GuideTarget.side(PhoneSide.RIGHT, middle), f.copy(headPitch = f.headPitch + s * 11.9f)).turned)
            assertTrue(read(GuideTarget.side(PhoneSide.RIGHT, middle), f.copy(headPitch = f.headPitch + s * 12.1f)).turned)
            val m = home.see()
            assertTrue(read(GuideTarget.middle(middle), m.copy(headYaw = m.headYaw + s * 14.9f)).fits)
            assertEquals(PhoneCue.DO_NOT_TURN, read(GuideTarget.middle(middle), m.copy(headPitch = m.headPitch + s * 15.1f)).cue)
        }
    }

    @Test
    fun turnComesBeforeAnyOtherCue() {
        val g = read(GuideTarget.side(PhoneSide.RIGHT, home.pose()), Phone(right = -20.0, away = 20.0, yaw = -13.0))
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
        val right = GuideTarget.side(PhoneSide.RIGHT, home.pose())
        val there = home.copy(right = 9.0).see()
        assertTrue(read(right, there.copy(headZ = 40f * 1.14f)).fits)
        assertEquals(PhoneCue.CLOSER, read(right, there.copy(headZ = 40f * 1.16f)).cue)
        assertEquals(PhoneCue.FARTHER, read(right, there.copy(headZ = 40f * 0.84f)).cue)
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
            GuideTarget.side(PhoneSide.LEFT, middle) to Triple(0.06f, 0.09f, 0.20f), GuideTarget.side(PhoneSide.UP, middle) to Triple(0.09f, 0.06f, 0.20f),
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
        val right = GuideTarget.side(PhoneSide.RIGHT, middle)
        val there = home.see().copy(faceX = right.faceX)
        read(right, there.copy(headYaw = middle.headYaw + 7.9f)).let { assertTrue(it.holds && it.turned) }
        assertFalse(read(right, there.copy(headYaw = middle.headYaw + 8.1f)).holds)
    }

    @Test
    fun theMoldNeverLeavesTheImage() {
        val edge = home.pose().copy(faceX = -0.25f, faceY = 0.30f)
        assertEquals(-0.33f, GuideTarget.side(PhoneSide.RIGHT, edge).faceX)
        assertEquals(-0.33f, GuideTarget.stand(edge).faceX)
        assertEquals(0.42f, GuideTarget.side(PhoneSide.DOWN, edge).faceY)
        assertEquals(0.33f, GuideTarget.side(PhoneSide.LEFT, edge.copy(faceX = 0.2f)).faceX)
        assertEquals(-0.42f, GuideTarget.side(PhoneSide.UP, edge.copy(faceY = -0.3f)).faceY)
        assertEquals(0.33f, GuideTarget.middle(edge.copy(faceX = 0.4f)).faceX)
        near(-0.07, GuideTarget.side(PhoneSide.LEFT, edge).faceX, 1e-6)
    }

    @Test
    fun theBeepErrorFallsOnTheWayAndIsOneAtTheEdge() {
        val target = GuideTarget.side(PhoneSide.RIGHT, home.pose())
        val errors = (0..8).map { read(target, home.copy(right = it.toDouble())).error }
        assertEquals(errors.sortedDescending(), errors)
        near(0.18 / 0.035, errors.first(), 0.01)
        val at = home.see().copy(faceX = target.faceX)
        near(1.0, read(target, at.copy(faceX = target.faceX + 0.035f)).error, 1e-4)
        near(2.0, read(target, at.copy(headYaw = at.headYaw + 12f)).error, 1e-4)
        near(2.0, read(target, at.copy(headZ = at.headZ * 1.3f)).error, 1e-4)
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
