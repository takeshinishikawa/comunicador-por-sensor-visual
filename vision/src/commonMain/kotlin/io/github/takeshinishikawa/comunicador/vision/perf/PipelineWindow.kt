package io.github.takeshinishikawa.comunicador.vision.perf

/** Base de tempo em que a câmera carimba o quadro (o carimbo do sensor não tem base garantida entre aparelhos). */
enum class SensorTimeBase {
    /** `elapsedRealtime` (mesma base do relógio do pipeline). */
    REALTIME,

    /** `uptimeMillis` (não conta o tempo dormindo). */
    UPTIME,

    /** Nenhuma base plausível (carimbo fora de 0..1 s nas duas): a etapa "câmera" fica sem amostra. */
    UNKNOWN,
}

/**
 * Janela de desempenho do pipeline de câmera (TK-039/041/045), só números: resultados entregues e tempo por etapa,
 * desde o último zerar (início da coleta ou leitura com `reset`).
 *
 * Etapas (por quadro que virou resultado):
 * - [camera]: do carimbo do sensor até o quadro chegar ao analisador (exposição/ISP/fila do CameraX). Depende da base
 *   do carimbo ([sensorTimeBase]); sem base plausível, sem amostras.
 * - [conversion]: do quadro chegar até ser entregue ao Landmarker (porteiro + cópia RGBA → `Bitmap`).
 * - [inference]: do envio ao resultado do Landmarker.
 * - [extraction]: do resultado às características (`FaceFeatures`) prontas para sair do módulo.
 *
 * O que vem depois (fila até o consumidor, estimador, desenho na tela) é medido por quem consome.
 *
 * @property windowNanos duração da janela; [fps] = resultados por segundo nela.
 */
data class PipelineWindow(
    val windowNanos: Long,
    val results: Int,
    val faceResults: Int,
    val camera: StageStats,
    val conversion: StageStats,
    val inference: StageStats,
    val extraction: StageStats,
    val sensorTimeBase: SensorTimeBase,
) {
    val fps: Float get() = if (windowNanos <= 0) 0f else results * 1_000_000_000f / windowNanos

    /** Fração dos resultados com rosto (0..1), `NaN` sem resultados. */
    val faceFraction: Float get() = if (results == 0) Float.NaN else faceResults.toFloat() / results

    companion object {
        val EMPTY: PipelineWindow = PipelineWindow(
            0, 0, 0, StageStats.EMPTY, StageStats.EMPTY, StageStats.EMPTY, StageStats.EMPTY, SensorTimeBase.UNKNOWN,
        )
    }
}

/**
 * Acumula as etapas por quadro para [PipelineWindow]. Uma thread por vez (a do pipeline). Sem alocação por quadro.
 */
internal class StageRecorder {
    private val camera = LatencyHistogram()
    private val conversion = LatencyHistogram()
    private val inference = LatencyHistogram()
    private val extraction = LatencyHistogram()
    private var startNanos = 0L
    private var results = 0
    private var faces = 0
    private var timeBase = SensorTimeBase.UNKNOWN

    /** Zera tudo e começa a janela em [nowNanos]. */
    fun reset(nowNanos: Long) {
        camera.reset()
        conversion.reset()
        inference.reset()
        extraction.reset()
        startNanos = nowNanos
        results = 0
        faces = 0
    }

    /** Um resultado: tempos de cada etapa em ns (negativo = sem medida, ex.: carimbo do sensor sem base). */
    fun onResult(
        cameraNanos: Long,
        conversionNanos: Long,
        inferenceNanos: Long,
        extractionNanos: Long,
        facePresent: Boolean,
        sensorTimeBase: SensorTimeBase,
    ) {
        results++
        if (facePresent) faces++
        if (cameraNanos >= 0) camera.addNanos(cameraNanos)
        conversion.addNanos(conversionNanos)
        inference.addNanos(inferenceNanos)
        extraction.addNanos(extractionNanos)
        if (sensorTimeBase != SensorTimeBase.UNKNOWN) timeBase = sensorTimeBase
    }

    /** Janela desde o último zerar até [nowNanos]; com [reset], zera e começa outra em [nowNanos]. */
    fun snapshot(nowNanos: Long, reset: Boolean): PipelineWindow {
        val w = PipelineWindow(
            windowNanos = nowNanos - startNanos,
            results = results,
            faceResults = faces,
            camera = camera.stats(),
            conversion = conversion.stats(),
            inference = inference.stats(),
            extraction = extraction.stats(),
            sensorTimeBase = timeBase,
        )
        if (reset) reset(nowNanos)
        return w
    }
}

/**
 * Base plausível do carimbo do sensor [sensorNanos]: `elapsedRealtime` ([realtimeNowNanos]) ou `uptime`
 * ([uptimeNowNanos]), a primeira em que o atraso até agora fica entre 0 e [maxLagNanos]; senão [SensorTimeBase.UNKNOWN].
 * [declaredRealtime] = a câmera declara `SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME`: a base é essa, sem adivinhar (atraso
 * fora da faixa = carimbo inválido). Sem a declaração, a origem é desconhecida e vale a plausível.
 */
internal fun sensorTimeBaseOf(
    sensorNanos: Long,
    realtimeNowNanos: Long,
    uptimeNowNanos: Long,
    maxLagNanos: Long = 1_000_000_000L,
    declaredRealtime: Boolean = false,
): SensorTimeBase = when {
    realtimeNowNanos - sensorNanos in 0..maxLagNanos -> SensorTimeBase.REALTIME
    declaredRealtime -> SensorTimeBase.UNKNOWN
    uptimeNowNanos - sensorNanos in 0..maxLagNanos -> SensorTimeBase.UPTIME
    else -> SensorTimeBase.UNKNOWN
}

/** Atraso do sensor até agora na [base] escolhida por [sensorTimeBaseOf], ou -1 sem base. */
internal fun sensorLagNanos(sensorNanos: Long, realtimeNowNanos: Long, uptimeNowNanos: Long, base: SensorTimeBase): Long =
    when (base) {
        SensorTimeBase.REALTIME -> realtimeNowNanos - sensorNanos
        SensorTimeBase.UPTIME -> uptimeNowNanos - sensorNanos
        SensorTimeBase.UNKNOWN -> -1L
    }
