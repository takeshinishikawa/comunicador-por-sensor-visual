package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LexiconTest {
    private val g2p = G2p()
    private fun d(s: String) = PhonemeText.decompose(s)

    @Test
    fun defaultLexiconLoadsAndUsesOnlyModelSymbols() {
        val lex = Lexicon.DEFAULT
        assertTrue(lex.size >= 150, "léxico encolheu: ${lex.size}")
        val used = "aɐeɛiɪoɔuʊjwpbtdkɡfvszʃʒmnɲlʎɾxˈ\u0303 "
        val tsv = G2pData.LEXICON_PT_BR.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }
        tsv.forEach { line ->
            val ph = lex[line.substringBefore('\t')]!!
            assertTrue(ph.all { it in used }, "$line tem símbolo fora do inventário")
        }
    }

    @Test
    fun lexiconHasPriorityOverRules() {
        assertEquals(d("fˈestɐ"), RuleTranscriber.transcribe("festa")) // regra: e fechado
        assertEquals(d("fˈɛstɐ"), g2p.word("festa")) // léxico: e aberto
        assertEquals(d("tˈaksi"), g2p.word("táxi"))
        assertEquals(d("mˈũjtʊ"), g2p.word("muito"))
        assertEquals(d("sĩkwˈẽtɐ"), g2p.word("cinquenta"))
        // Palavra fora do léxico cai nas regras.
        assertNull(Lexicon.DEFAULT["casa"])
        assertEquals(d("kˈazɐ"), g2p.word("casa"))
    }

    @Test
    fun acronymsUpTo4LettersAreSpelledUnlessInLexicon() {
        assertEquals(d("ˈi ˈẽnɪ ˈɛsɪ ˈɛsɪ"), g2p.phonemize("o INSS").substringAfter(' '))
        assertEquals(d("ʊ pˈe tˈe"), g2p.phonemize("o PT"))
        assertEquals(d("ʊ sˈus"), g2p.phonemize("o SUS")) // léxico: lida como palavra
        assertEquals(d("ˈu tˈe ˈi"), g2p.phonemize("UTI")) // texto todo em maiúsculas, mas o léxico soletra
        // Limitação documentada (TextNormalizer): palavra comum em maiúsculas no meio do texto é soletrada.
        assertEquals(d("ɐ sˈe ˈa ˈɛsɪ ˈa"), g2p.phonemize("a CASA"))
        assertEquals(d("ɐ kˈazɐ"), G2p(sayAs = mapOf("casa" to "casa")).phonemize("a CASA"))
    }

    @Test
    fun sayAsOverridesEverything() {
        val custom = G2p(sayAs = mapOf("Takeshi" to "taquêxi", "festa" to "fésta"))
        assertEquals(d("takˈeʃi"), custom.word("takeshi"))
        assertEquals(d("fˈɛstɐ"), custom.word("festa"))
    }

    @Test
    fun lexiconAndSayAsKeysAreRecomposedToNfc() {
        val nfd = "a\u0301gua" // á decomposto (a + acento agudo combinante)
        val lex = Lexicon.parse("$nfd\tˈaɡwɐ\n")
        assertEquals(d("ˈaɡwɐ"), lex["água"])
        assertEquals(d("ˈaɡwɐ"), lex[nfd])
        assertTrue("água" in lex)
        val custom = G2p(lexicon = Lexicon.EMPTY, sayAs = mapOf("Jose\u0301" to "jozé"))
        assertEquals(RuleTranscriber.transcribe("jozé"), custom.phonemize("José"))
        assertEquals(custom.word("josé"), custom.word("jose\u0301"))
    }

    @Test
    fun phonemizeJoinsWordsAndKeepsPunctuation() {
        assertEquals(d("olˈa, tˈudʊ bˈẽj̃?"), g2p.phonemize("Olá, tudo bem?"))
        assertEquals(d("kˈɛɾʊ ˈaɡwɐ."), g2p.phonemize("Quero água...")) // "quero" no léxico (ɛ aberto)
        assertEquals(d("tˈẽɲʊ vˈĩtʃɪ ɪ tɾˈes ˈɐ̃nʊs"), g2p.phonemize("Tenho 23 anos"))
    }

    @Test
    fun malformedTsvFailsWithLineNumber() {
        val e = assertFailsWith<IllegalArgumentException> { Lexicon.parse("# ok\ncasa\tkˈazɐ\nsem-tab\n") }
        assertTrue("linha 3" in e.message!!)
        assertFailsWith<IllegalArgumentException> { Lexicon.parse("a\tˈa\na\tɐ\n") }
        assertEquals(d("ẽ"), Lexicon.parse("x\tẽ")["x"])
    }
}
