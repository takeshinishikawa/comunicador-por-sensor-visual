package io.github.takeshinishikawa.comunicador

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import kotlin.test.Test
import kotlin.test.assertEquals

/** O manifesto **mesclado** (com o que as dependências pedem) contra AGENTS.md §1 e §2. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManifestTest {
    private val app = RuntimeEnvironment.getApplication()
    private val info = app.packageManager.getPackageInfo(
        app.packageName,
        PackageManager.GET_PERMISSIONS or PackageManager.GET_CONFIGURATIONS,
    )

    @Test
    fun asksOnlyForTheFourAllowedPermissions() {
        val own = "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" // interna do androidx.core
        assertEquals(
            setOf("CAMERA", "VIBRATE", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MEDIA_PLAYBACK").map { "android.permission.$it" }.toSet(),
            info.requestedPermissions.orEmpty().toSet() - own,
        )
    }

    @Test
    fun backupIsOffAndBothRuleFilesExcludeEveryDomain() {
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        assertEquals(mapOf("full-backup-content" to DOMAINS), excluded(R.xml.full_backup_content))
        assertEquals(mapOf("cloud-backup" to DOMAINS, "device-transfer" to DOMAINS), excluded(R.xml.data_extraction_rules))
    }

    /** Seção do arquivo → domínios excluídos por inteiro. Um `<include>` apareceria como seção e reprovaria. */
    private fun excluded(xml: Int): Map<String, Set<String>> {
        val sections = mutableMapOf<String, Set<String>>()
        var section = ""
        val parser = app.resources.getXml(xml)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "data-extraction-rules" -> Unit
                "exclude" -> {
                    assertEquals(".", parser.getAttributeValue(null, "path"))
                    sections[section] = sections.getValue(section) + parser.getAttributeValue(null, "domain")
                }
                else -> {
                    section = parser.name
                    sections[section] = emptySet()
                }
            }
        }
        return sections
    }

    private companion object {
        val DOMAINS = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
    }
}
