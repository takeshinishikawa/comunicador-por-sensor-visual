package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeUnavailableReason
import io.github.takeshinishikawa.comunicador.core.port.BellPort
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.safety.BellTestRules
import io.github.takeshinishikawa.comunicador.safety.BellTestStep
import io.github.takeshinishikawa.comunicador.safety.BellTestUi
import io.github.takeshinishikawa.comunicador.safety.DevicePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/**
 * O teste da campainha, da faixa ao som: [press] é o toque, na faixa ou no botão dos Ajustes. Mesma thread do [AppController]; só o volume é lido em
 * [background]. Aparelho que trava ao responder não segura o som.
 */
class BellCheck(
    private val bell: BellPort,
    private val device: DevicePort,
    private val background: CoroutineContext,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val log: SafeLog,
) {
    private val rules = BellTestRules()
    private val current = MutableStateFlow<BellTestUi?>(null)
    val shown: StateFlow<BellTestUi?> = current.asStateFlow()
    private var job: Job? = null

    fun opened() = change { rules.opened() }

    /** Testa; depois de um teste que talvez não se tenha ouvido, sobe o volume antes. No meio de outro, ou da campainha, nada. */
    fun press() {
        val before = rules.shown?.step
        if (before == BellTestStep.SOUNDING || bell.state.value.isActive) return
        change { rules.started() }
        job = scope.launch {
            val volume = scope.async(background) { prepare(louder = before == BellTestStep.TOO_LOW) }
            val answer = withTimeoutOrNull(DEVICE_LIMIT_MILLIS) { volume.await() } ?: BellTestStep.TOO_LOW
            if (answer == BellTestStep.TOO_LOW || answer == BellTestStep.AT_MAXIMUM) {
                safely { bell.test() }
                // Sem começar, é porque uma chamada entrou na frente: ela fecha isto.
                withTimeoutOrNull(START_LIMIT_MILLIS) { bell.testing.first { it } }
                bell.testing.first { !it }
            }
            change { rules.ended(answer, nowMillis()) }
        }
    }

    fun close() {
        job?.cancel()
        change { rules.close() }
    }

    fun tick(onScreen: Boolean, unplugged: Boolean) = change { rules.tick(nowMillis(), onScreen, unplugged) }

    /** Dá som a quem está sem, ou mais som a quem pediu, e diz o que mostrar depois. Só se diz "sem som" ou "no máximo" com a leitura de agora. */
    private fun prepare(louder: Boolean): BellTestStep {
        if (louder || safely { device.read() }?.alarmMuted == true) safely { device.raiseBellVolume() }
        val now = safely { device.read() }
        return when {
            now?.totalSilence == true -> BellTestStep.TOTAL_SILENCE
            now?.alarmMuted == true -> BellTestStep.MUTED
            safely { device.isBellAtMaximum() } == true -> BellTestStep.AT_MAXIMUM
            else -> BellTestStep.TOO_LOW
        }
    }

    private fun <T> safely(block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            log.event(EventCode.APP_ERROR)
            null
        }

    private inline fun change(block: () -> Unit) {
        block()
        current.value = rules.shown
    }

    private fun nowMillis() = clock.nowNanos() / 1_000_000L

    private companion object {
        const val DEVICE_LIMIT_MILLIS = 1_000L
        const val START_LIMIT_MILLIS = 1_000L
    }
}

/**
 * A faixa pode ser a do teste, se nenhum aviso do aparelho a tem: só onde a pessoa usa o app com tudo bem. Nos Ajustes há o botão; na Pausa, na
 * calibração e no editor, ninguém é convidado a nada.
 */
fun AppUiState.hasRoomForBellCheck(): Boolean =
    (screen == AppScreen.PHRASES || screen == AppScreen.KEYBOARD || screen == AppScreen.QUICK_PANEL) && !bell.isActive && bellHold == null &&
        (gaze == GazeAvailability.Available || gaze == GazeAvailability.Unavailable(GazeUnavailableReason.TOUCH_ONLY))

/** O botão dos Ajustes, sempre do mesmo tamanho: o que muda é só o que ele diz. */
fun BellTestUi?.onButton(): String = if (this == null || step == BellTestStep.OFFERED) "Testar a campainha" else step.text
