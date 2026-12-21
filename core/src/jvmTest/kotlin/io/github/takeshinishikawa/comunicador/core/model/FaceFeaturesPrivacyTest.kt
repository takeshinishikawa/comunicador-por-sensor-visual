package io.github.takeshinishikawa.comunicador.core.model

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Guarda de privacidade (AGENTS.md §1, ADR-008): `FaceFeatures` não pode virar serializável nem carregar
 * nada além de escalares. Reflexão da JVM, por isso fica em `jvmTest`.
 */
class FaceFeaturesPrivacyTest {
    private val type = FaceFeatures::class.java

    @Test
    fun isNotSerializable() {
        assertFalse(java.io.Serializable::class.java.isAssignableFrom(type), "FaceFeatures implementa java.io.Serializable")
        val annotations = type.annotations.map { it.annotationClass.qualifiedName.orEmpty() }
        assertTrue(annotations.none { it.contains("Serializable") }, "FaceFeatures anotada como serializável: $annotations")
        // O plugin kotlinx.serialization gera FaceFeatures.$serializer e Companion.serializer().
        assertTrue(type.declaredClasses.none { it.simpleName == "\$serializer" }, "FaceFeatures tem \$serializer")
        val companion = type.declaredClasses.firstOrNull { it.simpleName == "Companion" }
        assertTrue(companion == null || companion.methods.none { it.name == "serializer" }, "Companion.serializer() existe")
    }

    @Test
    fun holdsOnlyScalars() {
        val fields = type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
        val nonScalar = fields.filterNot { it.type.isPrimitive }.map { "${it.name}: ${it.type.name}" }
        assertEquals(emptyList(), nonScalar, "FaceFeatures só pode ter campos escalares")
    }
}
