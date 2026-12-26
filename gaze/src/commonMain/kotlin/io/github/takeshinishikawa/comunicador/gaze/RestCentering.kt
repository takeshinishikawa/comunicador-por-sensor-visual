package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.abs
import kotlin.math.sign

/**
 * Parâmetros do [RestCentering], em frações do extremo vertical calibrado. Valores escolhidos em repouso **simulado**
 * (`tools/replay/AGENTS.md`), não no aparelho.
 */
data class RestCenteringParams(
    /** Velocidade máxima com que o descanso aprendido anda, por segundo. */
    val ratePerSecond: Float = 0.1f,
    /** Só quadros a até isto do centro **calibrado** ensinam: mais longe é escolha, gesto ou outra coisa que não é descanso. */
    val window: Float = 0.6f,
    /** O máximo do descanso torto que é descontado. */
    val maxShift: Float = 0.22f,
    /** Fração do extremo que quem recebe a direção exige para escolher (`MIN_STRENGTH` de `:interaction`). */
    val requiredStrength: Float = 0.75f,
    /** Teto do quanto essa exigência sobe, só do lado do desvio. */
    val maxExtraStrength: Float = 0.2f,
    /** Descanso muito torto: a exigência sobe [extraPerSkew] por unidade além de [plainSkew]. */
    val plainSkew: Float = 0.42f,
    val extraPerSkew: Float = 2f,
    /** Descanso trêmulo: sobe [extraPerNoise] por unidade de ruído (distância média do descanso) além de [quietNoise]. */
    val quietNoise: Float = 0.1f,
    val extraPerNoise: Float = 1f,
    val noiseMemorySeconds: Float = 20f,
    /**
     * Parte dos quadros recentes dentro de [window]. Abaixo de [minRestShare] a pessoa descansa além do que dá para corrigir
     * (o celular saiu do lugar: é caso de calibrar de novo), e nada mais é descontado até ela passar de [backRestShare].
     * Quem responde sem parar fica acima.
     */
    val minRestShare: Float = 0.15f,
    val backRestShare: Float = 0.3f,
    val shareMemorySeconds: Float = 60f,
    /** Sem ver os olhos abertos por mais que isto (rosto ausente, app em segundo plano), esquece o que aprendeu. */
    val forgetMillis: Long = 10_000L,
) {
    init {
        require(ratePerSecond > 0f && window > 0f && noiseMemorySeconds > 0f && shareMemorySeconds > 0f && forgetMillis >= 0L) { "velocidade, janela ou memória inválida" }
        require(maxShift > 0f && maxShift < requiredStrength) { "maxShift deve ficar entre 0 e requiredStrength" }
        require(maxExtraStrength >= 0f && requiredStrength + maxExtraStrength <= 1f) { "a exigência não pode passar do extremo calibrado" }
        require(plainSkew >= 0f && extraPerSkew >= 0f && quietNoise >= 0f && extraPerNoise >= 0f) { "descanso ou ruído inválido" }
        require(minRestShare in 0f..backRestShare && backRestShare < 1f) { "parte de descanso inválida" }
    }
}

/**
 * Aprende para onde a pessoa **descansa** na vertical e o desconta (TK-082). Quem descansa um pouco acima ou abaixo do centro
 * calibrado fica perto do limiar o tempo todo: o olhar custa a armar (a resposta não sai) e às vezes escolhe sozinho. Só o
 * sinal normalizado entra; ficam três números em RAM.
 *
 * **Só enfraquece, nunca fortalece:** o valor corrigido é zero ou do mesmo lado do calibrado, e nunca maior que ele. Um
 * descanso aprendido errado (leitura de um lado, mudança de posição) não deixa nenhum lado mais fácil do que era.
 *
 * - **Do lado do descanso:** zero até [RestCenteringParams.maxShift]; daí cresce em linha reta até valer
 *   [RestCenteringParams.requiredStrength] na exigência desta pessoa, que é a de sempre ou, com descanso muito torto ou
 *   trêmulo, até [RestCenteringParams.maxExtraStrength] acima dela, sempre aquém do extremo calibrado.
 * - **Do outro lado:** igual ao calibrado.
 */
internal class RestCentering(private val params: RestCenteringParams) {
    /** Onde a pessoa descansa, a partir do centro calibrado. */
    private var rest = 0f

    /** Distância média de [rest] nos quadros de descanso. */
    private var noise = params.quietNoise

    /** Parte dos quadros recentes que era descanso. */
    private var share = 1f
    private var tooFar = false

    fun reset() {
        rest = 0f
        noise = params.quietNoise
        share = 1f
        tooFar = false
    }

    /** Vertical normalizado [v] (1 = extremo) com o descanso descontado. */
    fun correct(v: Float): Float {
        if (v * rest <= 0f || tooFar) return v
        val skew = abs(rest)
        val shift = minOf(skew, params.maxShift)
        val beyond = abs(v) - shift
        if (beyond <= 0f) return 0f
        val extra = params.extraPerSkew * (skew - params.plainSkew).coerceAtLeast(0f) +
            params.extraPerNoise * (noise - params.quietNoise).coerceAtLeast(0f) * (shift / params.maxShift)
        val required = params.requiredStrength + extra.coerceAtMost(params.maxExtraStrength)
        return sign(v) * minOf(abs(v), beyond * params.requiredStrength / (required - shift))
    }

    /** Um quadro de olho aberto que não é olhar para o lado, [dtNanos] depois do anterior. */
    fun update(v: Float, dtNanos: Long) {
        val seconds = dtNanos / 1e9f
        val resting = abs(v) <= params.window
        share += ((if (resting) 1f else 0f) - share) * (seconds / params.shareMemorySeconds).coerceAtMost(1f)
        tooFar = share < if (tooFar) params.backRestShare else params.minRestShare
        if (!resting) return
        val d = v - rest
        noise += (abs(d) - noise) * (seconds / params.noiseMemorySeconds).coerceAtMost(1f)
        // Passo limitado, e não média: fica no meio dos quadros, e olhada curta ou piscada mal detectada pesam pouco.
        rest += params.ratePerSecond * seconds * (d / SOFT_ZONE).coerceIn(-1f, 1f)
    }

    private companion object {
        /** Perto do descanso o passo diminui, para ele não tremer. */
        const val SOFT_ZONE = 0.1f
    }
}
