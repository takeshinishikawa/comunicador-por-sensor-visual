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
        val guide = PhoneGuide(GuideTarget.stand(middle)) // celular para a direita
        val mold = FaceOval.mold(guide.target)
        val start = outline(guide)
        fun way(v: Float) = if (abs(v) < 0.02f) 0 else if (v > 0) 1 else -1
        assertEquals(-1 to 0, way(mold.right - start.right) to way(mold.down - start.down))
        val there = outline(guide, 11.0)
        assertTrue(guide.fits)
        assertTrue(abs(there.right - mold.right) < 0.035f && abs(there.down - mold.down) < 0.035f, "$there $mold")
        // lado para onde o celular vai (cm) → para onde o contorno anda, na tela espelhada
        val ways = mapOf((5.0 to 0.0) to (-1 to 0), (-5.0 to 0.0) to (1 to 0), (0.0 to 5.0) to (0 to 1), (0.0 to -5.0) to (0 to -1))
        for ((phone, expected) in ways) {
            val moved = outline(guide, phone.first, phone.second)
            assertEquals(expected, way(moved.right - start.right) to way(moved.down - start.down), "$phone")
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
