package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.communication.WordPredictor
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.LearnedWordsRepository
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/**
 * As palavras do teclado: dicionário e o que ele aprendeu com a pessoa, lidos depois da abertura, sem ninguém esperar. Sem um ou
 * outro (falhou, demora), o teclado escreve do mesmo jeito, só sugere menos.
 *
 * **Só grava depois de ler:** gravar antes trocaria o que a pessoa ensinou em meses pela primeira fala do dia. Se o disco falhou na
 * leitura, cada fala tenta ler de novo.
 *
 * @param background onde ler o dicionário; o resto anda em [scope], a thread do [AppController].
 * @param onChanged as sugestões mudaram.
 */
class WordMemory(
    private val predictor: WordPredictor,
    private val repository: LearnedWordsRepository,
    private val background: CoroutineContext,
    private val scope: CoroutineScope,
    private val log: SafeLog,
    private val onChanged: () -> Unit,
) {
    private var restored = false
    private var reading = false
    private var learnedBefore = false
    private var forgotten = false

    fun start() {
        contained {
            predictor.load(background)
            onChanged()
        }
        restore()
    }

    private fun restore() {
        if (reading) return
        reading = true
        contained {
            val saved = try {
                repository.load()
            } finally {
                reading = false
            }
            if (saved == null) return@contained
            restored = true
            if (!forgotten) predictor.restore(saved)
            // Texto vazio não ensina nada: só devolve a soma do que se leu com o que já se falou nesta abertura.
            if (learnedBefore) repository.save(predictor.learn(""))
            onChanged()
        }
    }

    /** @param text escrito no teclado e falado até o fim. */
    fun learn(text: String) {
        val words = predictor.learn(text)
        if (restored) {
            contained { repository.save(words) }
        } else {
            learnedBefore = true
            restore()
        }
        onChanged()
    }

    fun forget() {
        forgotten = true
        learnedBefore = false
        predictor.forget()
        contained { repository.clear() }
        onChanged()
    }

    /** Uma falha aqui não leva mais nada; só o código vai ao log. */
    private fun contained(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                log.event(EventCode.APP_ERROR)
            }
        }
    }
}
