package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction

/**
 * Permanência do olhar numa direção (TK-081). Conta só tempo coberto por quadros: quem chama passa o Δt.
 *
 * Aguardando saída ([armed] = `false`) → parada → enchendo ([direction] e [fraction]) → escolhida → aguardando saída.
 * - **Armar:** nada conta até juntar [Config.armMillis] de CENTRO; fora do centro essa conta decai a 1/3 da velocidade.
 *   Vale depois de cada escolha e de cada [disarm] (tela nova, toque, rosto perdido).
 * - **Encher:** cada lado tem a sua conta. Fora do lado ela decai a 1/3 da velocidade; fora dele por mais de
 *   [Config.breakMillis] seguidos, zera (o decaimento sozinho escolheria um olhar que passa só parte do tempo no lado).
 * - **Força:** além do tempo, o olhar no lado precisa ser forte ([GazeStrength]).
 *
 * Sem alocação por quadro; uma thread por vez.
 */
internal class DwellMachine(private val config: Config = Config()) {
    data class Config(val armMillis: Long = 300L, val breakMillis: Long = 250L)

    /** O olhar já passou pelo centro: um lado olhado agora conta. */
    var armed: Boolean = false
        private set

    /** Lado mais cheio e a fração dele; `null` e 0 se nenhum. */
    var direction: Direction? = null
        private set
    var fraction: Float = 0f
        private set

    private var centerNanos = 0L
    private val filled = LongArray(SIDES.size)
    private val away = LongArray(SIDES.size)
    private val strengths = Array(SIDES.size) { GazeStrength(minRecent = 0.6f) }

    /** Volta a exigir o centro e esvazia tudo. */
    fun disarm() {
        armed = false
        centerNanos = 0L
        clear()
    }

    /**
     * Um quadro com olhar conhecido (nunca [Direction.UNKNOWN]), [dtNanos] depois do anterior.
     * @param strength força do olhar no lado, 0..1 (1 = extremo calibrado); no centro não é usada.
     * @param dwellMillis permanência pedida em cada lado; 0 = o lado não escolhe nada agora.
     * @return o lado escolhido neste quadro, ou `null`.
     */
    fun onSample(gaze: Direction, strength: Float, dtNanos: Long, dwellMillis: (Direction) -> Long): Direction? {
        if (!armed) {
            centerNanos = if (gaze == Direction.CENTER) centerNanos + dtNanos else decay(centerNanos, dtNanos)
            armed = centerNanos >= config.armMillis * NANOS_PER_MILLI
            return null
        }
        direction = null
        fraction = 0f
        for (i in SIDES.indices) {
            val side = SIDES[i]
            val dwell = dwellMillis(side) * NANOS_PER_MILLI
            when {
                dwell == 0L -> filled[i] = 0L
                gaze == side -> {
                    away[i] = 0L
                    filled[i] = (filled[i] + dtNanos).coerceAtMost(dwell)
                    strengths[i].add(strength, dtNanos, filled[i])
                    if (filled[i] >= dwell && strengths[i].isEnough) {
                        disarm()
                        return side
                    }
                }
                else -> {
                    away[i] += dtNanos
                    filled[i] = if (away[i] > config.breakMillis * NANOS_PER_MILLI) 0L else decay(filled[i], dtNanos)
                }
            }
            if (filled[i] > 0L) {
                val f = filled[i].toFloat() / dwell * strengths[i].ratio // cheio = escolhido
                if (f > fraction) {
                    direction = side
                    fraction = f
                }
            }
        }
        return null
    }

    /**
     * Um quadro em que nada pode ser escolhido (fala em curso). O centro arma como sempre; olhar para um lado gasta o
     * armamento, para o olhar que acompanhou a fala não virar escolha quando ela acaba.
     */
    fun onBlockedSample(gaze: Direction, dtNanos: Long) {
        if (armed && gaze != Direction.CENTER) disarm() else onSample(gaze, 0f, dtNanos) { 0L }
    }

    private fun clear() {
        filled.fill(0L)
        away.fill(0L)
        direction = null
        fraction = 0f
    }

    private fun decay(value: Long, dtNanos: Long): Long = (value - dtNanos / 3).coerceAtLeast(0L)

    private companion object {
        val SIDES = arrayOf(Direction.LEFT, Direction.RIGHT, Direction.UP, Direction.DOWN)
    }
}

internal const val NANOS_PER_MILLI = 1_000_000L
