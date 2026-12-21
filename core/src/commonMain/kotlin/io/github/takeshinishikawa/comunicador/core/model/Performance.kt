package io.github.takeshinishikawa.comunicador.core.model

/** Faixa do aparelho (especificação, painel de aparelhos). Provisória pela sonda; refinada pelo benchmark. */
enum class DeviceTier {
    /** Mínima: 2–3 GB de RAM, Android Go. */
    E0,

    /** Referência: ~4 GB (Helio G85, Unisoc T606, Snapdragon 680). */
    E1,

    /** Intermediária. */
    M,

    /** Topo de linha. */
    T,
}

/** Onde roda a inferência do Face Landmarker. */
enum class InferenceDelegate { GPU, CPU }

/**
 * Um degrau da escada de desempenho (arquitetura §5): o que a câmera e o Landmarker devem usar.
 * Resolução nunca muda sozinha em sessão (D05).
 */
data class PipelineConfig(
    val width: Int,
    val height: Int,
    val targetFps: Int,
    val delegate: InferenceDelegate,
    /** Threads de CPU do Landmarker (ignorado com [InferenceDelegate.GPU]). */
    val cpuThreads: Int,
    val blendshapesEnabled: Boolean,
) {
    init {
        require(width > 0 && height > 0) { "resolução inválida" }
        require(targetFps in 1..60) { "targetFps fora de 1..60" }
        require(cpuThreads in 1..8) { "cpuThreads fora de 1..8" }
    }
}

/** Estado medido do pipeline ao vivo, exposto por `:vision` para o `AdaptiveController` e o laboratório. */
data class PerfState(
    val config: PipelineConfig,
    /** Degrau atual da escada (0 = melhor). */
    val ladderStep: Int,
    val measuredFps: Float,
    val inferenceP50Millis: Float,
    val inferenceP95Millis: Float,
)
