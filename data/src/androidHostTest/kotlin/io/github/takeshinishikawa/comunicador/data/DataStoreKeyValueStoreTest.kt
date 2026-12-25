package io.github.takeshinishikawa.comunicador.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** O DataStore de verdade, em arquivo. API 35 porque a 36 simulada pede JDK 21, e a CI usa o 17. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataStoreKeyValueStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file: File by lazy { File(folder.root, "teste.preferences_pb") }

    /** Abre, usa e fecha, como um processo que termina: o DataStore só aceita um dono por arquivo. */
    private fun <T> session(block: suspend (KeyValueStore) -> T): T = runBlocking {
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = emptyWhenCorrupt,
            scope = CoroutineScope(Dispatchers.IO + job),
            produceFile = { file },
        )
        block(DataStoreKeyValueStore(dataStore)).also { job.cancelAndJoin() }
    }

    @Test
    fun textsSurviveReopeningAndCanBeErased() {
        session {
            it.write("a", "1")
            it.write("calibration/0", "x")
            it.write("calibration/90", "y")
        }
        session {
            assertEquals("1", it.read("a"))
            assertEquals("y", it.read("calibration/90"))
            assertNull(it.read("b"))
            it.removeByPrefix("calibration/")
            it.write("b", "2")
            it.write("b", null)
        }
        session { store ->
            assertEquals(listOf("1", null, null, null), listOf("a", "b", "calibration/0", "calibration/90").map { store.read(it) })
        }
    }

    @Test
    fun corruptedFileStartsEmptyAndWorksAgain() {
        file.writeBytes(ByteArray(64) { 0xFF.toByte() })
        session {
            assertNull(it.read("a"))
            it.write("a", "1")
        }
        session { assertEquals("1", it.read("a")) }
    }

    @Test
    fun appStoreCanBeOpenedTwiceAndStaysInsideTheApp() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        openKeyValueStore(app).write("a", "1")
        assertEquals("1", openKeyValueStore(app).read("a"))
        assertTrue(File(app.filesDir, "datastore/comunicador.preferences_pb").isFile)
    }
}
