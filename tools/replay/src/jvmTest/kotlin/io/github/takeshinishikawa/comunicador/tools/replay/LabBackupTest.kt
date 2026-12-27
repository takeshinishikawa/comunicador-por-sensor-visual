package io.github.takeshinishikawa.comunicador.tools.replay

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A gravação só sai do Lab pelo Compartilhar: nem cópia na nuvem nem transferência entre aparelhos (que `allowBackup=false` sozinho
 * não impede no Android 12+). Lê os fontes do `:lab:f0`, que só compila com o SDK; as listas são as do `:app`, provadas no
 * `ManifestTest` dele.
 */
class LabBackupTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    @Test
    fun nothingLeavesByBackupOrDeviceTransfer() {
        val application = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(root, "lab/f0/src/main/AndroidManifest.xml"))
            .getElementsByTagName("application").item(0).attributes
        fun value(name: String) = application.getNamedItem("android:$name")?.nodeValue
        assertEquals("false", value("allowBackup"))
        assertEquals("@xml/data_extraction_rules", value("dataExtractionRules"))
        assertEquals("@xml/full_backup_content", value("fullBackupContent"))
        for (name in listOf("data_extraction_rules.xml", "full_backup_content.xml")) {
            assertEquals(File(root, "app/src/main/res/xml/$name").readText(), File(root, "lab/f0/src/main/res/xml/$name").readText())
        }
    }
}
