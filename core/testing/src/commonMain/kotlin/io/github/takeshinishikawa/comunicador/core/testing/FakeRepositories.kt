package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import io.github.takeshinishikawa.comunicador.core.port.CalibrationRepository
import io.github.takeshinishikawa.comunicador.core.port.DraftRepository
import io.github.takeshinishikawa.comunicador.core.port.LearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseRepository
import io.github.takeshinishikawa.comunicador.core.port.PhraseStorage
import io.github.takeshinishikawa.comunicador.core.port.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow

/** [PhraseRepository] em memória; o teste troca `tree.value` e `storage.value` para simular mudança. */
class FakePhraseRepository(initial: PhraseTree = SAMPLE) : PhraseRepository {
    override val tree: MutableStateFlow<PhraseTree> = MutableStateFlow(initial)
    override val storage: MutableStateFlow<PhraseStorage> = MutableStateFlow(PhraseStorage.READY)

    override suspend fun save(tree: PhraseTree) {
        this.tree.value = tree
    }

    companion object {
        /** Duas folhas ("agua", "ajuda", esta com som de chamada) e um grupo de dois níveis ("dor"). */
        val SAMPLE: PhraseTree = PhraseTree(
            PhraseNode(
                id = "raiz",
                label = "Frases",
                children = listOf(
                    PhraseNode("agua", "Água", spoken = "Quero água"),
                    PhraseNode(
                        id = "dor",
                        label = "Dor",
                        children = listOf(
                            PhraseNode("dor-cabeca", "Cabeça", spoken = "Estou com dor de cabeça"),
                            PhraseNode("dor-costas", "Costas", spoken = "Estou com dor nas costas"),
                        ),
                    ),
                    PhraseNode("ajuda", "Algo errado", spoken = "Algo está errado", alertCaregiver = true),
                ),
            ),
        )
    }
}

/** [SettingsRepository] em memória. [saved] guarda cada gravação, em ordem. */
class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
    override val settings: MutableStateFlow<AppSettings> = MutableStateFlow(initial)
    val saved: MutableList<AppSettings> = mutableListOf()

    override suspend fun awaitLoaded(): Boolean = true

    override suspend fun update(settings: AppSettings): Boolean {
        saved += settings
        this.settings.value = settings
        return true
    }
}

/** [CalibrationRepository] em memória. Com [unreadable], `load` devolve `null`, como a implementação com arquivo corrompido. */
class FakeCalibrationRepository : CalibrationRepository {
    val stored: MutableMap<CalibrationKey, StoredCalibration> = mutableMapOf()
    var unreadable: Boolean = false

    override suspend fun load(key: CalibrationKey): StoredCalibration? = if (unreadable) null else stored[key]

    override suspend fun save(key: CalibrationKey, value: StoredCalibration) {
        stored[key] = value
    }

    override suspend fun clearAll(): Unit = stored.clear()
}

/** [DraftRepository] em memória. [saves] guarda cada gravação, em ordem. */
class FakeDraftRepository(var stored: String = "") : DraftRepository {
    val saves: MutableList<String> = mutableListOf()

    override suspend fun load(): String = stored

    override suspend fun save(draft: String) {
        saves += draft
        stored = draft
    }
}

/** [LearnedWordsRepository] em memória. Com [failReads], `load` devolve `null`, como a implementação com o disco falhando. */
class FakeLearnedWordsRepository(var stored: LearnedWords = LearnedWords()) : LearnedWordsRepository {
    var failReads: Boolean = false

    /** Quantas vezes gravou. */
    var saves: Int = 0

    override suspend fun load(): LearnedWords? = if (failReads) null else stored

    override suspend fun save(words: LearnedWords) {
        saves++
        stored = words
    }

    override suspend fun clear() {
        stored = LearnedWords()
    }
}
