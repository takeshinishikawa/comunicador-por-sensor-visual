package io.github.takeshinishikawa.comunicador.ui.designsystem

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Combinações de cor do app, em 0xAARRGGBB. Todo texto usa [content] sobre [background] ou [fill] do mesmo tom, e é esse
 * conjunto fechado que o teste de contraste percorre: cor de texto fora daqui não entra em tela.
 *
 * Os fundos são todos escuros de propósito: trocar um pelo outro muda menos de 10% da luminância máxima, que é o limite
 * abaixo do qual a WCAG 2.3.1 não considera clarão.
 *
 * @property fill cor do preenchimento enquanto o olhar escolhe.
 */
enum class Tone(val background: Long, val fill: Long, val content: Long) {
    SCREEN(0xFF0B0F14, 0xFF0B0F14, 0xFFF2F5F7),
    REGION(0xFF16222E, 0xFF1F5673, 0xFFFFFFFF),
    YES(0xFF11301F, 0xFF1D603A, 0xFFFFFFFF),
    NO(0xFF33244A, 0xFF5C4585, 0xFFFFFFFF),
    BELL(0xFF402800, 0xFF734700, 0xFFFFF4E0),

    /** Botões de apoio, faixa de estado e aviso de versão. */
    QUIET(0xFF1C232B, 0xFF3A4B5C, 0xFFF2F5F7),

    /** Algo pede atenção: olhar indisponível, calibração que não deu certo. */
    WARNING(0xFF3D3300, 0xFF5F5000, 0xFFFFF6C2),
}

/** Contorno que separa um alvo do outro (não é texto). */
const val OUTLINE: Long = 0xFF9DB9CC

/** Luminância relativa da WCAG 2, 0 (preto) a 1 (branco). O alfa é ignorado: as cores do app são opacas. */
fun relativeLuminance(argb: Long): Double {
    val (r, g, b) = linearRgb(argb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

/** Contraste da WCAG 2, de 1 a 21. */
fun contrastRatio(first: Long, second: Long): Double {
    val a = relativeLuminance(first)
    val b = relativeLuminance(second)
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)
}

/** Parte vermelha da cor; a WCAG chama de vermelho saturado a partir de 0,8. */
fun redShare(argb: Long): Double {
    val (r, g, b) = linearRgb(argb)
    return if (r + g + b == 0.0) 0.0 else r / (r + g + b)
}

private fun linearRgb(argb: Long): Triple<Double, Double, Double> {
    fun channel(shift: Int): Double {
        val s = ((argb shr shift) and 0xFF) / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
    return Triple(channel(16), channel(8), channel(0))
}
