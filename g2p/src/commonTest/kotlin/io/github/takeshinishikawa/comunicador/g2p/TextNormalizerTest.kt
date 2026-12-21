package io.github.takeshinishikawa.comunicador.g2p

import io.github.takeshinishikawa.comunicador.g2p.Token.Punct
import io.github.takeshinishikawa.comunicador.g2p.Token.Word
import kotlin.test.Test
import kotlin.test.assertEquals

class TextNormalizerTest {
    private fun words(text: String) = TextNormalizer.normalize(text).joinToString(" ") {
        when (it) {
            is Word -> if (it.spell) it.text.uppercase() else it.text
            is Punct -> it.symbol.toString()
        }
    }

    @Test
    fun lowercaseAndPunctuation() {
        assertEquals("olá , tudo bem ?", words("Olá, Tudo bem?"))
        assertEquals("quero água .", words("Quero água..."))
        assertEquals("guarda chuva", words("guarda-chuva"))
        assertEquals("d água", words("d'água"))
        assertEquals("oi !", words("\"Oi\" (!!) 😀"))
    }

    @Test
    fun numbersUpTo999() {
        val expected = mapOf(
            0 to "zero", 1 to "um", 10 to "dez", 16 to "dezesseis", 20 to "vinte", 21 to "vinte e um",
            99 to "noventa e nove", 100 to "cem", 101 to "cento e um", 110 to "cento e dez", 115 to "cento e quinze",
            200 to "duzentos", 345 to "trezentos e quarenta e cinco", 500 to "quinhentos", 999 to "novecentos e noventa e nove",
        )
        expected.forEach { (n, text) -> assertEquals(text, NumberWords.cardinal(n), "$n") }
        assertEquals("tenho vinte e três anos", words("Tenho 23 anos"))
        assertEquals("um dois três quatro", words("1234"))
        assertEquals("zero zero sete", words("007"))
        assertEquals("três vírgula cinco", words("3,5"))
        assertEquals("cinquenta por cento", words("50%"))
    }

    @Test
    fun abbreviations() {
        assertEquals("senhor joão e doutora ana", words("Sr. João e Dra. Ana"))
        assertEquals("senhora maria , professor zé", words("sra. Maria, Prof. Zé"))
        assertEquals("arroz , feijão etcétera .", words("arroz, feijão etc."))
        assertEquals("quarto número dez", words("quarto nº 10"))
        assertEquals("avenida paulista", words("Av. Paulista"))
        assertEquals("o sr de bigode", words("o sr de bigode")) // sem ponto: não é abreviação
    }

    @Test
    fun acronymsAreMarkedOnlyWhenAllCaps2To4Letters() {
        assertEquals("o SUS e o INSS", words("o SUS e o INSS"))
        assertEquals("a ufrgsp", words("A UFRGSP")) // 6 letras: não soletra
        assertEquals("a casa", words("A Casa"))
        assertEquals("quero água agora", words("QUERO ÁGUA AGORA")) // tudo em maiúsculas = ênfase
        assertEquals("olá , TUDO bem", words("Olá, TUDO bem")) // limitação documentada: o léxico corrige
    }

    @Test
    fun decomposedAccentsAreComposed() {
        assertEquals("ação", TextNormalizer.compose("ac\u0327a\u0303o"))
        assertEquals(listOf(Word("você")), TextNormalizer.normalize("voce\u0302"))
        assertEquals(listOf(Word("x")), TextNormalizer.normalize("º x ª"))
    }
}
