package io.github.takeshinishikawa.comunicador.ui.designsystem

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToneTest {
    @Test
    fun contrastFormulaMatchesTheWcagReferenceValues() {
        assertEquals(21.0, contrastRatio(0xFFFFFFFF, 0xFF000000), 0.001)
        assertEquals(1.0, contrastRatio(0xFF336699, 0xFF336699), 0.001)
        assertEquals(4.54, contrastRatio(0xFF767676, 0xFFFFFFFF), 0.01) // o cinza-limite conhecido
    }

    @Test
    fun textIsReadableOverTheBackgroundAndOverTheFillOfEveryTone() = Tone.entries.forEach {
        assertTrue(contrastRatio(it.content, it.background) >= 4.5, "$it: texto sobre o fundo")
        assertTrue(contrastRatio(it.content, it.fill) >= 4.5, "$it: texto sobre o preenchimento")
    }

    @Test
    fun outlineAndFillEdgeAreVisibleWithoutRelyingOnHue() = Tone.entries.forEach {
        assertTrue(contrastRatio(OUTLINE, it.background) >= 3.0, "$it: contorno sobre o fundo")
        assertTrue(contrastRatio(OUTLINE, it.fill) >= 3.0, "$it: contorno sobre o preenchimento")
    }

    /** Abaixo de 10% da luminância máxima a troca não é clarão pela WCAG 2.3.1, qualquer que seja o ritmo. */
    @Test
    fun swappingAnyTwoBackgroundsIsNeverAFlash() {
        val areas = Tone.entries.flatMap { listOf(it.background, it.fill) }.map(::relativeLuminance)
        for (a in areas) for (b in areas) assertTrue(abs(a - b) < 0.10, "$a x $b")
    }

    @Test
    fun noAreaIsSaturatedRed() = Tone.entries.forEach {
        assertTrue(redShare(it.background) < 0.8, "$it: fundo")
        assertTrue(redShare(it.fill) < 0.8, "$it: preenchimento")
    }
}
