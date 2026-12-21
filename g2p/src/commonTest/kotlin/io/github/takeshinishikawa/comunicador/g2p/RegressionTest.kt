package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TK-058: tabela de regressão (`g2p/testdata/regression_pt_br.tsv`, ~1.200 palavras escritas à mão) contra o G2P.
 * Mede REGRESSÃO, não verdade: o aceite é o teste com ouvintes (TK-060). Falha só se a divergência passar do limiar
 * versionado em `g2p/testdata/regression_threshold.txt`. O relatório sai na saída padrão do teste.
 */
class RegressionTest {
    private val expected: List<Pair<String, String>> =
        Lexicon.parse(G2pTestData.REGRESSION_PT_BR).let { lex ->
            G2pTestData.REGRESSION_PT_BR.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.substringBefore('\t') }.map { it to lex[it]!! }.toList()
        }

    private val threshold: Double = G2pTestData.REGRESSION_THRESHOLD.lineSequence()
        .first { it.startsWith("max_divergence_percent=") }.substringAfter('=').trim().toDouble()

    @Test
    fun tableIsLargeEnough() {
        assertTrue(expected.size >= 1000, "tabela com ${expected.size} palavras")
    }

    @Test
    fun outputIsDeterministic() {
        val words = expected.map { it.first }
        val a = G2p().let { g -> words.map { g.word(it) } }
        val b = G2p(Lexicon.DEFAULT).let { g -> words.reversed().map { g.word(it) }.reversed() }
        assertEquals(a, b)
    }

    @Test
    fun divergenceStaysUnderVersionedThreshold() {
        val g2p = G2p()
        val diverging = expected.filter { (w, e) -> g2p.word(w) != e }
        val percent = diverging.size * 1000 / expected.size / 10.0
        val report = buildString {
            appendLine("G2P regressão: ${diverging.size}/${expected.size} palavras divergem = $percent% (limiar $threshold%)")
            diverging.forEach { (w, e) -> appendLine("  $w\tesperado=$e\tg2p=${g2p.word(w)}") }
        }
        println(report)
        assertTrue(percent <= threshold, "divergência $percent% acima do limiar $threshold%")
    }
}
