package io.github.takeshinishikawa.comunicador.safety

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.BellSessionStore
import io.github.takeshinishikawa.comunicador.core.port.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

/**
 * Campainha (RF-32/33): toca [SOUND_MILLIS], cala até completar [REPEAT_MILLIS] e repete até alguém silenciar ou até o
 * teto, lido de [capMinutes] quando a chamada começa. Pedida de novo entre repetições, soa já, sem mudar início nem teto. Som ou disco falhando não param a máquina.
 *
 * Os comandos entram numa fila lida por uma corrotina só, em [scope]: [state] muda logo depois do comando, não dentro
 * dele. [scope] é o do app inteiro (a chamada continua com a tela fechada); se ele acabar, o som para.
 *
 * Tempo: [clock], monotônico, mede repetição e teto; [wallClockMillis], a hora do dia, só diz há quanto tempo a chamada
 * começou quando o app reabre ([resume]).
 *
 * O teste ([test]) anda na mesma fila: o pedido de verdade que chega no meio dele o encerra e é cumprido na hora.
 */
class BellController internal constructor(
    private val sound: BellSound,
    private val store: BellSessionStore,
    private val clock: Clock,
    private val wallClockMillis: () -> Long,
    private val scope: CoroutineScope,
    private val capMinutes: () -> Int,
) : BellPort {
    private sealed interface Command {
        data object Ring : Command
        data object Silence : Command
        data object Try : Command
        class Resume(val startedAtEpochMillis: Long?) : Command
    }

    private val current = MutableStateFlow(BellState())
    override val state: StateFlow<BellState> = current.asStateFlow()

    private val trying = MutableStateFlow(false)
    override val testing: StateFlow<Boolean> = trying.asStateFlow()

    private val commands = Channel<Command>(Channel.UNLIMITED)

    // Só o último valor importa. Uma corrotina só grava, na ordem, e um disco travado não atrasa a campainha.
    private val saves = Channel<SavedStart>(Channel.CONFLATED)

    private class SavedStart(val epochMillis: Long?)

    init {
        scope.launch { for (save in saves) quietly { store.save(save.epochMillis) } }
        scope.launch { obey() }
    }

    override fun ring() {
        commands.trySend(Command.Ring)
    }

    override fun silence() {
        commands.trySend(Command.Silence)
    }

    override fun test() {
        commands.trySend(Command.Try)
    }

    /**
     * Retoma a chamada que estava em curso quando o app caiu, pelo tempo que falta até o teto. Chame uma vez por abertura,
     * depois de ler os ajustes (o teto vem deles). Não faz nada se já houve chamada neste processo.
     */
    fun resume() {
        scope.launch {
            var start: Long? = null
            quietly { start = store.load() }
            commands.trySend(Command.Resume(start))
        }
    }

    private suspend fun obey() {
        var rang = false
        var next: Command? = null // o que encerrou um teste
        while (true) {
            val command = next ?: commands.receive()
            next = null
            when (command) {
                Command.Silence -> continue // sem chamada em curso
                Command.Try -> {
                    next = soundOnce()
                    continue
                }
                Command.Ring -> call(startedAt = wallClockMillis(), elapsedMillis = 0L)
                is Command.Resume -> {
                    val start = command.startedAtEpochMillis
                    if (rang || start == null) continue
                    val now = wallClockMillis()
                    // Início no futuro = o relógio do aparelho voltou. Um alarme a mais é menos grave que uma chamada
                    // perdida: toca, contando a partir de agora, para que a próxima reabertura também respeite o teto.
                    if (start > now) call(startedAt = now, elapsedMillis = 0L) else call(start, now - start)
                }
            }
            rang = true
        }
    }

    /** O teste, por [TEST_MILLIS]. @return o pedido que o encerrou antes; `null` = tocou até o fim. */
    private suspend fun soundOnce(): Command? {
        trying.value = true
        try {
            quietly { sound.test() }
            val end = nowMillis() + TEST_MILLIS
            while (true) {
                val command = nextBefore(end) ?: return null
                val nothing = command == Command.Try || (command is Command.Resume && command.startedAtEpochMillis == null)
                if (!nothing) return command
            }
        } finally {
            quietlyNow { sound.stop() }
            trying.value = false
        }
    }

    /** Uma chamada inteira, até silenciarem ou até o teto. */
    private suspend fun call(startedAt: Long, elapsedMillis: Long) {
        val capMillis = capMinutes().coerceIn(AppSettings.BELL_CAP_MINUTES) * MILLIS_PER_MINUTE
        val end = nowMillis() + capMillis - elapsedMillis
        var silenced = false
        if (elapsedMillis < capMillis) {
            saves.trySend(SavedStart(startedAt))
            try {
                var phase = BellPhase.RINGING
                while (!silenced && nowMillis() < end) {
                    val ringing = phase == BellPhase.RINGING
                    quietly { if (ringing) sound.ring() else sound.quiet() }
                    current.value = BellState(phase, startedAt)
                    val length = if (ringing) SOUND_MILLIS else REPEAT_MILLIS - SOUND_MILLIS
                    silenced = silencedUntil(minOf(end, nowMillis() + length), ringAgain = !ringing)
                    phase = if (ringing) BellPhase.SILENT_WAIT else BellPhase.RINGING
                }
            } finally {
                quietlyNow { sound.stop() }
            }
        }
        saves.trySend(SavedStart(null))
        current.value = if (silenced) BellState(BellPhase.SILENCED, startedAt) else BellState()
    }

    /**
     * Espera até [deadlineMillis]; `true` assim que alguém silenciar. Tocar de novo encerra a espera se [ringAgain] (entre
     * repetições, para soar já); com a campainha soando não muda nada.
     */
    private suspend fun silencedUntil(deadlineMillis: Long, ringAgain: Boolean): Boolean {
        while (true) {
            val command = nextBefore(deadlineMillis) ?: return false
            if (command == Command.Silence) return true
            if (command == Command.Ring && ringAgain) return false
        }
    }

    /** O próximo comando da fila; `null` = nenhum até [deadlineMillis], contado no [clock]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun nextBefore(deadlineMillis: Long): Command? {
        while (true) {
            val left = deadlineMillis - nowMillis()
            if (left <= 0) return null
            select<Command?> {
                commands.onReceive { it }
                onTimeout(left) { null }
            }?.let { return it }
        }
    }

    private fun nowMillis(): Long = clock.nowNanos() / NANOS_PER_MILLI

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Som ou disco falhou: a chamada continua, com o que ainda funciona.
        }
    }

    private fun quietlyNow(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // Idem.
        }
    }

    companion object {
        /** De um toque ao próximo (RF-33). */
        const val REPEAT_MILLIS: Long = 30_000L

        /** Quanto dura cada toque: um bipe único não chama ninguém (RF-33), e o silêncio deixa a pessoa ser ouvida. */
        const val SOUND_MILLIS: Long = 10_000L

        /** Quanto dura o teste: três voltas do som, o bastante para ouvir de outro cômodo sem parecer chamada. */
        const val TEST_MILLIS: Long = 3_000L

        private const val MILLIS_PER_MINUTE = 60_000L
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
