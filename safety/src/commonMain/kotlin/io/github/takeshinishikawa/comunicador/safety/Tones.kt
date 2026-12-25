package io.github.takeshinishikawa.comunicador.safety

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Sons feitos por conta (nenhum arquivo de terceiros), em PCM 16-bit mono. Notas graves com harmônicos: quem perdeu
 * audição com a idade costuma perder primeiro os agudos, e o alto-falante do celular reproduz mal o grave puro.
 */
internal object Tones {
    const val SAMPLE_RATE: Int = 22_050

    /** Um segundo da campainha: dois bipes e silêncio no fim, para emendar um no outro sem estalo. */
    fun bellCycle(): ShortArray = ShortArray(SAMPLE_RATE).apply {
        addNote(startMillis = 0, millis = 350, hertz = 523.0, volume = 0.95)
        addNote(startMillis = 450, millis = 350, hertz = 659.0, volume = 0.95)
    }

    /** Som curto de atenção: duas notas que descem, diferente da campainha. */
    fun attention(): ShortArray = ShortArray(SAMPLE_RATE * ATTENTION_MILLIS / 1000).apply {
        addNote(startMillis = 0, millis = 250, hertz = 659.0, volume = 0.6)
        addNote(startMillis = 270, millis = 330, hertz = 523.0, volume = 0.6)
    }

    const val ATTENTION_MILLIS: Int = 600

    private fun ShortArray.addNote(startMillis: Int, millis: Int, hertz: Double, volume: Double) {
        val first = SAMPLE_RATE * startMillis / 1000
        val length = SAMPLE_RATE * millis / 1000
        val fade = SAMPLE_RATE / 100 // 10 ms: sem ele, começo e fim estalam
        for (i in 0 until length) {
            val angle = 2 * PI * hertz * i / SAMPLE_RATE
            val wave = (sin(angle) + sin(3 * angle) / 3 + sin(5 * angle) / 5) / PEAK
            val edge = min(1.0, min(i, length - 1 - i).toDouble() / fade)
            this[first + i] = (wave * edge * volume * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /** Maior valor de sen x + sen 3x / 3 + sen 5x / 5 (≈ 0,934), arredondado para cima. */
    private const val PEAK = 0.94
}
