package io.github.takeshinishikawa.comunicador.data

import kotlinx.coroutines.CancellationException

/**
 * Textos pequenos gravados por chave; é tudo o que os repositórios precisam do disco. No Android, `openKeyValueStore`.
 * *Main-safe*. **Pode lançar** (disco cheio, arquivo ilegível): quem trata são os repositórios.
 */
interface KeyValueStore {
    suspend fun read(key: String): String?

    /** Troca o texto inteiro de uma vez; `null` apaga. */
    suspend fun write(key: String, value: String?)

    suspend fun removeByPrefix(prefix: String)
}

/** O resultado, ou `null` se o disco falhou. O cancelamento de quem chama se propaga. */
internal suspend fun <T> orNull(block: suspend () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
