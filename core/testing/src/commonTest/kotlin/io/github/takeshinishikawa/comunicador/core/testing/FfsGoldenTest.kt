package io.github.takeshinishikawa.comunicador.core.testing

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Golden do `.ffs`: a saída de uma semente fixa é comparada a um hash versionado (FNV-1a 64 bits sobre os bytes
 * UTF-8). Pega qualquer mudança no gerador, no formato ou no texto dos `Float` em qualquer plataforma.
 * Mudou de propósito? Suba `SyntheticSeries.GENERATOR_VERSION` (se for o gerador), atualize as constantes e
 * justifique no PR.
 */
class FfsGoldenTest {
    private val params = SyntheticParams(
        seed = 20261221L, durationMillis = 3_000L, blinksPerMinute = 40.0, saccadesPerMinute = 20.0,
        faceLossPerMinute = 10.0, targets = listOf(TargetStep(0.1f, -0.05f, 1_000L)),
    )

    @Test
    fun syntheticFfsMatchesVersionedGolden() {
        val text = SyntheticSeries.ffsString(params)
        assertEquals(GOLDEN_FIRST_LINE, text.lineSequence().first())
        assertEquals(GOLDEN_LINES, text.lines().size)
        assertEquals(GOLDEN_FNV1A64, fnv1a64(text.encodeToByteArray()), "hash do .ffs mudou")
    }

    private fun fnv1a64(bytes: ByteArray): String {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in bytes) {
            h = h xor (b.toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return h.toULong().toString(16).padStart(16, '0')
    }

    private companion object {
        const val GOLDEN_FIRST_LINE = "#ffs 1"
        const val GOLDEN_LINES = 94
        const val GOLDEN_FNV1A64 = "804ab87e96197dee"
    }
}
