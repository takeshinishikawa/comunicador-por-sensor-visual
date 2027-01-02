package io.github.takeshinishikawa.comunicador

import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** O manifesto **mesclado** (com o que as dependências pedem) contra AGENTS.md §1 e §2. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManifestTest {
    private val app = RuntimeEnvironment.getApplication()
    private val info = app.packageManager.getPackageInfo(
        app.packageName,
        PackageManager.GET_PERMISSIONS or PackageManager.GET_CONFIGURATIONS or PackageManager.GET_ACTIVITIES,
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

    /** No Android 8 (API 26 e 27) o `.so` do MediaPipe não carrega: falta `aligned_alloc`, que só existe da API 28 em diante. */
    @Test
    fun doesNotInstallWhereTheGazeCannotOpen() {
        val min = app.applicationInfo.minSdkVersion
        assertTrue(min >= 28, "minSdk $min: abaixo do 28 o app instala e o olhar nunca abre")
    }

    /** O ícone, a lista de recentes e a notificação da campainha abrem a vigia; só ela abre a principal. */
    @Test
    fun theIconIsTheGuardInItsOwnProcess() {
        assertEquals(GuardActivity::class.java.name, app.packageManager.getLaunchIntentForPackage(app.packageName)?.component?.className)
        val screens = info.activities.orEmpty().associateBy { it.name }
        val guard = screens.getValue(GuardActivity::class.java.name)
        val main = screens.getValue(MainActivity::class.java.name)
        assertEquals("${app.packageName}:guard", guard.processName)
        assertEquals(ActivityInfo.LAUNCH_MULTIPLE, guard.launchMode)
        assertEquals(app.packageName, main.processName)
        assertEquals(false, main.exported)
        assertEquals(guard.taskAffinity, main.taskAffinity)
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
