package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.ui.FaceMark
import io.github.takeshinishikawa.comunicador.core.ui.PositionUi
import io.github.takeshinishikawa.comunicador.gaze.FaceOval
import io.github.takeshinishikawa.comunicador.gaze.PhonePlacement
import io.github.takeshinishikawa.comunicador.gaze.PhoneSide
import io.github.takeshinishikawa.comunicador.gaze.Placement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A luz que chega à frente do celular, sem câmera. O sensor fica ligado só enquanto alguém coleta; sem sensor, o fluxo não manda nada. */
interface LightPort {
    /** Em lux. */
    val lux: Flow<Float>
}

/**
 * A posição e a luz ao vivo, para quem põe o celular antes de calibrar (TK-181). Só existe enquanto **serve** (falta calibrar, ou a calibração
 * acabou de falhar) e uma tela a está mostrando: quem coleta [shown] é quem a mostra. Fora disso nada é calculado e o sensor de luz fica
 * desligado. Não grava, não fala e não impede nada.
 */
class PlacementDesk(light: LightPort, scope: CoroutineScope, log: SafeLog) {
    private val guide = PhonePlacement()
    private val state = MutableStateFlow<PositionUi?>(null)
    val shown: StateFlow<PositionUi?> = state.asStateFlow()

    private var on = false
    private var afterFailure = false
    private val light = LightWatch(light, scope, log)

    /** @param serves o app precisa dela agora. @param failed é a tela da calibração que falhou, e não o convite. */
    fun update(serves: Boolean, failed: Boolean, nowNanos: Long) {
        val wanted = serves && state.subscriptionCount.value > 0
        if (wanted != on) {
            on = wanted
            guide.reset()
            light.turn(wanted)
        }
        afterFailure = failed
        guide.onTick(nowNanos)
        publish()
    }

    fun onFrame(features: FaceFeatures, nowNanos: Long) {
        if (!on) return
        guide.onFrame(features, light.lux, nowNanos)
        publish()
    }

    private fun publish() {
        state.value = if (!on) null else PositionUi(
            message = if (guide.current != Placement.GOOD) guide.current.text else if (afterFailure) GOOD_AFTER_FAILURE else GOOD_TO_START,
            mold = MOLD,
            outline = guide.outline?.steady(),
            arrow = guide.arrow?.direction,
        )
    }

    /** Em passos de 1% da área: com o rosto parado, o tremor não redesenha a tela. */
    private fun FaceOval.steady() = FaceMark(step(right), step(down), step(width), step(height))

    private fun step(value: Float) = (value * 100).roundToInt() / 100f

    private companion object {
        val MOLD = PhonePlacement.MOLD.mark
        const val GOOD_TO_START = "Posição boa. Toque em Calibrar."
        const val GOOD_AFTER_FAILURE = "Posição boa. Pode tentar de novo."
    }
}

/** O sensor de luz, ligado só entre [turn] `true` e `false`. */
internal class LightWatch(private val light: LightPort, private val scope: CoroutineScope, private val log: SafeLog) {
    /** `NaN` = não se sabe. */
    var lux = Float.NaN
        private set
    private var job: Job? = null

    fun turn(on: Boolean) {
        job?.cancel()
        lux = Float.NaN
        job = if (on) scope.launch { watch() } else null
    }

    /** Sensor que falha ou se cala não leva nada junto: volta a ser "não se sabe". */
    private suspend fun watch() {
        try {
            light.lux.collect { lux = it }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log.event(EventCode.APP_ERROR)
        }
        lux = Float.NaN
    }
}

internal val FaceOval.mark get() = FaceMark(right, down, width, height)

internal val PhoneSide.direction
    get() = when (this) {
        PhoneSide.RIGHT -> Direction.RIGHT
        PhoneSide.LEFT -> Direction.LEFT
        PhoneSide.UP -> Direction.UP
        PhoneSide.DOWN -> Direction.DOWN
    }
