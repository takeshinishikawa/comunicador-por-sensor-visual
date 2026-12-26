package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs

/**
 * Parâmetros do [RestCentering], em frações do extremo vertical calibrado. Valores escolhidos em repouso **simulado**
 * (`tools/replay/AGENTS.md`), não no aparelho.
 */
data class RestCenteringParams(
    /** Velocidade máxima do centro, por segundo: 0,4 de desvio leva ~4 s; uma escolha de 1 s quase não o move. */
    val ratePerSecond: Float = 0.1f,
    /** Olhar mais longe do centro atual do que isto é tratado como escolha: não move o centro nem entra no ruído. */
    val window: Float = 0.5f,
    /** Desvio máximo do centro em relação ao calibrado. */
    val maxShift: Float = 0.5f,
    /** Tempo acumulado fora da [window] a partir do qual é mudança de posição, não escolha, e o centro anda assim mesmo. */
    val farMillis: Long = 8_000L,
    /** O extremo exigido fica a pelo menos isto × o ruído do repouso; menor alcança mais fácil e aciona mais sozinho. */
    val noiseMargin: Float = 5.5f,
    /** Fração do extremo que quem recebe a direção exige para escolher (`MIN_STRENGTH` de `:interaction`). */
    val requiredStrength: Float = 0.75f,
    /** Memória do ruído, e o ruído suposto antes de haver medida. */
    val noiseMemorySeconds: Float = 20f,
    val initialNoise: Float = 0.15f,
) {
    init {
        require(ratePerSecond > 0f && window > 0f && farMillis >= 0L) { "velocidade, janela ou espera inválida" }
        require(maxShift >= 0f && maxShift < requiredStrength && requiredStrength <= 1f) { "maxShift deve ficar abaixo de requiredStrength" }
        require(noiseMargin >= 0f && noiseMemorySeconds > 0f && initialNoise >= 0f) { "ruído inválido" }
    }
}

/**
 * Refaz o centro **vertical** com o olhar em repouso (TK-082): quem descansa um pouco acima ou abaixo do centro calibrado
 * fica perto do limiar o tempo todo e aciona sozinho. Só o sinal normalizado entra; ficam dois números em RAM.
 *
 * - **Centro** ([shift]): anda devagar para o meio dos quadros de repouso (mediana, não média, para a piscada mal
 *   detectada e a olhada curta pesarem pouco).
 * - **Escala do lado do desvio:** descontar o desvio e mais nada tornaria inalcançável o extremo para o qual a pessoa já
 *   descansa inclinada. Desse lado a escala encolhe até a exigência valer, no sinal calibrado, o mesmo que sem
 *   correção; encolhe menos se o repouso dela for ruidoso ([RestCenteringParams.noiseMargin]). Assim o lado do desvio nunca
 *   fica mais fácil do que era. O outro lado conta a partir do centro novo.
 */
internal class RestCentering(private val params: RestCenteringParams) {
    var shift = 0f
        private set

    /** Distância média do centro em repouso. */
    private var noise = params.initialNoise
    private var farNanos = 0L

    fun reset() {
        shift = 0f
        noise = params.initialNoise
        farNanos = 0L
    }

    /** Vertical normalizado [v] visto do centro atual; ainda 1 = extremo. */
    fun correct(v: Float): Float {
        val d = v - shift
        return d / scale(d)
    }

    private fun scale(d: Float): Float =
        if (d * shift <= 0f) 1f else maxOf(1f - abs(shift) / params.requiredStrength, params.noiseMargin * noise).coerceAtMost(1f)

    /** Um quadro de olho aberto que não é olhar para o lado, [dtNanos] depois do anterior. */
    fun update(v: Float, dtNanos: Long) {
        val d = v - shift
        val seconds = dtNanos / 1e9f
        if (abs(d) > minOf(params.window, params.requiredStrength * scale(d))) {
            farNanos += dtNanos
            if (farNanos < params.farMillis * 1_000_000L) return
        } else {
            farNanos = (farNanos - dtNanos).coerceAtLeast(0L)
            noise += (abs(d) - noise) * (seconds / params.noiseMemorySeconds).coerceAtMost(1f)
        }
        val step = params.ratePerSecond * seconds * (d / SOFT_ZONE).coerceIn(-1f, 1f)
        shift = (shift + step).coerceIn(-params.maxShift, params.maxShift)
    }

    private companion object {
        /** Perto do centro o passo diminui, para ele não tremer. */
        const val SOFT_ZONE = 0.1f
    }
}
