package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StoredCalibrationRepositoryTest {
    private val portrait = CalibrationKey(0, 480, 640)
    private val landscape = CalibrationKey(90, 640, 480)
    private val value = StoredCalibration(3, listOf(0.125f, -1.5e-7f, Float.NaN, 3.4e38f, 0.1f))
    private val other = StoredCalibration(3, listOf(9f))

    @Test
    fun eachKeyKeepsItsExactNumbersAfterReopening() = runTest {
        val store = MemoryStore()
        StoredCalibrationRepository(store).apply {
            save(portrait, value)
            save(landscape, other)
        }
        val reopened = StoredCalibrationRepository(store)
        assertEquals(value, reopened.load(portrait))
        assertEquals(other, reopened.load(landscape))
        assertNull(reopened.load(portrait.copy(frameWidth = 481)))
        assertNull(reopened.load(portrait.copy(rotationDegrees = 180)))
    }

    @Test
    fun largestAllowedCalibrationFits() = runTest {
        val largest = StoredCalibration(1, List(StoredCalibration.MAX_VALUES) { it / 7f })
        assertEquals(largest, CalibrationCodec.decode(CalibrationCodec.encode(largest)))
    }

    @Test
    fun unreadableTextIsNoCalibration() = runTest {
        val good = CalibrationCodec.encode(value)
        val bad = listOf(
            "", "#", "lixo", good.dropLast(1), good.dropLast(4), "2" + good.drop(1),
            "1;0;1;1.0#", "1;3;2;1.0#", "1;3;1;1.0,2.0#", "1;3;1;abc#", "1;3;0;#", "1;3;1;Infinity#", "1;3;1;1e99#",
            "1;x;1;1.0#", "1;3;1#", "1;3;1;1.0;5#", "1;3;65;${List(65) { "1.0" }.joinToString(",")}#",
        )
        bad.forEach { text ->
            val store = MemoryStore(CalibrationCodec.key(portrait) to text)
            assertNull(StoredCalibrationRepository(store).load(portrait), text)
        }
        val store = MemoryStore(CalibrationCodec.key(portrait) to good)
        assertNotNull(StoredCalibrationRepository(store).load(portrait))
        assertNull(StoredCalibrationRepository(store.apply { failReads = true }).load(portrait))
    }

    @Test
    fun failedWriteKeepsTheNewCalibrationInMemory() = runTest {
        val store = MemoryStore(CalibrationCodec.key(portrait) to CalibrationCodec.encode(other)).apply { failWrites = true }
        val repository = StoredCalibrationRepository(store)
        repository.save(portrait, value)
        assertEquals(value, repository.load(portrait))
    }

    @Test
    fun clearAllErasesEveryCalibrationAndNothingElse() = runTest {
        val store = MemoryStore("settings" to "1#")
        val repository = StoredCalibrationRepository(store)
        repository.save(portrait, value)
        repository.save(landscape, other)
        repository.clearAll()
        assertNull(repository.load(portrait))
        assertNull(repository.load(landscape))
        assertEquals(setOf("settings"), store.texts.keys)

        repository.save(portrait, other) // calibrar de novo continua valendo
        assertEquals(other, StoredCalibrationRepository(store).load(portrait))
    }

    @Test
    fun clearedCalibrationDoesNotComeBackWhenTheDiskFails() = runTest {
        val store = MemoryStore()
        val repository = StoredCalibrationRepository(store)
        repository.save(portrait, value)
        store.failWrites = true
        repository.clearAll()
        assertNull(repository.load(portrait))
    }

    @Test
    fun loadStartedBeforeClearAllDoesNotBringTheOldValueBack() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore(CalibrationCodec.key(portrait) to CalibrationCodec.encode(value)).apply { readGate = gate }
        val repository = StoredCalibrationRepository(store)
        val load = async { repository.load(portrait) }
        runCurrent()
        val clear = launch { repository.clearAll() }
        runCurrent()
        gate.complete(Unit)
        load.await()
        clear.join()
        assertNull(repository.load(portrait))
        assertTrue(store.texts.isEmpty())
    }

    @Test
    fun cancellingTheCallerIsNotTreatedAsADiskFailure() = runTest {
        val repository = StoredCalibrationRepository(MemoryStore().apply { readGate = CompletableDeferred() })
        var continued = false
        val load = launch {
            repository.load(portrait)
            continued = true
        }
        runCurrent()
        load.cancelAndJoin()
        assertFalse(continued)
    }
}
