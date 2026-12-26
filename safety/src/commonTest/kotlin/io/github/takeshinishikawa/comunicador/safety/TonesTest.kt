package io.github.takeshinishikawa.comunicador.safety

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TonesTest {
    @Test
    fun bellIsLoudWithoutClippingAndLoopsWithoutAClick() {
        val bell = Tones.bellCycle()
        assertEquals(Tones.SAMPLE_RATE, bell.size)
        assertTrue(bell.maxOf { abs(it.toInt()) } in 29_000 until Short.MAX_VALUE.toInt())
        assertEquals(0, bell.first().toInt())
        assertTrue(bell.takeLast(Tones.SAMPLE_RATE / 10).all { it.toInt() == 0 })
    }

    @Test
    fun attentionIsShorterAndSofterThanTheBell() {
        val attention = Tones.attention()
        assertEquals(Tones.ATTENTION_MILLIS, attention.size * 1000 / Tones.SAMPLE_RATE)
        assertTrue(attention.maxOf { abs(it.toInt()) } in 10_000..22_000)
        assertTrue(abs(attention.first().toInt()) + abs(attention.last().toInt()) < 100)
    }
}
