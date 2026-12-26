package io.github.takeshinishikawa.comunicador.communication

import io.github.takeshinishikawa.comunicador.core.model.LearnedWords
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Sugestão de palavras: dicionário embutido e o que a pessoa já falou pelo teclado. Um por processo; **uma thread por vez**
 * (a mesma do teclado). Antes de [load], não sugere nada do dicionário e o teclado oferece a própria palavra digitada.
 *
 * Depois de qualquer mudança aqui, os teclados que já existem só a veem com `Keyboard.refreshed()`.
 */
class WordPredictor {
    private var dictionary = Dictionary.EMPTY
    private var learned = LearnedWords()
    internal var model = Model(dictionary, learned)
        private set

    /** Lê o dicionário em [background] (dezenas de ms) e o passa a usar na thread de quem chamou. */
    suspend fun load(background: CoroutineContext) {
        dictionary = withContext(background) { Dictionary.parse(KeyboardData.PALAVRAS_PT_BR, KeyboardData.PARES_PT_BR) }
        update(learned)
    }

    /** Aprendizado lido do disco. Soma ao que já foi aprendido: uma fala antes da leitura terminar não se perde. */
    fun restore(saved: LearnedWords): Unit = update(LearnedCounts(saved).apply { add(learned) }.toLearnedWords())

    /** Conta as palavras e os pares de [text], que acabou de ser falado. Devolve o que gravar. */
    fun learn(text: String): LearnedWords {
        update(LearnedCounts(learned).apply { add(text) }.toLearnedWords())
        return learned
    }

    fun forget(): Unit = update(LearnedWords())

    private fun update(new: LearnedWords) {
        learned = new
        model = Model(dictionary, new)
    }
}
