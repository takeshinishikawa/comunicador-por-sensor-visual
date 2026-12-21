package io.github.takeshinishikawa.comunicador.g2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TK-054: o G2P é próprio e não tem dependências externas. O classpath de compilação do código principal de `:g2p`
 * (passado pelo build) só pode ter `:core`, o que `:core` expõe (`kotlinx-coroutines-core`) e a stdlib do Kotlin.
 * Falha se alguém acrescentar qualquer outra biblioteca ao `commonMain`/`jvmMain` de `:g2p`.
 */
class G2pDependencyGuardTest {
    private val allowedJars = listOf(
        Regex("kotlin-stdlib(-common|-jdk\\d+)?-[\\d.]+.*\\.jar"),
        Regex("annotations-[\\d.]+\\.jar"), // org.jetbrains:annotations, transitiva da stdlib
        Regex("kotlinx-coroutines-core(-jvm)?-[\\d.]+.*\\.jar"), // api de :core (portas)
    )

    @Test
    fun mainCompileClasspathHasNoExternalDependency() {
        val raw = System.getProperty("g2p.mainCompileClasspath")
        assertNotNull(raw, "rode pelo Gradle (:g2p:jvmTest)")
        val entries = raw.split('|').filter { it.isNotBlank() }
        assertTrue(entries.any { "/core/build/" in it }, "esperava :core no classpath: $entries")
        val bad = entries.filterNot { e -> "/core/build/" in e || allowedJars.any { it.matches(e.substringAfterLast('/')) } }
        assertEquals(emptyList(), bad, ":g2p ganhou dependência externa")
    }
}
