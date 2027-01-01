package io.github.takeshinishikawa.comunicador.core.port

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.CalibrationKey
import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.model.StoredCalibration
import kotlinx.coroutines.flow.StateFlow

// Contrato comum (implementação em :data; fakes em :core:testing). Thread: todos são main-safe, a implementação troca de
// contexto. Erro: leitura que falha devolve o padrão (`null` em [LearnedWordsRepository.load]) e gravação que falha mantém o valor em memória; nada disso lança
// para a tela. CancellationException sempre se propaga.

/** Frases da pessoa. [tree] já nasce com uma árvore usável, sem esperar disco. */
interface PhraseRepository {
    val tree: StateFlow<PhraseTree>

    /** Muda **depois** de [tree]: em [PhraseStorage.READY], [tree] já é a gravada. */
    val storage: StateFlow<PhraseStorage>

    /** Publica em [tree] e grava a árvore inteira. Não faz nada enquanto o gravado não foi lido: trocaria as frases da pessoa. */
    suspend fun save(tree: PhraseTree)
}

/** Em que pé estão as frases no disco. */
enum class PhraseStorage(val canEdit: Boolean) {
    READING(false),

    /** O disco falhou em todas as tentativas: pode haver frases lá, e nada é gravado por cima. */
    UNREADABLE(false),
    READY(true),

    /** A última gravação falhou: as mudanças valem até fechar o app. */
    UNSAVED(true),
}

/** Ajustes. [settings] começa no padrão até a leitura terminar. */
interface SettingsRepository {
    val settings: StateFlow<AppSettings>

    /**
     * Volta quando a leitura terminou. `false` = o disco falhou, e [settings] tem o padrão no lugar do que pode estar lá. O disco pode travar:
     * chame com tempo-limite.
     */
    suspend fun awaitLoaded(): Boolean

    /** Publica em [settings] e grava; `false` se não gravou: vale só até fechar o app. */
    suspend fun update(settings: AppSettings): Boolean
}

/** Calibração do olhar, uma por [CalibrationKey]. Só agregados: ver [StoredCalibration]. */
interface CalibrationRepository {
    /** A calibração gravada, ou `null` se não há, se não dá para ler ou se está corrompida. */
    suspend fun load(key: CalibrationKey): StoredCalibration?

    /** Substitui a da mesma [key]. */
    suspend fun save(key: CalibrationKey, value: StoredCalibration)
    suspend fun clearAll()
}

/** O texto do teclado que ainda não foi falado, para voltar depois de o app fechar. Dado pessoal: só aqui, e por pouco tempo. */
interface DraftRepository {
    /** O guardado, se é recente; `""` se não há, se está velho (e é apagado) ou se não deu para ler. */
    suspend fun load(): String

    /** Substitui; `""` apaga. */
    suspend fun save(draft: String)
}

/** O que o teclado aprendeu com a pessoa: contagens, nunca as frases. */
interface LearnedWordsRepository {
    /**
     * O gravado; vazio se não há nada ou se está corrompido. `null` = não deu para ler **agora**: o que a pessoa ensinou pode
     * estar lá, então não chame [save] antes de um [load] que responda (ou de [clear]). Pode tentar de novo.
     */
    suspend fun load(): LearnedWords?

    /** Substitui tudo. */
    suspend fun save(words: LearnedWords)
    suspend fun clear()
}
