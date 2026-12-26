package io.github.takeshinishikawa.comunicador.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoredBellSessionTest {
    @Test
    fun startSurvivesReopeningUntilItIsErased() = runTest {
        val store = MemoryStore()
        StoredBellSession(store).save(1_766_689_000_123L)
        assertEquals(1_766_689_000_123L, StoredBellSession(store).load())
        StoredBellSession(store).save(null)
        assertNull(StoredBellSession(store).load())
        assertTrue(store.texts.isEmpty())
    }

    @Test
    fun unreadableStartIsNoCall() = runTest {
        listOf("", "abc", "0", "-5", "1.5", "99999999999999999999").forEach {
            assertNull(StoredBellSession(MemoryStore(StoredBellSession.KEY to it)).load(), it)
        }
    }

    @Test
    fun diskFailureNeverThrows() = runTest {
        val session = StoredBellSession(MemoryStore(StoredBellSession.KEY to "5").apply { failReads = true; failWrites = true })
        session.save(1L)
        session.save(null)
        assertNull(session.load())
    }
}
