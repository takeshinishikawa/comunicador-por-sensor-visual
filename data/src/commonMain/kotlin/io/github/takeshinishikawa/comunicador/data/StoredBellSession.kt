package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.port.BellSessionStore

/** Início da chamada em curso, gravado em [store]. */
class StoredBellSession(private val store: KeyValueStore) : BellSessionStore {
    override suspend fun load(): Long? = orNull { store.read(KEY) }?.toLongOrNull()?.takeIf { it > 0 }

    override suspend fun save(startedAtEpochMillis: Long?) {
        orNull { store.write(KEY, startedAtEpochMillis?.toString()) }
    }

    internal companion object {
        const val KEY = "bell/startedAtEpochMillis"
    }
}
