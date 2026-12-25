package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import io.github.takeshinishikawa.comunicador.core.port.CalibrationRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Calibrações gravadas em [store]; do rosto, só os números de [StoredCalibration]. Criar uma vez por processo. */
class StoredCalibrationRepository(private val store: KeyValueStore) : CalibrationRepository {
    // Uma operação por vez: sem isso, uma leitura começada antes de clearAll traria de volta o que foi apagado.
    private val mutex = Mutex()
    private val memory = mutableMapOf<CalibrationKey, StoredCalibration>()
    private var cleared = false

    override suspend fun load(key: CalibrationKey): StoredCalibration? = mutex.withLock {
        memory[key]?.let { return it }
        // Depois de apagar, o disco só volta a valer na próxima abertura: se ele falhou ao apagar, ainda tem o antigo.
        if (cleared) return null
        orNull { store.read(CalibrationCodec.key(key)) }?.let(CalibrationCodec::decode)?.also { memory[key] = it }
    }

    override suspend fun save(key: CalibrationKey, value: StoredCalibration): Unit = mutex.withLock {
        memory[key] = value
        orNull { store.write(CalibrationCodec.key(key), CalibrationCodec.encode(value)) }
    }

    override suspend fun clearAll(): Unit = mutex.withLock {
        memory.clear()
        cleared = true
        orNull { store.removeByPrefix(CalibrationCodec.PREFIX) }
    }
}
