package io.github.takeshinishikawa.comunicador.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

/** O arquivo de ajustes, calibração e campainha, na pasta privada do app. Um por processo, não importa quantas vezes chame. */
fun openKeyValueStore(context: Context): KeyValueStore = DataStoreKeyValueStore(context.applicationContext.dataStore)

/** Arquivo que não dá para interpretar: recomeça vazio, em vez de falhar em toda leitura e gravação. */
internal val emptyWhenCorrupt = ReplaceFileCorruptionHandler { emptyPreferences() }

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("comunicador", emptyWhenCorrupt)

internal class DataStoreKeyValueStore(private val dataStore: DataStore<Preferences>) : KeyValueStore {
    override suspend fun read(key: String): String? = dataStore.data.first()[stringPreferencesKey(key)]

    override suspend fun write(key: String, value: String?) {
        dataStore.edit { file ->
            if (value == null) file.remove(stringPreferencesKey(key)) else file[stringPreferencesKey(key)] = value
        }
    }

    override suspend fun removeByPrefix(prefix: String) {
        dataStore.edit { file ->
            file.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { file.remove(it) }
        }
    }
}
