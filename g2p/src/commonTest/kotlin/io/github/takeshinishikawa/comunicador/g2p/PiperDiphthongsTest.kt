package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ditongos no formato da voz (clusters do Piper 1.5) e casamento pela chave mais longa no encoder. */
class PiperDiphthongsTest {
    private val synthetic = PiperPhonemeIdMap.fromOnnxJson(SyntheticPiperPhonemeIdMap.ONNX_JSON)

    // Mapa sintético + os 5 clusters do Piper 1.5 (como no .onnx.json real, IDs 161–165).
    private val withClusters = PiperPhonemeIdMap(
        synthetic.symbols.associateWith { synthetic[it]!!.toList() } +
            mapOf("aɪ" to listOf(161), "aʊ" to listOf(162), "ɔɪ" to listOf(163), "eɪ" to listOf(164), "oʊ" to listOf(165)),
    )

    private fun clusters(s: String) = PiperDiphthongs.toVoiceClusters(s, withClusters)

    @Test
    fun codaDiphthongsBecomeClusters() {
        assertEquals("pˈaɪ", clusters("pˈaj"))
        assertEquals("tɾˈoʊsɪ", clusters("tɾˈowsɪ"))
        assertEquals("bɐ̃ɲˈeɪɾʊ", clusters("bɐ̃ɲˈejɾʊ"))
        assertEquals("ʒˈɔjɐ", clusters("ʒˈɔjɐ")) // j antes de vogal = ataque: fica
        assertEquals("aʊs", clusters("aws"))
        assertEquals("ɔkˈeɪ.", clusters("ɔkˈej."))
        assertEquals("mˈaʊ dˈojs", clusters("mˈaw dˈojs")) // "oj" não tem cluster
    }

    @Test
    fun onsetGlidesNasalDiphthongsAndMissingClustersStay() {
        assertEquals("pɾˈajɐ", clusters("pɾˈajɐ"))
        assertEquals("majˈɔɾ", clusters("majˈɔɾ")) // semivogal antes de sílaba tônica com vogal
        assertEquals("mˈẽj̃", clusters("mˈẽj̃"))
        assertEquals("pˈaj̃", clusters("pˈaj̃")) // til depois da semivogal: nasal
        assertEquals("ˈew", clusters("ˈew")) // sem cluster eʊ no mapa
        assertEquals("pˈaj", PiperDiphthongs.toVoiceClusters("pˈaj", synthetic)) // mapa sem clusters: igual
    }

    @Test
    fun encoderMatchesLongestKeyFirst() {
        val encoder = PhonemeIdEncoder(withClusters)
        // ^ _ p _ ˈ _ aɪ _ $
        assertContentEquals(longArrayOf(1, 0, 28, 0, 120, 0, 161, 0, 2), encoder.encode("pˈaɪ").ids)
        // "ɪa" não é cluster: dois símbolos.
        assertContentEquals(longArrayOf(1, 0, 74, 0, 14, 0, 2), encoder.encode("ɪa").ids)
        // Sem clusters no mapa: a e ɪ separados, como antes.
        assertContentEquals(longArrayOf(1, 0, 14, 0, 74, 0, 2), PhonemeIdEncoder(synthetic).encode("aɪ").ids)
        assertEquals(1, synthetic.maxSymbolLength)
        assertEquals(2, withClusters.maxSymbolLength)
    }

    @Test
    fun g2pOutputEncodesWithClustersEndToEnd() {
        val text = PiperDiphthongs.toVoiceClusters(G2p().phonemize("Eu sei, ok? Pouco."), withClusters)
        val ids = PhonemeIdEncoder(withClusters).encode(text)
        assertEquals(0, ids.unknownSymbols)
        assertTrue(164L in ids.ids.toList(), "esperava eɪ (164) em $text")
    }
}
