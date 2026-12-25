package io.github.takeshinishikawa.comunicador.interaction

/**
 * Força mínima do olhar num lado, em frações do extremo calibrado. `GazeSample.confidence` do estimador de direção é
 * essa fração quando a direção é um lado. Valor escolhido na tabela de repouso (`tools/replay/AGENTS.md`): 0,70 deixa
 * passar o dobro de falsos; 0,80 perde quem só chega a 80% do extremo.
 */
internal const val MIN_STRENGTH = 0.75f

/**
 * Força de um olhar sustentado: média desde o começo, com piso para a média dos últimos ~[RECENT_MILLIS] ms.
 *
 * É o que separa olhar de propósito (perto do extremo calibrado) de repouso com o vertical deslocado, que passa do limiar
 * do estimador e fica nele pela histerese, mas é fraco. Média, e não limiar por quadro, para não punir o tremor de quem
 * olha firme; o piso recente impede que uma olhada forte que já acabou seja completada pelo repouso.
 *
 * Quadro quase no centro ainda chamado de lado é uma saída curta que o estimador está ignorando (tremor de ida e volta):
 * também não entra na conta. Se o olhar saiu mesmo, a direção muda em seguida.
 *
 * @param minRecent piso da parte recente.
 */
internal class GazeStrength(private val minRecent: Float) {
    private var whole = 0f
    private var recent = 0f

    val isEnough: Boolean get() = whole >= MIN_STRENGTH && recent >= minRecent

    /** Quanto do mínimo já há, até 1: segura o progresso mostrado enquanto o olhar é fraco. */
    val ratio: Float get() = minOf(whole / MIN_STRENGTH, recent / minRecent, 1f)

    /** O olhar largou o lado, mesmo que o estimador ainda o segure pela histerese. */
    val hasFaded: Boolean get() = recent < FADED

    /** Um quadro de [dtNanos]; [spanNanos] = duração do olhar até aqui, ele incluído. O primeiro quadro recomeça a conta. */
    fun add(strength: Float, dtNanos: Long, spanNanos: Long) {
        if (strength < SHORT_EXIT && dtNanos < spanNanos) return
        whole = mean(whole, strength, dtNanos, spanNanos)
        recent = mean(recent, strength, dtNanos, minOf(spanNanos, RECENT_MILLIS * NANOS_PER_MILLI))
    }

    private fun mean(mean: Float, value: Float, dtNanos: Long, spanNanos: Long): Float =
        if (dtNanos >= spanNanos) value else mean + (value - mean) * (dtNanos.toFloat() / spanNanos)

    private companion object {
        const val RECENT_MILLIS = 300L

        /** Limiar de saída padrão do estimador. */
        const val SHORT_EXIT = 0.3f
        const val FADED = 0.5f
    }
}
