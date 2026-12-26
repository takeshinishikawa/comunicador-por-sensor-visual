package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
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

@OptIn(ExperimentalCoroutinesApi::class)
class StoredLearnedWordsRepositoryTest {
    private val key = StoredLearnedWordsRepository.KEY
    private val words = LearnedWords(
        mapOf("você" to 3, "ar-condicionado" to 1),
        mapOf(LearnedWords.START to mapOf("você" to 2), "você" to mapOf("ar-condicionado" to 1, "você" to 1)),
    )

    @Test
    fun countsAndTheirOrderSurviveReopening() = runTest {
        val store = MemoryStore()
        StoredLearnedWordsRepository(store).save(words)
        val read = assertNotNull(StoredLearnedWordsRepository(store).load())
        assertEquals(words, read)
        assertEquals(words.words.keys.toList(), read.words.keys.toList()) // o desempate do "menos usado" depende dela
        assertEquals("1;você=3,ar-condicionado=1;^>você=2,você>ar-condicionado=1,você>você=1#", store.texts[key])
    }

    @Test
    fun largestAllowedAndEmptyFit() {
        val largest = LearnedWords(
            (1..LearnedWords.MAX_WORDS).associate { "p" + "a".repeat(it) to it },
            mapOf("x" to (1..LearnedWords.MAX_PAIRS).associate { "p" + "a".repeat(it) to it }),
        )
        listOf(largest, LearnedWords()).forEach { assertEquals(it, LearnedWordsCodec.decode(LearnedWordsCodec.encode(it))) }
    }

    @Test
    fun unreadableTextIsEmpty() = runTest {
        val good = LearnedWordsCodec.encode(words)
        val bad = listOf(
            "", "#", "lixo", good.dropLast(1), good.dropLast(5), "2" + good.drop(1), "1;a=1#", "1;a=1;;#", "1;a;#", "1;a=x;#", "1;a=0;#",
            "1;a=-1;#", "1;=1;#", "1;a=1,;#", "1;a=99999999999;#", "1;;a>b#", "1;;>b=1#", "1;;a>=1#", "1;;a>b=0#",
            "1;" + (0..LearnedWords.MAX_WORDS).joinToString(",") { "a$it=1" } + ";#",
        )
        bad.forEach { text ->
            assertNull(LearnedWordsCodec.decode(text), text.take(20))
            assertEquals(LearnedWords(), StoredLearnedWordsRepository(MemoryStore(key to text)).load())
        }
        assertNotNull(LearnedWordsCodec.decode(good))
    }

    @Test
    fun aReadThatFailsNowIsNotEmptyAndTheNextOneFindsTheWords() = runTest {
        val store = MemoryStore(key to LearnedWordsCodec.encode(words)).apply { failReads = true }
        val repository = StoredLearnedWordsRepository(store)
        assertNull(repository.load(), "vazio aqui faria quem chama gravar por cima")
        store.failReads = false
        assertEquals(words, repository.load())
        assertEquals(LearnedWords(), StoredLearnedWordsRepository(MemoryStore()).load(), "sem nada gravado é vazio, e pode gravar")
    }

    @Test
    fun wordThatWouldBreakTheFormatIsLeftOutAlone() {
        val odd = LearnedWords(mapOf("a,b" to 1, "c;#" to 1, "sol" to 2), mapOf("a>b" to mapOf("sol" to 1), "sol" to mapOf("x=y" to 1, "lua" to 1)))
        assertEquals(
            LearnedWords(mapOf("sol" to 2), mapOf("sol" to mapOf("lua" to 1))),
            LearnedWordsCodec.decode(LearnedWordsCodec.encode(odd)),
        )
    }

    @Test
    fun forgettingErasesOnlyTheLearnedWords() = runTest {
        val store = MemoryStore(StoredSettingsRepository.KEY to "1#")
        val repository = StoredLearnedWordsRepository(store)
        repository.save(words)
        repository.clear()
        assertEquals(LearnedWords(), repository.load())
        assertEquals(setOf(StoredSettingsRepository.KEY), store.texts.keys)
    }

    @Test
    fun diskFailureKeepsTheMemory() = runTest {
        val repository = StoredLearnedWordsRepository(MemoryStore().apply { failWrites = true })
        repository.save(words)
        assertEquals(words, repository.load())
        repository.clear()
        assertEquals(LearnedWords(), repository.load())
    }

    @Test
    fun loadStartedBeforeClearDoesNotBringTheOldWordsBack() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore(key to LearnedWordsCodec.encode(words)).apply { readGate = gate }
        val repository = StoredLearnedWordsRepository(store)
        val load = async { repository.load() }
        runCurrent()
        val clear = launch { repository.clear() }
        runCurrent()
        gate.complete(Unit)
        load.await()
        clear.join()
        assertEquals(LearnedWords(), repository.load())
        assertEquals(emptyMap(), store.texts)
    }

    @Test
    fun cancellingTheCallerIsNotTreatedAsADiskFailure() = runTest {
        val repository = StoredLearnedWordsRepository(MemoryStore().apply { readGate = CompletableDeferred() })
        var continued = false
        val load = launch {
            repository.load()
            continued = true
        }
        runCurrent()
        load.cancelAndJoin()
        assertFalse(continued)
    }
}
