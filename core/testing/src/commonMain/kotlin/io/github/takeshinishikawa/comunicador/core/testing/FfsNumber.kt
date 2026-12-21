package io.github.takeshinishikawa.comunicador.core.testing

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.roundToLong

/**
 * Texto de `Float` para o `.ffs`: igual em qualquer plataforma (não usa `Float.toString`, que varia entre JVM e
 * Native) e com ida e volta exata. Usa o menor número de algarismos significativos (1…9) que volta ao mesmo `Float`
 * — 9 bastam para todo `Float` — calculado só com operações IEEE-754 determinísticas. Notação decimal para expoentes −5…8; científica (`1.5e-7`) fora disso. Especiais: `NaN`, `Infinity`,
 * `-Infinity`, `-0`.
 */
internal object FfsNumber {
    private const val MAX_DIGITS = 9

    // 10^0..10^60 por multiplicação repetida: determinístico (IEEE-754), basta para o intervalo de Float.
    private val POW10 = DoubleArray(61).also { p -> p[0] = 1.0; for (i in 1 until p.size) p[i] = p[i - 1] * 10.0 }

    fun format(value: Float): String {
        if (value.isNaN()) return "NaN"
        if (value.isInfinite()) return if (value > 0f) "Infinity" else "-Infinity"
        if (value == 0f) return if (1f / value < 0f) "-0" else "0"
        val sign = if (value < 0f) "-" else ""
        val d = abs(value.toDouble())
        for (n in 1..MAX_DIGITS) {
            val text = sign + withDigits(d, n)
            if (n == MAX_DIGITS || text.toFloat() == value) return text
        }
        error("inalcançável")
    }

    /** [d] (> 0) arredondado a [n] algarismos significativos, em texto. */
    private fun withDigits(d: Double, n: Int): String {
        val low = POW10[n - 1].toLong()
        val high = POW10[n].toLong()
        var exp = floor(log10(d)).toInt()
        var mantissa = scaled(d, exp, n)
        while (mantissa >= high) { exp++; mantissa = scaled(d, exp, n) }
        while (mantissa < low) { exp--; mantissa = scaled(d, exp, n) }
        val digits = mantissa.toString().trimEnd('0') // o 1º algarismo ≠ 0
        return if (exp in -5..8) plain(digits, exp) else scientific(digits, exp)
    }

    /**
     * Gramática estrita (a mesma que [format] produz): `-?(0|[1-9][0-9]*)(\.[0-9]+)?(e-?[0-9]+)?`, ou `NaN`,
     * `Infinity`, `-Infinity`. Recusa o que `String.toFloat` da plataforma aceitaria a mais: sufixo `f`/`d`, hexa,
     * espaços, `+`, `E` maiúsculo, `.5`, `5.`, zeros à esquerda; e valores que estouram para infinito.
     */
    fun parse(text: String): Float = when (text) {
        "NaN" -> Float.NaN
        "Infinity" -> Float.POSITIVE_INFINITY
        "-Infinity" -> Float.NEGATIVE_INFINITY
        else -> text.takeIf { STRICT.matches(it) }?.toFloatOrNull()?.takeUnless { it.isNaN() || it.isInfinite() }
            ?: throw NumberFormatException("número inválido no .ffs")
    }

    private val STRICT = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?(e-?[0-9]+)?")

    /** round(d / 10^(exp-n+1)) como inteiro de até n+1 algarismos. */
    private fun scaled(d: Double, exp: Int, n: Int): Long {
        val shift = exp - (n - 1)
        val x = if (shift >= 0) d / POW10[shift] else d * POW10[-shift]
        return x.roundToLong()
    }

    private fun plain(digits: String, exp: Int): String = when {
        exp < 0 -> "0." + "0".repeat(-exp - 1) + digits
        digits.length <= exp + 1 -> digits + "0".repeat(exp + 1 - digits.length)
        else -> digits.substring(0, exp + 1) + "." + digits.substring(exp + 1)
    }

    private fun scientific(digits: String, exp: Int): String =
        digits.take(1) + (if (digits.length > 1) "." + digits.substring(1) else "") + "e" + exp
}
