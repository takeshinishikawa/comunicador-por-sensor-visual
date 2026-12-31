package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class StoredPhraseRepositoryTest {
    private val default = DefaultPhrases.TREE
    private val key = StoredPhraseRepository.KEY

    private fun PhraseTree.change(id: String, change: (PhraseNode) -> PhraseNode): PhraseTree {
        fun visit(node: PhraseNode): PhraseNode = if (node.id == id) change(node) else node.copy(children = node.children.map(::visit))
        return PhraseTree(visit(root))
    }

    /** Nova com todo sinal do formato, uma oculta, ordem trocada e uma editada no terceiro nível. */
    private val edited = default
        .change("banheiro") { it.copy(children = it.children.reversed() + PhraseNode("minha-1", "50%; #1 %23", "Fim#\n;0;x%3B")) }
        .change("sentimentos") { it.copy(hidden = true) }
        .change("dor-cabeca-forte") { it.copy(label = "Bem forte", spoken = "Dói demais.") }

    @Test
    fun whatWasSavedComesBackWhole() = runTest {
        val store = MemoryStore()
        val first = StoredPhraseRepository(store, backgroundScope)
        assertEquals(default, first.tree.value)
        assertEquals(PhraseStorage.READING, first.storage.value)
        runCurrent()
        assertEquals(PhraseStorage.READY, first.storage.value)
        first.save(edited)
        assertEquals(edited, first.tree.value)
        val again = StoredPhraseRepository(store, backgroundScope)
        runCurrent()
        assertEquals(edited, again.tree.value)
        assertEquals(PhraseStorage.READY, again.storage.value)
    }

    @Test
    fun soundsBellKeyboardAndFixedTextsAlwaysComeFromTheCode() {
        val text = PhrasesCodec.encode(default.change("ajuda") { it.copy(label = "Outra", spoken = "Outra", alertCaregiver = false, ringsBell = false) })
        assertEquals(default, PhrasesCodec.decode(text, default))
    }

    @Test
    fun cutUnreadableOrWithoutAFixedPhraseIsTheDefault() = runTest {
        val good = PhrasesCodec.encode(edited)
        for (size in good.indices) assertNull(PhrasesCodec.decode(good.take(size), default), "cortado em $size")
        val without = PhraseTree(default.root.copy(children = default.root.children.filter { it.id != "ajuda" }))
        val bad = listOf("", "lixo#", "2" + good.drop(1), good.replace("\n1;", "\n3;"), good.replace(";minha-1;", ";sim;"), PhrasesCodec.encode(without), "1#", "1\n0;raiz;Frases;;0#")
        for (text in bad) {
            val repository = StoredPhraseRepository(MemoryStore(key to text), backgroundScope)
            runCurrent()
            assertEquals(default, repository.tree.value, text)
            assertEquals(PhraseStorage.READY, repository.storage.value)
        }
    }

    @Test
    fun aDiskThatFailsToReadIsTriedAgainAndNeverOverwritten() = runTest {
        val store = MemoryStore(key to PhrasesCodec.encode(edited)).apply { failReads = true }
        val repository = StoredPhraseRepository(store, backgroundScope)
        advanceTimeBy(2_000)
        assertEquals(PhraseStorage.READING, repository.storage.value)
        repository.save(default)
        assertEquals(PhrasesCodec.encode(edited), store.texts[key])
        store.failReads = false
        advanceTimeBy(3_000)
        assertEquals(edited to PhraseStorage.READY, repository.tree.value to repository.storage.value)
    }

    @Test
    fun aDiskThatNeverReadsOrHangsEndsAsUnreadable() = runTest {
        val broken = MemoryStore(key to PhrasesCodec.encode(edited)).apply { failReads = true }
        val hung = object : KeyValueStore by MemoryStore() {
            override suspend fun read(key: String): String? = CompletableDeferred<String?>().await()
        }
        for (store in listOf(broken, hung)) {
            val repository = StoredPhraseRepository(store, backgroundScope)
            advanceTimeBy(80_000)
            assertEquals(default to PhraseStorage.UNREADABLE, repository.tree.value to repository.storage.value)
            repository.save(default)
        }
        assertEquals(PhrasesCodec.encode(edited), broken.texts[key])
    }

    @Test
    fun aFailedOrHungWriteKeepsTheChangeSaysSoAndTheNextOneRecovers() = runTest {
        val store = MemoryStore()
        val repository = StoredPhraseRepository(store, backgroundScope)
        runCurrent()
        store.failWrites = true
        repository.save(edited)
        assertEquals(edited to PhraseStorage.UNSAVED, repository.tree.value to repository.storage.value)
        store.failWrites = false
        repository.save(edited)
        assertEquals(PhraseStorage.READY, repository.storage.value)
        store.writeGate = CompletableDeferred()
        repository.save(default)
        assertEquals(default to PhraseStorage.UNSAVED, repository.tree.value to repository.storage.value)
    }

    @Test
    fun withTwoSavesTogetherTheDiskEndsWithTheLast() = runTest {
        val store = MemoryStore()
        val repository = StoredPhraseRepository(store, backgroundScope)
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        store.writeGate = gate
        launch { repository.save(default) }
        launch { repository.save(edited) }
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(PhrasesCodec.encode(edited), store.texts[key])
        assertEquals(edited, repository.tree.value)
    }
}
