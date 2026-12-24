package io.github.takeshinishikawa.comunicador.voice

import io.github.takeshinishikawa.comunicador.g2p.Lexicon
import io.github.takeshinishikawa.comunicador.g2p.G2p
import io.github.takeshinishikawa.comunicador.g2p.PiperVoiceConfig
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PiperFrontendTest {
    // Mapa mínimo no formato do .onnx.json (ids do mapa padrão do Piper para estes símbolos).
    private val config = PiperVoiceConfig.fromOnnxJson(
        """
        {"audio": {"sample_rate": 22050},
         "inference": {"noise_scale": 0.667, "length_scale": 1.1, "noise_w": 0.8},
         "num_speakers": 1, "phoneme_type": "espeak",
         "phoneme_id_map": {"_": [0], "^": [1], "${'$'}": [2], " ": [3], "!": [4], ",": [8], ".": [10], "?": [13],
           "a": [14], "i": [21], "m": [25], "s": [31], "ˈ": [120]}}
        """.trimIndent(),
    )
    private val frontend = PiperFrontend(config, G2p(Lexicon.EMPTY))

    @Test
    fun tensorsFollowPiperLayoutAndVoiceScales() {
        val t = frontend.encode("sˈim.")
        // ^ _ s _ ˈ _ i _ m _ . _ $
        assertContentEquals(longArrayOf(1, 0, 31, 0, 120, 0, 21, 0, 25, 0, 10, 0, 2), t.ids)
        assertContentEquals(longArrayOf(1, 13), t.inputShape)
        assertContentEquals(longArrayOf(13), t.inputLengths)
        assertContentEquals(floatArrayOf(0.667f, 1.1f, 0.8f), t.scales)
        assertEquals(0, t.unknownSymbols)
    }

    @Test
    fun speechRateDividesOnlyTheLengthScale() {
        val t = frontend.encode("sˈim.", rate = 1.25f)
        assertContentEquals(floatArrayOf(0.667f, 1.1f / 1.25f, 0.8f), t.scales)
        assertContentEquals(frontend.encode("sˈim.").ids, t.ids)
        frontend.sentences("Sim. Sim!", rate = 2f).forEach { assertEquals(0.55f, it.scales[1]) }
        assertFailsWith<IllegalArgumentException> { frontend.encode("sˈim.", rate = 0f) }
    }

    @Test
    fun unknownSymbolsAreCountedNotFatal() {
        val t = frontend.encode("sˈɐ̃w")
        assertTrue(t.unknownSymbols >= 2)
        assertEquals(1L, t.ids.first())
        assertEquals(2L, t.ids.last())
    }

    @Test
    fun splitsSentencesKeepingPunctuation() {
        assertEquals(listOf("sˈĩ.", "nˈɐ̃w!", "ˈe ʒˈa?!"), PiperFrontend.splitSentences("sˈĩ. nˈɐ̃w! ˈe ʒˈa?!"))
        assertEquals(listOf("ˈa, ˈi"), PiperFrontend.splitSentences("ˈa, ˈi"))
        assertEquals(listOf("ˈa..."), PiperFrontend.splitSentences("ˈa... ."))
        assertEquals(emptyList(), PiperFrontend.splitSentences("  ?! "))
    }

    @Test
    fun textBecomesOneTensorPerSentence() {
        val sentences = frontend.sentences("Sim. Sim!")
        assertEquals(2, sentences.size)
        sentences.forEach {
            assertEquals(1L, it.ids.first())
            assertEquals(2L, it.ids.last())
        }
    }

    @Test
    fun diphthongsUseVoiceClustersWhenTheMapHasThem() {
        // Mapa com o cluster "aɪ" do Piper 1.5 (ID 161 no exemplo): "pai" vira p, ˈ, aɪ — um ID para o ditongo.
        val withClusters = PiperVoiceConfig.fromOnnxJson(
            """
            {"audio": {"sample_rate": 22050}, "phoneme_type": "espeak",
             "phoneme_id_map": {"_": [0], "^": [1], "${'$'}": [2], " ": [3], "a": [14], "j": [22], "p": [28],
               "ɪ": [74], "ˈ": [120], "aɪ": [161]}}
            """.trimIndent(),
        )
        val f = PiperFrontend(withClusters, G2p(Lexicon.parse("pai\tpˈaj")))
        assertEquals("pˈaɪ", f.phonemize("pai"))
        assertContentEquals(longArrayOf(1, 0, 28, 0, 120, 0, 161, 0, 2), f.sentences("pai").single().ids)
        // Mapa sem clusters: fica a notação do G2P.
        assertEquals("sˈi", PiperFrontend(config, G2p(Lexicon.parse("si\tsˈi"))).phonemize("si"))
    }
}

