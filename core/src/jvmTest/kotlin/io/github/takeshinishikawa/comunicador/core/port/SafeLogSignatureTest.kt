package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Guarda de privacidade: `SafeLog` só pode receber `EventCode` e números; `EventCode` não carrega texto extra. */
class SafeLogSignatureTest {
    private val allowed = setOf(EventCode::class.java, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        Double::class.javaPrimitiveType)

    @Test
    fun safeLogMethodsTakeOnlyEventCodeAndNumbers() {
        // Ignora o `event$default` sintético (valores padrão do Kotlin); vale a assinatura que o código chama.
        val methods = SafeLog::class.java.declaredMethods.filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
        assertTrue(methods.isNotEmpty())
        val bad = methods.flatMap { m -> m.parameterTypes.filterNot { it in allowed }.map { "${m.name}(${it.name})" } }
        assertEquals(emptyList(), bad, "SafeLog aceita tipo proibido")
        methods.forEach { m -> assertTrue(m.parameterTypes.firstOrNull() == EventCode::class.java, "${m.name} sem EventCode") }
    }

    @Test
    fun eventCodeHoldsOnlyNumbers() {
        val fields = EventCode::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        assertEquals(listOf("code: int"), fields.map { "${it.name}: ${it.type.name}" })
    }
}
