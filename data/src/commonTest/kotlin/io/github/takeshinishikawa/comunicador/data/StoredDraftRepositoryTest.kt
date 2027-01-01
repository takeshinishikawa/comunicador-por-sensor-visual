package io.github.takeshinishikawa.comunicador.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StoredDraftRepositoryTest {
    private var now = 1_798_000_000_000L
    private val store = MemoryStore()
    private fun open() = StoredDraftRepository(store) { now }

    @Test
    fun theTextComesBackAsItWasAndEmptyErasesIt() = runTest {
        for (text in listOf("quero agu", "não ", "a;b#c ")) {
            open().save(text)
            assertEquals(text, open().load())
        }
        open().save("")
        assertTrue(store.texts.isEmpty())
        assertEquals("", open().load())
    }

    @Test
    fun anOldTextIsErasedAndNotShown() = runTest {
        open().save("dor")
        now += StoredDraftRepository.MAX_AGE_MILLIS - 1
        assertEquals("dor", open().load())
        now += 1
        assertEquals("", open().load())
        assertTrue(store.texts.isEmpty())
        open().save("dor")
        now -= StoredDraftRepository.MAX_AGE_MILLIS // o relógio voltou: não pode valer para sempre
        assertEquals("", open().load())
        assertTrue(store.texts.isEmpty())
    }

    @Test
    fun anotherFormatIsErased() = runTest {
        for (text in listOf("", "dor", "1;dor#", "1;x;dor#", "2;$now;dor#", "1;$now;dor")) {
            store.texts[StoredDraftRepository.KEY] = text
            assertEquals("", open().load(), text)
            assertTrue(store.texts.isEmpty(), text)
        }
    }

    @Test
    fun diskFailureNeverThrows() = runTest {
        open().save("dor")
        store.failReads = true
        store.failWrites = true
        assertEquals("", open().load())
        open().save("")
        store.failReads = false
        assertEquals("dor", open().load())
    }
}
