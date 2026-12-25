package io.github.takeshinishikawa.comunicador.data

import kotlinx.coroutines.CompletableDeferred

/** [KeyValueStore] em memória que falha ou espera quando o teste manda. */
internal class MemoryStore(vararg initial: Pair<String, String>) : KeyValueStore {
    val texts: MutableMap<String, String> = mutableMapOf(*initial)
    var failReads = false
    var failWrites = false

    /** A próxima leitura captura o texto e só o devolve quando isto completar. */
    var readGate: CompletableDeferred<Unit>? = null

    /** A próxima gravação só acontece quando isto completar. */
    var writeGate: CompletableDeferred<Unit>? = null

    override suspend fun read(key: String): String? {
        if (failReads) error("leitura falhou")
        val text = texts[key]
        readGate?.also { readGate = null }?.await()
        return text
    }

    override suspend fun write(key: String, value: String?) {
        writeGate?.also { writeGate = null }?.await()
        if (failWrites) error("disco cheio")
        if (value == null) texts.remove(key) else texts[key] = value
    }

    override suspend fun removeByPrefix(prefix: String) {
        if (failWrites) error("disco cheio")
        texts.keys.removeAll { it.startsWith(prefix) }
    }
}
