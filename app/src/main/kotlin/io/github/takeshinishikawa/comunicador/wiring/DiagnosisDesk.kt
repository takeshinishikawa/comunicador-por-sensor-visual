package io.github.takeshinishikawa.comunicador.wiring

import io.github.takeshinishikawa.comunicador.core.model.BellPhase
import io.github.takeshinishikawa.comunicador.core.model.BellState
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * O diagnóstico ao vivo (HU-070). Como a [PlacementDesk]: só lê o rosto e só liga o sensor de luz enquanto uma tela coleta [shown]. Não grava
 * nem muda nada.
 *
 * @param read o que o resto do app sabe; a luz e a posição entram aqui.
 */
class DiagnosisDesk(light: LightPort, scope: CoroutineScope, log: SafeLog, private val read: () -> Diagnosis) {
    private val state = MutableStateFlow<Diagnosis?>(null)

    /** `null` = ninguém coletava até agora. */
    val shown: StateFlow<Diagnosis?> = state.asStateFlow()

    private val light = LightWatch(light, scope, log)
    private var on = false
    private var face: FaceFeatures? = null
    private var faceAt = 0L

    /** @param visible o app está à frente: a tela coleta mesmo sem estar à vista. @param refresh está na hora de ler de novo. */
    fun update(visible: Boolean, refresh: Boolean, nowNanos: Long) {
        val wanted = visible && state.subscriptionCount.value > 0
        val changed = wanted != on
        if (changed) {
            on = wanted
            face = null
            light.turn(wanted)
        }
        if (!on) state.value = null else if (changed || refresh) state.value = compose(nowNanos)
    }

    fun onFrame(features: FaceFeatures, nowNanos: Long) {
        if (!on) return
        face = features
        faceAt = nowNanos
    }

    private fun compose(nowNanos: Long): Diagnosis {
        val now = face?.takeIf { nowNanos - faceAt < STALE_NANOS }
        return read().copy(
            seesFace = now?.facePresent,
            distanceCm = now?.headZ?.known(),
            pitch = now?.headPitch?.known(),
            yaw = now?.headYaw?.known(),
            lux = light.lux.known(),
        )
    }

    private companion object {
        /** Posição de uma câmera que parou não é a de agora. */
        const val STALE_NANOS = 1_000_000_000L
    }
}

/** `null` no lugar de `NaN`, para a tela não inventar um zero. */
internal fun Float.known(): Float? = takeIf { it.isFinite() }

/**
 * As chamadas da campainha desta abertura. Conta quando a chamada **começa**, e não cada pedido: pedir de novo com ela em curso é a mesma.
 * A que volta sozinha depois de uma queda não é do olhar nem do toque e fica à parte; se ninguém a silenciar, conta em [unanswered] como as
 * outras. O teste da campainha não é chamada e não passa por aqui.
 */
class BellTally {
    var byGaze = 0
        private set
    var byTouch = 0
        private set
    var resumed = 0
        private set

    /** Pararam pelo teto de tempo. */
    var unanswered = 0
        private set

    /** O último pedido foi por toque; `null` = ninguém pediu ainda, e a chamada que começar é a retomada, que só vem antes de todas. */
    private var touch: Boolean? = null
    private var before = BellState()

    fun asked(byTouch: Boolean) {
        touch = byTouch
    }

    fun onState(now: BellState) {
        // Silenciada logo ao começar, a chamada pode só aparecer aqui já silenciada.
        val began = (now.isActive && !before.isActive) || (now.startedAtEpochMillis != null && now.startedAtEpochMillis != before.startedAtEpochMillis)
        if (began) when (touch) {
            true -> byTouch++
            false -> byGaze++
            null -> resumed++
        }
        if (before.isActive && now.phase == BellPhase.IDLE) unanswered++
        before = now
    }
}

/**
 * Quantas vezes a câmera e a leitura do rosto pararam. Conta pelo que se vê, e não pelos eventos: a câmera que outro app tomou, ou que se
 * calou, não deixa evento, e cada nova tentativa da mesma falha deixa um. A parada só acaba com quadro novo: o erro some antes de a câmera voltar.
 */
class StopTally(private val log: CountingLog) {
    var camera = 0
        private set
    var faceRead = 0
        private set
    private var stopped = false
    private var landmarkerErrors = 0

    fun onStatus(now: Tracking) {
        if (stopped || !now.stops) return
        stopped = true
        if (log.count(EventCode.LANDMARKER_ERROR) > landmarkerErrors) faceRead++ else camera++
    }

    fun onFrame(now: Tracking) {
        if (!stopped || now.stops) return
        stopped = false
        landmarkerErrors = log.count(EventCode.LANDMARKER_ERROR)
    }

    private val Tracking.stops get() = this == Tracking.CAMERA_ERROR || this == Tracking.NO_FRAMES
}

/** Repassa a [inner] e conta quantas vezes veio cada código. Os números que vêm junto não ficam. De qualquer thread. */
class CountingLog(private val inner: SafeLog) : SafeLog {
    private val counts = AtomicIntegerArray(EventCode.entries.size)

    fun count(code: EventCode): Int = counts.get(code.ordinal)

    override fun event(code: EventCode, v1: Long, v2: Long, v3: Long) {
        counts.incrementAndGet(code.ordinal)
        inner.event(code, v1, v2, v3)
    }
}
