package io.github.takeshinishikawa.comunicador.vision.camera

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Porteiro de quadros da análise de câmera (TK-024, arquitetura §4): **no máximo 1 quadro em voo** até o Landmarker
 * devolver o resultado, limitador de taxa e descarte de resultados fora de ordem.
 *
 * Threads: [tryAcquire] só na thread de análise (uma por vez); [release] e [acceptResult] em qualquer thread.
 * Sem alocação por quadro.
 *
 * @param targetFps fps alvo e **teto** (TK-039): cada quadro admitido agenda o próximo para 1 intervalo depois
 *   (`1000 / targetFps` ms); um quadro é admitido se chega até 1/4 de intervalo antes desse prazo (folga para jitter:
 *   uma câmera exatamente no fps alvo não é cortada pela metade). O prazo avança 1 intervalo por quadro admitido, então
 *   a média nunca passa do teto, qualquer que seja o fps da câmera (20, 24, 30, 60...). Depois de um buraco (rosto
 *   ocupado, câmera lenta) o crédito acumulado é de no máximo 1 intervalo.
 * @param staleAfterMillis se o resultado de um quadro não volta neste prazo, o porteiro libera sozinho (o Landmarker
 *   pode descartar quadros internamente sem chamar o ouvinte); evita travar o fluxo para sempre.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class FrameGate(targetFps: Int, private val staleAfterMillis: Long = DEFAULT_STALE_MILLIS) {
    init {
        require(targetFps in 1..60) { "targetFps fora de 1..60" }
        require(staleAfterMillis > 0) { "staleAfterMillis deve ser > 0" }
    }

    private val intervalMillis: Long = 1000L / targetFps
    private val toleranceMillis: Long = intervalMillis / 4

    /** Carimbo (ms) do quadro em voo, ou [NONE]. */
    private val inFlightToken = AtomicLong(NONE)
    private val lastResultMillis = AtomicLong(Long.MIN_VALUE)

    /** Só a thread de análise escreve. */
    private var lastSubmittedMillis: Long = Long.MIN_VALUE

    /** Prazo (ms) do próximo quadro pelo teto de fps; só a thread de análise escreve. */
    private var nextDueMillis: Long = Long.MIN_VALUE

    private val admittedCount = AtomicLong(0)
    private val droppedBusyCount = AtomicLong(0)
    private val droppedRateCount = AtomicLong(0)
    private val staleReleaseCount = AtomicLong(0)
    private val outOfOrderCount = AtomicLong(0)

    /**
     * Tenta admitir um quadro que chegou em [nowMillis] (relógio monotônico, ms ≥ 0).
     * @return carimbo estritamente crescente (ms) para entregar ao Landmarker, ou [NONE] se o quadro deve ser
     *   descartado (o chamador fecha o quadro na hora).
     */
    fun tryAcquire(nowMillis: Long): Long {
        val current = inFlightToken.load()
        if (current != NONE) {
            if (nowMillis - current < staleAfterMillis) {
                droppedBusyCount.incrementAndFetch()
                return NONE
            }
            // Resultado nunca veio: libera. Se o ouvinte liberou ao mesmo tempo, tanto faz.
            if (inFlightToken.compareAndSet(current, NONE)) staleReleaseCount.incrementAndFetch()
        }
        if (nextDueMillis != Long.MIN_VALUE && nowMillis < nextDueMillis - toleranceMillis) {
            droppedRateCount.incrementAndFetch()
            return NONE
        }
        val base = if (nextDueMillis == Long.MIN_VALUE || nowMillis - nextDueMillis > intervalMillis) {
            nowMillis
        } else {
            nextDueMillis
        }
        nextDueMillis = base + intervalMillis
        val token = if (lastSubmittedMillis == Long.MIN_VALUE || nowMillis > lastSubmittedMillis) {
            nowMillis
        } else {
            lastSubmittedMillis + 1
        }
        lastSubmittedMillis = token
        inFlightToken.store(token)
        admittedCount.incrementAndFetch()
        return token
    }

    /** Libera o quadro [token] (resultado entregue, erro ou falha ao enviar). Ignora um carimbo que já não está em voo. */
    fun release(token: Long) {
        inFlightToken.compareAndSet(token, NONE)
    }

    /** `true` se o resultado de carimbo [tsMillis] é mais novo que o último aceito; senão conta como fora de ordem. */
    fun acceptResult(tsMillis: Long): Boolean {
        while (true) {
            val last = lastResultMillis.load()
            if (tsMillis <= last) {
                outOfOrderCount.incrementAndFetch()
                return false
            }
            if (lastResultMillis.compareAndSet(last, tsMillis)) return true
        }
    }

    /** Quadros em voo agora: 0 ou 1. */
    val inFlight: Int get() = if (inFlightToken.load() == NONE) 0 else 1
    val admitted: Long get() = admittedCount.load()
    val droppedBusy: Long get() = droppedBusyCount.load()
    val droppedRate: Long get() = droppedRateCount.load()
    val staleReleases: Long get() = staleReleaseCount.load()
    val outOfOrder: Long get() = outOfOrderCount.load()

    companion object {
        const val NONE: Long = -1L
        const val DEFAULT_STALE_MILLIS: Long = 1_000L
    }
}
