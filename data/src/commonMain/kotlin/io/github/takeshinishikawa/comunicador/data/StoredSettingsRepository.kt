package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.port.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Ajustes gravados em [store]. Começa a ler ao ser criado, em [scope] (o do app); criar uma vez por processo. */
class StoredSettingsRepository(private val store: KeyValueStore, scope: CoroutineScope) : SettingsRepository {
    private val current = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = current.asStateFlow()

    private val loaded = CompletableDeferred<Unit>()
    private val memory = Mutex()
    private val disk = Mutex()
    private var updated = false

    init {
        scope.launch {
            try {
                val saved = orNull { store.read(KEY) }?.let(SettingsCodec::decode)
                // Quem mexeu num ajuste antes de a leitura terminar não o perde.
                memory.withLock { if (saved != null && !updated) current.value = saved }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    /** Volta quando a leitura do disco terminou, bem ou mal. O disco pode travar: chame com tempo-limite. */
    suspend fun awaitLoaded(): Unit = loaded.await()

    override suspend fun update(settings: AppSettings) {
        memory.withLock {
            updated = true
            current.value = settings
        }
        // Grava o valor mais novo, não o recebido: com duas chamadas juntas, o disco termina igual à memória.
        disk.withLock { orNull { store.write(KEY, SettingsCodec.encode(current.value)) } }
    }

    internal companion object {
        const val KEY = "settings"
    }
}
