package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.FeatureSource
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * [FeatureSource] que toca uma série (do gerador sintético ou de um `.ffs`) em vez da câmera.
 *
 * @param frames série a tocar (iterada a cada coleta; fluxo frio, como a fonte real: cada coleta toca a série inteira).
 * @param clock se dado, é posto no `tsNanos` de cada quadro antes de emiti-lo. Como o relógio é monotônico, uma coleta
 *   que começaria antes do tempo atual (ex.: a 2ª coleta) é **deslocada**: todos os `tsNanos` emitidos ganham
 *   `clock.nowNanos() - primeiroTs`, de modo que o 1º quadro sai no tempo atual do relógio (igual ao último quadro da
 *   coleta anterior, se nada avançou o relógio; avance-o antes de coletar para ter um intervalo). Sem deslocamento
 *   quando o relógio ainda não passou do 1º quadro. Sem [clock], os quadros saem como estão.
 * @param paced se `true`, espera entre quadros conforme os `tsNanos` (com `runTest`, em tempo virtual; resolução de
 *   1 ms sem acumular erro). Se `false`, emite tudo sem esperar.
 * @param failAtEnd se dado, encerra o fluxo com [FeatureSourceException] após o último quadro (simula falha da câmera).
 */
class FakeFeatureSource(
    private val frames: Sequence<FaceFeatures>,
    private val clock: FakeClock? = null,
    private val paced: Boolean = false,
    private val failAtEnd: EventCode? = null,
) : FeatureSource {
    constructor(frames: List<FaceFeatures>, clock: FakeClock? = null, paced: Boolean = false, failAtEnd: EventCode? = null) :
        this(frames.asSequence(), clock, paced, failAtEnd)

    /** Quantas vezes o fluxo foi coletado (a fonte real aceita um coletor por vez). */
    var collections: Int = 0
        private set

    override val features: Flow<FaceFeatures> = flow {
        collections++
        var firstTs = 0L
        var offset = 0L
        var waitedMillis = 0L
        frames.forEachIndexed { i, frame ->
            if (i == 0) {
                firstTs = frame.tsNanos
                offset = clock?.let { (it.nowNanos() - firstTs).coerceAtLeast(0L) } ?: 0L
            }
            if (paced) {
                val targetMillis = (frame.tsNanos - firstTs) / 1_000_000L
                if (targetMillis > waitedMillis) {
                    delay(targetMillis - waitedMillis)
                    waitedMillis = targetMillis
                }
            }
            val out = if (offset == 0L) frame else frame.copy(tsNanos = frame.tsNanos + offset)
            clock?.setNanos(out.tsNanos)
            emit(out)
        }
        if (failAtEnd != null) throw FeatureSourceException(failAtEnd)
    }
}
