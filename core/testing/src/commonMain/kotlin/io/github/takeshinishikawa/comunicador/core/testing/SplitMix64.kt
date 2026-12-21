package io.github.takeshinishikawa.comunicador.core.testing

/**
 * PRNG próprio (SplitMix64) para o gerador sintético: só aritmética inteira e IEEE-754 básica, então a mesma semente dá
 * a mesma sequência em qualquer plataforma (`kotlin.random.Random` não garante isso entre versões/plataformas).
 */
class SplitMix64(seed: Long) {
    private var state: Long = seed

    fun nextLong(): Long {
        state += -0x61c8864680b583ebL // 0x9E3779B97F4A7C15
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L // 0x94D049BB133111EB
        return z xor (z ushr 31)
    }

    /** Uniforme em [0, 1), 53 bits. */
    fun nextDouble(): Double = (nextLong() ushr 11).toDouble() * (1.0 / (1L shl 53))

    /** Uniforme em [0, bound). */
    fun nextInt(bound: Int): Int {
        require(bound > 0)
        return (nextDouble() * bound).toInt().coerceAtMost(bound - 1)
    }

    /**
     * Normal padrão aproximada (Irwin–Hall: soma de 12 uniformes − 6). Variância exatamente 1, caudas cortadas em ±6σ;
     * evita `ln`/`cos`, cujos últimos bits variam entre plataformas.
     */
    fun nextGaussian(): Double {
        var s = 0.0
        repeat(12) { s += nextDouble() }
        return s - 6.0
    }
}
