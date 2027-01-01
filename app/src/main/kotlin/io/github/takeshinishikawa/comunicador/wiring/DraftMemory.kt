package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.DraftRepository
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * O texto do teclado ainda não falado, no disco, para voltar depois de uma falha ou de o Android encerrar o app. Vazio ou falado,
 * sai do disco. Ninguém espera por ele: o disco lento ou com erro só deixa de guardar.
 *
 * Uma corrotina só lê e depois grava, sempre o último: a leitura que apaga um texto velho não apaga o que se escreveu depois.
 * Mesma thread do [AppController].
 *
 * @param onRestored o texto de outra abertura. Não vem se a pessoa já escreveu nesta: o dela ganha.
 */
class DraftMemory(
    private val repository: DraftRepository,
    private val scope: CoroutineScope,
    private val log: SafeLog,
    private val onRestored: (String) -> Unit,
) {
    private val saves = Channel<String>(Channel.CONFLATED)
    private var last = ""
    private var touched = false

    fun start() {
        scope.launch {
            contained {
                val saved = repository.load()
                if (saved.isEmpty() || touched) return@contained
                last = saved // o teclado que não o aceitar responde com vazio em onChanged, e isso o apaga do disco
                onRestored(saved)
            }
            for (draft in saves) contained { repository.save(draft) }
        }
    }

    /** Chame a cada entrada da sessão; só a mudança vai ao disco. */
    fun onChanged(unspoken: String) {
        if (unspoken == last) return
        touched = true
        last = unspoken
        saves.trySend(unspoken)
    }

    private suspend fun contained(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log.event(EventCode.APP_ERROR)
        }
    }
}
