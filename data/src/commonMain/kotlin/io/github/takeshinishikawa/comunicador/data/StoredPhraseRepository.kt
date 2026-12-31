package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Frases editadas por quem cuida, gravadas em [store]. Até ler, e se não há nada gravado ou está ilegível, são as [DefaultPhrases].
 * Começa a ler ao ser criado, em [scope] (o do app); criar uma vez por processo e chamar na thread dele.
 *
 * Disco que falhou não é "sem frases": tenta de novo em [READ_WAITS_MILLIS], e até conseguir [save] não grava nada por cima.
 */
class StoredPhraseRepository(private val store: KeyValueStore, scope: CoroutineScope) : PhraseRepository {
    private val current = MutableStateFlow(DefaultPhrases.TREE)
    override val tree: StateFlow<PhraseTree> = current.asStateFlow()
    private val status = MutableStateFlow(PhraseStorage.READING)
    override val storage: StateFlow<PhraseStorage> = status.asStateFlow()
    private val disk = Mutex()

    init {
        scope.launch {
            for (wait in READ_WAITS_MILLIS) {
                delay(wait)
                val text = withTimeoutOrNull(DISK_LIMIT_MILLIS) { orNull { store.read(KEY).orEmpty() } } ?: continue
                PhrasesCodec.decode(text, DefaultPhrases.TREE)?.let { current.value = it }
                status.value = PhraseStorage.READY
                return@launch
            }
            status.value = PhraseStorage.UNREADABLE
        }
    }

    override suspend fun save(tree: PhraseTree) {
        if (!status.value.canEdit) return
        current.value = tree
        // Grava a árvore mais nova, não a recebida: com duas edições seguidas, o disco termina igual à memória.
        disk.withLock {
            val saved = withTimeoutOrNull(DISK_LIMIT_MILLIS) { orNull { store.write(KEY, PhrasesCodec.encode(current.value)).let { true } } }
            status.value = if (saved == true) PhraseStorage.READY else PhraseStorage.UNSAVED
        }
    }

    internal companion object {
        const val KEY = "phrases"
        const val DISK_LIMIT_MILLIS = 5_000L
        val READ_WAITS_MILLIS = longArrayOf(0L, 1_000L, 3_000L, 10_000L, 30_000L)
    }
}
