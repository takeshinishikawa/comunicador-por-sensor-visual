package io.github.takeshinishikawa.comunicador.ui.designsystem

import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FitTest {
    /** Letra de largura meio tamanho e linha de 1,2 tamanho; palavra maior que a linha não cabe. */
    private fun measure(label: String, size: Float, width: Int): Int? {
        val perLine = (width / (size / 2)).toInt()
        if (label.split(" ").any { it.length > perLine }) return null
        var lines = 1
        var used = 0
        for (word in label.split(" ")) {
            val next = if (used == 0) word.length else used + 1 + word.length
            if (next > perLine) { lines++; used = word.length } else used = next
        }
        return ceil(lines * size * 1.2f).toInt()
    }

    private fun fit(labels: List<String>, width: Int, height: Int) =
        fitGrid(labels, width, height, gap = 4, padding = 3, minCell = 48, sizes = fitSizes(24, 1f), measure = ::measure)

    @Test
    fun sizesStartAtTheSystemFontAndEndAtTheFloorWhateverTheScale() {
        for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            val sizes = fitSizes(24, scale)
            assertEquals(24f, sizes.first())
            assertEquals(TEXT_FLOOR_DP.toFloat(), sizes.last() * scale, 0.001f)
            assertEquals(sizes.sortedDescending(), sizes)
        }
        assertEquals(listOf(10f), fitSizes(10, 1f)) // já começa abaixo do piso: não aumenta sozinho
    }

    @Test
    fun usesOneColumnWhenTheRoomIsTallAndSeveralWhenItIsWide() {
        val labels = listOf("Dor", "Frio", "Calor", "Sede")
        assertEquals(GridFit(1, 24f, true), fit(labels, 120, 260))
        assertEquals(4, fit(labels, 500, 60).columns)
    }

    @Test
    fun shrinksUntilTheLongestLabelFitsWithoutBreakingAWord() {
        val result = fit(listOf("Desconforto", "Sim"), 100, 110)
        assertTrue(result.fits)
        assertTrue(11 * result.sizeSp / 2 <= 94f, "palavra partida em ${result.sizeSp}")
    }

    @Test
    fun everyCellIsAtLeastTheTouchTarget() {
        assertFalse(fit(List(6) { "a" }, 100, 140).fits) // 2 colunas × 3 linhas de 44
        assertTrue(fit(List(6) { "a" }, 100, 152).fits)
    }

    @Test
    fun saysWhenItDoesNotFitInsteadOfPretending() {
        val result = fit(List(4) { "Uma frase muito comprida mesmo que não cabe" }, 100, 200)
        assertEquals(GridFit(1, TEXT_FLOOR_DP.toFloat(), false), result)
    }
}
