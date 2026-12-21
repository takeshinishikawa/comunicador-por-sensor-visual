package io.github.takeshinishikawa.comunicador.g2p

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PhonemeIdEncoderTest {
    private val map = PiperPhonemeIdMap.fromOnnxJson(SyntheticPiperPhonemeIdMap.ONNX_JSON)

    private class RecordingLog : SafeLog {
        val events = mutableListOf<Triple<EventCode, Long, Long>>()
        override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) { events += Triple(code, v1, v2) }
    }

    @Test
    fun readsPhonemeIdMapFromOnnxJson() {
        assertEquals(154, map.symbols.size)
        assertContentEquals(intArrayOf(0), map["_"])
        assertContentEquals(intArrayOf(1), map["^"])
        assertContentEquals(intArrayOf(2), map["$"])
        assertContentEquals(intArrayOf(3), map[" "])
        assertContentEquals(intArrayOf(141), map["\u0303"])
        assertContentEquals(intArrayOf(150), map["\""])
    }

    @Test
    fun encodesWithBosPadEos() {
        // "kˈa": ^ _ k _ ˈ _ a _ $
        val e = PhonemeIdEncoder(map).encode("kˈa")
        assertContentEquals(longArrayOf(1, 0, 23, 0, 120, 0, 14, 0, 2), e.ids)
        assertEquals(0, e.unknownSymbols)
        assertContentEquals(longArrayOf(1, 0, 2), PhonemeIdEncoder(map).encode("").ids)
    }

    @Test
    fun isDeterministic() {
        val text = G2p().phonemize("Olá! Eu quero água, por favor. Obrigado.")
        val a = PhonemeIdEncoder(map).encode(text).ids
        val b = PhonemeIdEncoder(PiperPhonemeIdMap.fromOnnxJson(SyntheticPiperPhonemeIdMap.ONNX_JSON)).encode(text).ids
        assertContentEquals(a, b)
    }

    @Test
    fun unknownSymbolBecomesEventNotException() {
        val log = RecordingLog()
        val e = PhonemeIdEncoder(map, log).encode("a\u02E5b") // ˥ (tom) não existe no mapa
        assertEquals(1, e.unknownSymbols)
        assertContentEquals(longArrayOf(1, 0, 14, 0, 15, 0, 2), e.ids)
        assertEquals(listOf(Triple(EventCode.G2P_UNKNOWN_PHONEME, 0x2E5L, 1L)), log.events)
        assertEquals(1, PhonemeIdEncoder(map).encode("😀").unknownSymbols) // par substituto = 1 símbolo
    }

    @Test
    fun unknownSymbolEventIsEmittedOncePerSymbol() {
        val log = RecordingLog()
        val e = PhonemeIdEncoder(map, log).encode("a\u02E5b\u02E5\u02E9")
        assertEquals(3, e.unknownSymbols) // todas as ocorrências contam como descartadas…
        // …mas o evento sai uma vez por símbolo distinto, com a 1ª posição.
        assertEquals(listOf(Triple(EventCode.G2P_UNKNOWN_PHONEME, 0x2E5L, 1L), Triple(EventCode.G2P_UNKNOWN_PHONEME, 0x2E9L, 4L)), log.events)
    }

    @Test
    fun nfcAndNfdInputGiveSameIds() {
        // Mapa sintético só tem o til combinante: ã composto vira a + U+0303.
        val enc = PhonemeIdEncoder(map)
        assertContentEquals(enc.encode("ma\u0303w").ids, enc.encode("mãw").ids)
        assertContentEquals(longArrayOf(1, 0, 25, 0, 14, 0, 141, 0, 2), enc.encode("mã").ids)
        // Mapa com a forma composta: a + U+0303 é recomposto (NFC) e usa o ID de ã.
        val composedMap = PiperPhonemeIdMap(mapOf("_" to listOf(0), "^" to listOf(1), "$" to listOf(2), "a" to listOf(5), "ã" to listOf(9)))
        val e = PhonemeIdEncoder(composedMap).encode("a\u0303a")
        assertContentEquals(longArrayOf(1, 0, 9, 0, 5, 0, 2), e.ids)
        assertEquals(0, e.unknownSymbols)
    }

    @Test
    fun everySymbolTheG2pEmitsIsInTheModelMap() {
        val log = RecordingLog()
        val enc = PhonemeIdEncoder(map, log)
        val lexiconText = G2pData.LEXICON_PT_BR.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }
            .joinToString(" ") { it.substringBefore('\t') }
        enc.encode(G2p().phonemize("$lexiconText. Tenho 123 anos, sr. Silva? INSS, SUS; ok: até amanhã!"))
        assertEquals(emptyList(), log.events)
    }

    @Test
    fun malformedConfigFails() {
        assertFailsWith<IllegalArgumentException> { PiperPhonemeIdMap.fromOnnxJson("""{"phoneme_id_map": {"_": [0]}}""") }
        assertFailsWith<IllegalArgumentException> { PiperPhonemeIdMap.fromOnnxJson("""{"phoneme_type": "text", "phoneme_id_map": {}}""") }
        assertFailsWith<IllegalArgumentException> { PiperPhonemeIdMap.fromOnnxJson("""{"phoneme_id_map": {"_": [0], "^": [1], "$": ["x"]}}""") }
        assertFailsWith<IllegalArgumentException> { PiperPhonemeIdMap.fromOnnxJson("[1, 2") }
        val ok = PiperPhonemeIdMap.fromOnnxJson("""{"audio": {"sample_rate": 22050, "x": 1.5e3, "ok": true, "n": null},
            "phoneme_id_map": {"_": [0], "^": [1], "$": [2], "\u00e3": [7, 8]}}""")
        assertContentEquals(intArrayOf(7, 8), ok["ã"])
        assertTrue("ã" in ok.symbols)
    }
}
