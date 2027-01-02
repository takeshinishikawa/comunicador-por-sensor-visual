package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.BellSessionStore
import kotlinx.coroutines.flow.MutableStateFlow

/** [BellPort] sem som nem tempo: não repete nem tem teto sozinha; para outras fases, e para o som do [test] acabar, o teste escreve em `state.value` e `testing.value`. */
class FakeBell(var nowEpochMillis: Long = 1_000L) : BellPort {
    override val state: MutableStateFlow<BellState> = MutableStateFlow(BellState())

    override val testing: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /** Quantos testes de som começaram. */
    var tests: Int = 0
        private set

    /** Quantas chamadas começaram (tocar com uma em curso não conta). */
    var rings: Int = 0
        private set

    override fun ring() {
        if (state.value.isActive) {
            state.value = state.value.copy(phase = BellPhase.RINGING) // entre repetições soa já, com o mesmo início
            return
        }
        testing.value = false
        rings++
        state.value = BellState(BellPhase.RINGING, nowEpochMillis)
    }

    override fun silence() {
        testing.value = false
        if (state.value.isActive) state.value = state.value.copy(phase = BellPhase.SILENCED)
    }

    override fun test() {
        if (state.value.isActive || testing.value) return
        tests++
        testing.value = true
    }
}

/** [BellSessionStore] em memória. */
class FakeBellSessionStore(var startedAtEpochMillis: Long? = null) : BellSessionStore {
    override suspend fun load(): Long? = startedAtEpochMillis

    override suspend fun save(startedAtEpochMillis: Long?) {
        this.startedAtEpochMillis = startedAtEpochMillis
    }
}
