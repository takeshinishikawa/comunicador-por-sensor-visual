package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TK-058: tabela de regressão (`g2p/testdata/regression_pt_br.tsv`, ~1.200 palavras escritas à mão) contra o G2P.
 * Mede REGRESSÃO, não verdade: o aceite é o teste com ouvintes (TK-060). Falha só se a divergência (porcentagem
 * exata, sem arredondar) passar do limiar versionado em `g2p/testdata/regression_threshold.txt`. O relatório (saída padrão do
 * teste) traz também a divergência só das regras, sem as palavras que estão no léxico.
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
        val percent = diverging.size * 100.0 / expected.size
        // Só regras: palavras da tabela que NÃO estão no léxico (o léxico acerta por construção e mascara as regras).
        val rulesOnly = expected.filter { (w, _) -> w !in Lexicon.DEFAULT }
        val rulesOnlyDiverging = rulesOnly.count { (w, e) -> g2p.word(w) != e }
        val rulesOnlyPercent = rulesOnlyDiverging * 100.0 / rulesOnly.size
        val report = buildString {
            appendLine("G2P regressão: ${diverging.size}/${expected.size} palavras divergem = ${fmt(percent)}% (limiar $threshold%)")
            appendLine("G2P só regras (fora do léxico): $rulesOnlyDiverging/${rulesOnly.size} divergem = ${fmt(rulesOnlyPercent)}%")
            diverging.forEach { (w, e) -> appendLine("  $w\tesperado=$e\tg2p=${g2p.word(w)}") }
        }
        println(report)
        assertTrue(percent <= threshold, "divergência ${fmt(percent)}% acima do limiar $threshold%")
    }

    // 3 casas decimais, sem java.* (commonTest roda também no alvo Android).
    private fun fmt(p: Double): String {
        val milli = kotlin.math.round(p * 1000).toLong()
        return "${milli / 1000}.${(milli % 1000).toString().padStart(3, '0')}"
    }
}
