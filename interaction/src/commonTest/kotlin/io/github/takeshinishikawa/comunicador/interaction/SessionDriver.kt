package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.GazeAvailability
import io.github.takeshinishikawa.comunicador.core.model.GazeSample
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.core.port.Keyboard
import io.github.takeshinishikawa.comunicador.core.testing.FakeClock
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppUiState
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.core.ui.UiAction

internal val SELECTED: AppEffect = AppEffect.Cue(CueKind.SELECTED)
internal val LOOK_AT_CENTER: AppEffect = AppEffect.Cue(CueKind.LOOK_AT_CENTER)

/**
 * Sessão com duas bases de tempo de propósito distantes: quadros a ~30 fps perto do zero, relógio em 9.000 s. Cada
 * quadro também anda o relógio e, a cada 5 quadros, chama `onTick`.
 */
internal class SessionDriver(
    settings: AppSettings = AppSettings(), tree: PhraseTree = testTree, available: Boolean = true, keyboard: Keyboard? = null,
) {
    val session = TalkSession(tree, settings, keyboard)
    val clock = FakeClock(9_000_000_000_000L)
    var frameNanos = 1_000L
    private var frames = 0

    init {
        if (available) session.onGazeAvailability(GazeAvailability.Available)
    }

    val state: AppUiState get() = session.state

    /** Olha para [direction] por [millis] (o último quadro cai no máximo em [millis]). */
    fun look(direction: Direction, millis: Long, strength: Float = 1f): List<AppEffect> {
        val out = ArrayList<AppEffect>()
        repeat((millis * 1_000_000L / FRAME_NANOS).toInt()) { out += frame(direction, strength) }
        return out
    }

    fun frame(direction: Direction, strength: Float = 1f): List<AppEffect> {
        frameNanos += FRAME_NANOS
        clock.advanceNanos(FRAME_NANOS)
        val out = ArrayList(session.onGaze(GazeSample(frameNanos, direction, if (direction == Direction.UNKNOWN) 0f else strength)))
        if (++frames % 5 == 0) out += session.onTick(clock.nowNanos())
        return out
    }

    fun center(millis: Long = 400L) = look(Direction.CENTER, millis)

    /** Milissegundos olhando [direction] até sair um efeito que satisfaz [stop]; `null` se não sair em [limit]. */
    fun millisUntil(direction: Direction, limit: Long = 20_000L, stop: (AppEffect) -> Boolean): Long? {
        val start = frameNanos
        while (frameNanos - start < limit * 1_000_000L) {
            if (frame(direction).any(stop)) return (frameNanos - start) / 1_000_000L
        }
        return null
    }

    fun touch(action: UiAction): List<AppEffect> = session.onAction(action, clock.nowNanos())

    /** Só o relógio anda: nenhum quadro chega. */
    fun ticks(millis: Long): List<AppEffect> {
        val out = ArrayList<AppEffect>()
        repeat((millis / 100).toInt()) {
            clock.advanceMillis(100)
            out += session.onTick(clock.nowNanos())
        }
        return out
    }

    fun finishSpeech(): List<AppEffect> {
        return session.onSpeech(SpeechUpdate.Finished(checkNotNull(state.speaking)))
    }
}
