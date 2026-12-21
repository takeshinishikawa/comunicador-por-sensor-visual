package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Uma regra por teste, com pares mínimos (palavras que só diferem no ponto da regra). Saída das REGRAS: `e`/`o` tônicos
 * sem acento saem fechados; os abertos reais vêm do léxico (TK-056), anotados como "léxico".
 */
class RuleTranscriberTest {
    private fun check(vararg pairs: Pair<String, String>) {
        val bad = pairs.mapNotNull { (w, e) -> RuleTranscriber.transcribe(w).let { if (it != PhonemeText.decompose(e)) "$w: esperado $e, saiu $it" else null } }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun stressFromGraphicAccent() = check(
        "sabia" to "sabˈiɐ", "sábia" to "sˈabiɐ", "sabiá" to "sabiˈa",
        "secretaria" to "sekɾetaɾˈiɐ", "secretária" to "sekɾetˈaɾiɐ",
        "avô" to "avˈo", "avó" to "avˈɔ", "pais" to "pˈajs", "país" to "paˈis",
        "órfão" to "ˈɔɾfɐ̃ʊ̃",
    )

    @Test
    fun stressFromEndingOxytoneVsParoxytone() = check(
        "casa" to "kˈazɐ", "casas" to "kˈazɐs", "falam" to "fˈalɐ̃ʊ̃", "homem" to "ˈõmẽj̃", "jovens" to "ʒˈovẽj̃s",
        "falar" to "falˈaɾ", "papel" to "papˈew" /* real: [ɛ], vem do léxico */, "feliz" to "felˈis", "tupi" to "tupˈi",
        "urubu" to "uɾubˈu", "jardim" to "ʒaɾdʒˈĩ", "bombom" to "bõbˈõ", "atum" to "atˈũ",
    )

    @Test
    fun nasalVowelsAndDiphthongs() = check(
        "lã" to "lˈɐ̃", "lá" to "lˈa", "pão" to "pˈɐ̃ʊ̃", "pau" to "pˈaw", "mãe" to "mˈɐ̃j̃", "mais" to "mˈajs",
        "põe" to "pˈõj̃", "pôs" to "pˈos", "canto" to "kˈɐ̃tʊ", "cato" to "kˈatʊ", "tempo" to "tˈẽpʊ",
        "cinco" to "sˈĩkʊ", "ponte" to "pˈõtʃɪ", "mundo" to "mˈũdʊ", "cama" to "kˈɐ̃mɐ", "cara" to "kˈaɾɐ",
        "bem" to "bˈẽj̃", "ainda" to "aˈĩdɐ", "rainha" to "xaˈĩɲɐ",
    )

    @Test
    fun digraphs() = check(
        "chá" to "ʃˈa", "já" to "ʒˈa", "malha" to "mˈaʎɐ", "mala" to "mˈalɐ", "manha" to "mˈɐ̃ɲɐ", "mana" to "mˈɐ̃nɐ",
        "carro" to "kˈaxʊ", "caro" to "kˈaɾʊ", "passo" to "pˈasʊ", "paço" to "pˈasʊ", "queijo" to "kˈejʒʊ",
        "quatro" to "kwˈatɾʊ", "guerra" to "ɡˈexɐ", "água" to "ˈaɡwɐ", "gelo" to "ʒˈelʊ", "gato" to "ɡˈatʊ",
        "nascer" to "nasˈeɾ", "cedo" to "sˈedʊ", "cola" to "kˈolɐ" /* real: [ɔ], léxico */, "linguiça" to "lĩɡˈisɐ",
        "lingüiça" to "lĩɡwˈisɐ",
    )

    @Test
    fun intervocalicSAndCodaVoicing() = check(
        "casa" to "kˈazɐ", "cassa" to "kˈasɐ", "caça" to "kˈasɐ", "pensar" to "pẽsˈaɾ", "sapo" to "sˈapʊ",
        "mesmo" to "mˈezmʊ", "festa" to "fˈestɐ" /* real: [ɛ], léxico */, "zero" to "zˈeɾʊ", "vez" to "vˈes", "rapaz" to "xapˈas",
    )

    @Test
    fun strongAndWeakR() = check(
        "rato" to "xˈatʊ", "caro" to "kˈaɾʊ", "carro" to "kˈaxʊ", "honra" to "ˈõxɐ", "israel" to "izxaˈew" /* real: [ɛ], léxico */,
        "prato" to "pɾˈatʊ", "porta" to "pˈoɾtɐ" /* real: [ɔ], léxico */, "mar" to "mˈaɾ",
    )

    @Test
    fun codaLBecomesW() = check(
        "mal" to "mˈaw", "mau" to "mˈaw", "alto" to "ˈawtʊ", "brasil" to "bɾazˈiw", "lado" to "lˈadʊ", "bloco" to "blˈokʊ",
    )

    @Test
    fun palatalizationOfTAndDBeforeI() = check(
        "tia" to "tʃˈiɐ", "tua" to "tˈuɐ", "dia" to "dʒˈiɐ", "dá" to "dˈa", "noite" to "nˈojtʃɪ", "verde" to "vˈeɾdʒɪ",
        "tatu" to "tatˈu", "cidade" to "sidˈadʒɪ", "dente" to "dˈẽtʃɪ",
    )

    @Test
    fun finalUnstressedVowelsAndClitics() = check(
        "gato" to "ɡˈatʊ", "gatos" to "ɡˈatʊs", "leite" to "lˈejtʃɪ", "de" to "dʒɪ", "que" to "kɪ", "o" to "ʊ", "a" to "ɐ",
        "em" to "ẽj̃", "com" to "kõ", "por" to "poɾ", "um" to "ˈũ",
    )

    @Test
    fun xRules() = check("exame" to "ezˈɐ̃mɪ", "explicar" to "esplikˈaɾ", "xícara" to "ʃˈikaɾɐ", "caixa" to "kˈajʃɐ",
        "exceção" to "esesˈɐ̃ʊ̃")

    @Test
    fun hiatusFixesFoundByRegression() = check(
        "caiu" to "kaˈiw", "saiu" to "saˈiw", "pai" to "pˈaj", "bahia" to "baˈiɐ", "baia" to "bˈajɐ",
        "vídeo" to "vˈidʒiʊ", "óleo" to "ˈɔliʊ", "áreas" to "ˈaɾiɐs", "passeio" to "pasˈejʊ",
    )

    @Test
    fun outputStaysInsideModelInventory() {
        val used = "aɐeɛiɪoɔuʊjwpbtdkɡfvszʃʒmnɲlʎɾxˈ\u0303"
        used.forEach { assertTrue("\"$it\":" in PiperInventoryFixture.FABER_MEDIUM_ONNX_JSON, "símbolo $it fora do mapa") }
        val words = "olá eu quero água agora por favor obrigado banheiro dor cansado sim não talvez família ninguém " +
            "exceção lingüiça brasil rainha órfão homens"
        for (w in words.split(' ')) {
            val out = RuleTranscriber.transcribe(w)
            assertTrue(out.all { it in used }, "$w → $out tem símbolo fora do inventário")
        }
    }
}
