package io.github.takeshinishikawa.comunicador.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * O `:app` não empacota a biblioteca nativa do ONNX Runtime: tocar numa classe dele derrubaria a fala. Segue, no
 * bytecode, toda classe do projeto alcançável a partir da cadeia que o app usa.
 */
class ChainWithoutOnnxTest {
    @Test
    fun systemVoiceAndTextWithBeepNeverReachOnnx() {
        val chain = reachableFrom("SpeechOrchestrator", "SystemTtsEngine", "TextBeepEngine", "SystemVoicePolicyKt")
        assertTrue(chain.size > 10, "alcançou só $chain")
        assertEquals(emptyList(), chain.filterValues { ONNX in it }.keys.toList())
    }

    @Test
    fun theScanSeesOnnxInTheEmbeddedEngine() {
        assertTrue(reachableFrom("OnnxPiperEngine").values.any { ONNX in it })
    }

    /** Classe → texto do .class dela (os nomes que ela cita estão ali em ASCII). */
    private fun reachableFrom(vararg names: String): Map<String, String> {
        val found = mutableMapOf<String, String>()
        val queue = ArrayDeque(names.map { "$PROJECT/voice/$it" })
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            if (name in found) continue
            val bytes = javaClass.classLoader!!.getResourceAsStream("$name.class")?.use { it.readBytes() } ?: continue
            val text = bytes.toString(Charsets.ISO_8859_1)
            found[name] = text
            queue += OWN_CLASS.findAll(text).map { it.value }
        }
        return found
    }

    private companion object {
        const val PROJECT = "io/github/takeshinishikawa/comunicador"
        const val ONNX = "ai/onnxruntime"
        val OWN_CLASS = Regex("$PROJECT/[A-Za-z0-9_/\$]+")
    }
}
