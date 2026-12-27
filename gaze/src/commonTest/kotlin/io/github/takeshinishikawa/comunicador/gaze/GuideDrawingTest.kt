package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O sentido do desenho do guia, com o celular andando de verdade no [EyeScene]: o erro mais fácil deste lote. */
class GuideDrawingTest {
    private val scene = EyeScene(5L, Layout.PORTRAIT, 0.0)

    private fun see(right: Double = 0.0, up: Double = 0.0, farther: Double = 0.0) =
        scene.apply(Move(phoneRight = right, phoneUp = up, fartherCm = farther)).let { scene.frame(Vec(0.0, 0.0, 0.0)) }

    private fun outline(guide: PhoneGuide, right: Double = 0.0, up: Double = 0.0, farther: Double = 0.0): FaceOval {
        repeat(30) { guide.update(see(right, up, farther)) } // o contorno é suavizado
        return assertNotNull(FaceOval.outline(guide))
    }

    @Test
    fun theMoldAppearsOppositeToThePhoneAndThePhoneBringsTheOutlineToIt() {
        val middle = assertNotNull(PhonePose.of(see()))
        // lado → (molde à direita, molde abaixo, celular em cm)
        val cases = mapOf(
            PhoneSide.RIGHT to Triple(-1, 0, 9.0 to 0.0), PhoneSide.LEFT to Triple(1, 0, -9.0 to 0.0),
            PhoneSide.UP to Triple(0, 1, 0.0 to 9.0), PhoneSide.DOWN to Triple(0, -1, 0.0 to -9.0),
        )
        for ((side, expected) in cases) {
            val (across, down, phone) = expected
            val guide = PhoneGuide(GuideTarget.side(side, middle))
            val mold = FaceOval.mold(guide.target)
            val start = outline(guide)
            fun way(v: Float) = if (abs(v) < 0.02f) 0 else if (v > 0) 1 else -1
            assertEquals(across to down, way(mold.right - start.right) to way(mold.down - start.down), "molde, $side")
            val half = outline(guide, phone.first / 2, phone.second / 2)
            assertEquals(across to down, way(half.right - start.right) to way(half.down - start.down), "contorno, $side")
            val there = outline(guide, phone.first, phone.second)
            assertTrue(guide.fits, "$side")
            assertTrue(abs(there.right - mold.right) < 0.035f && abs(there.down - mold.down) < 0.035f, "$side: $there $mold")
        }
    }

    @Test
    fun closerIsBiggerAndTheWholeMoldFitsAcrossTheScreen() {
        val guide = PhoneGuide(GuideTarget.middle(assertNotNull(PhonePose.of(see()))))
        val mold = FaceOval.mold(guide.target)
        val same = outline(guide)
        assertEquals(mold.width, same.width, 1e-3f)
        assertTrue(outline(guide, farther = -8.0).let { it.width > 1.1f * same.width && it.height > 1.1f * same.height })
        assertTrue(outline(guide, farther = 8.0).let { it.width < 0.9f * same.width && it.height < 0.9f * same.height })
        val edge = PhonePose(0.9f, 0.9f, 40f, 0f, 0f)
        assertTrue(FaceOval.mold(GuideTarget.middle(edge)).let { it.right + it.width / 2 <= 0.5f }, "o rosto a 40 cm sai da tela")
        guide.update(see().copy(facePresent = false))
        assertNull(FaceOval.outline(guide))
    }
}
