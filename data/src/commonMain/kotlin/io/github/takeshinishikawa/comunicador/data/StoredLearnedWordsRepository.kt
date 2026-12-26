package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.port.LearnedWordsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** O que o teclado aprendeu, gravado em [store] como contagens (nunca a frase). Criar uma vez por processo. */
class StoredLearnedWordsRepository(private val store: KeyValueStore) : LearnedWordsRepository {
    // Uma operação por vez: sem isso, uma leitura começada antes de clear traria de volta o que foi esquecido.
    private val mutex = Mutex()
    private var memory: LearnedWords? = null

    override suspend fun load(): LearnedWords? = mutex.withLock {
        // Só a falha do disco é null, e não fica em memória; nada gravado ("") e texto corrompido são vazio.
        memory ?: orNull { store.read(KEY).orEmpty() }?.let { LearnedWordsCodec.decode(it) ?: LearnedWords() }?.also { memory = it }
    }

    override suspend fun save(words: LearnedWords): Unit = mutex.withLock {
        memory = words
        orNull { store.write(KEY, LearnedWordsCodec.encode(words)) }
    }

    override suspend fun clear(): Unit = mutex.withLock {
        memory = LearnedWords()
        orNull { store.write(KEY, null) }
    }

    internal companion object {
        const val KEY = "learnedWords"
    }
}
