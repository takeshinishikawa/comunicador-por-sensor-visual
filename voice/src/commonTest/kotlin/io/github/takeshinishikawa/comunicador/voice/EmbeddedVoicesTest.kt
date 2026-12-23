package io.github.takeshinishikawa.comunicador.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmbeddedVoicesTest {
    @Test
    fun idsAndModelAssetsAreUnique() {
        assertEquals(EmbeddedVoices.ALL.size, EmbeddedVoices.ALL.map { it.id }.toSet().size)
        assertEquals(EmbeddedVoices.ALL.size, EmbeddedVoices.ALL.map { it.modelAsset }.toSet().size)
    }

    @Test
    fun assetNamesMatchTheLabBuild() {
        // Contrato com lab/f0/build.gradle.kts (assets gerados no build).
        assertEquals("pt_BR-faber-medium.onnx", EmbeddedVoices.FABER_FP32.modelAsset)
        assertEquals("pt_BR-faber-medium.int8.onnx", EmbeddedVoices.FABER_INT8.modelAsset)
        assertEquals("pt_BR-cadu-medium.int8.onnx", EmbeddedVoices.CADU_INT8.modelAsset)
        assertEquals("pt_BR-jeff-medium.int8.onnx", EmbeddedVoices.JEFF_INT8.modelAsset)
        assertEquals("pt_BR-cadu-medium.onnx.json", EmbeddedVoices.CADU_INT8.configAsset)
        assertEquals("pt_BR-jeff-medium.MODEL_CARD.txt", EmbeddedVoices.JEFF_INT8.modelCardAsset)
        // .onnx no fim: o build marca "onnx" como sem compressão (o motor mapeia o asset direto do APK).
        assertTrue(EmbeddedVoices.ALL.all { it.modelAsset.endsWith(".onnx") })
    }

    @Test
    fun unknownIdFallsBackToDefault() {
        assertEquals(EmbeddedVoices.DEFAULT, EmbeddedVoices.byId(null))
        assertEquals(EmbeddedVoices.DEFAULT, EmbeddedVoices.byId("nao-existe"))
        assertEquals(EmbeddedVoices.CADU_INT8, EmbeddedVoices.byId("cadu-int8"))
        assertEquals(EmbeddedVoices.FABER_FP32, EmbeddedVoices.DEFAULT)
    }
}
