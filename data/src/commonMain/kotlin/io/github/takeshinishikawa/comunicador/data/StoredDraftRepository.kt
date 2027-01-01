package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.port.DraftRepository

/**
 * O texto ainda não falado, gravado em [store] com a hora da última mudança. Volta com menos de [MAX_AGE_MILLIS]; o velho, o ilegível e o que o relógio
 * do aparelho pôs longe no futuro só são apagados ao ler, na abertura seguinte do app.
 */
class StoredDraftRepository(private val store: KeyValueStore, private val wallClockMillis: () -> Long) : DraftRepository {
    override suspend fun load(): String {
        val text = orNull { store.read(KEY) } ?: return ""
        val saved = DraftCodec.decode(text)
        if (saved != null) {
            val age = wallClockMillis() - saved.first
            if (age > -MAX_AGE_MILLIS && age < MAX_AGE_MILLIS) return saved.second
        }
        save("")
        return ""
    }

    override suspend fun save(draft: String) {
        orNull { store.write(KEY, if (draft.isEmpty()) null else DraftCodec.encode(wallClockMillis(), draft)) }
    }

    companion object {
        /** Passa a noite, mas não fica para o dia seguinte. */
        const val MAX_AGE_MILLIS: Long = 12 * 60 * 60_000L
        internal const val KEY = "draft"
    }
}
