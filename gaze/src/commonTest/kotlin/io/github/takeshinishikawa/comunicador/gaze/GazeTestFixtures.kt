package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticParams
import io.github.takeshinishikawa.comunicador.core.testing.SyntheticSeries
import io.github.takeshinishikawa.comunicador.core.testing.TargetStep

internal const val FRAME_NANOS_30FPS: Long = 1_000_000_000L / 30

/** Quadro feito à mão: íris (x, y) nos dois olhos; blendshapes verticais `up`/`down`. */
internal fun face(
    ts: Long,
    irisX: Float = 0f,
    irisY: Float = 0f,
    up: Float = 0.1f,
    down: Float = 0.1f,
    blend: Boolean = true,
    open: Float = 0.3f,
    blink: Float = 0.05f,
    /** Horizontal por blendshapes na convenção do ARKit (> 0 = direita do usuário: `eyeLookInLeft` + `eyeLookOutRight`). */
    hBlend: Float = 0f,
): FaceFeatures {
    val nan = Float.NaN
    fun b(v: Float) = if (blend) v else nan
    val toRight = maxOf(hBlend, 0f)
    val toLeft = maxOf(-hBlend, 0f)
    return FaceFeatures(
        tsNanos = ts, facePresent = true,
        irisLeftX = irisX, irisLeftY = irisY, irisRightX = irisX, irisRightY = irisY,
        openLeft = open, openRight = open, hasBlendshapes = blend,
        eyeLookInLeft = b(toRight), eyeLookOutLeft = b(toLeft), eyeLookUpLeft = b(up), eyeLookDownLeft = b(down),
        eyeLookInRight = b(toLeft), eyeLookOutRight = b(toRight), eyeLookUpRight = b(up), eyeLookDownRight = b(down),
        eyeBlinkLeft = b(blink), eyeBlinkRight = b(blink),
        headYaw = 0f, headPitch = 0f, headRoll = 0f, headZ = 45f, faceX = 0f, faceY = 0f,
        irisDiameterPx = 12f, faceLuma = nan, qualityFlags = QualityFlags.NONE,
    )
}

/**
 * Viés constante para baixo, como no retrato com a câmera acima da tela: olhar o centro da tela já dá íris/blendshapes
 * "para baixo".
 */
internal const val BIAS_Y: Float = -0.08f
internal const val AMPLITUDE: Float = 0.15f

/** Série sintética que segue o roteiro do [DirectionCalibrationCollector] padrão (com viés vertical e piscadas). */
internal fun calibrationSeries(seed: Long, blendshapes: Boolean = true, blinksPerMinute: Double = 15.0): List<FaceFeatures> {
    val steps = listOf(
        TargetStep(0f, BIAS_Y, 2_000),
        TargetStep(0f, BIAS_Y + AMPLITUDE, 1_500),
        TargetStep(0f, BIAS_Y - AMPLITUDE, 1_500),
        TargetStep(-AMPLITUDE, BIAS_Y, 1_500),
        TargetStep(AMPLITUDE, BIAS_Y, 1_500),
        TargetStep(0f, BIAS_Y, 1_000),
    )
    return SyntheticSeries.generate(
        SyntheticParams(
            seed = seed, durationMillis = steps.sumOf { it.durationMillis }, targets = steps,
            blendshapes = blendshapes, blinksPerMinute = blinksPerMinute,
        ),
    ).toList()
}

/** Série com os [steps] dados (com viés vertical já somado pelo chamador), sem piscadas. */
internal fun scriptedSeries(seed: Long, steps: List<TargetStep>, blendshapes: Boolean = true): List<FaceFeatures> =
    SyntheticSeries.generate(
        SyntheticParams(
            seed = seed, durationMillis = steps.sumOf { it.durationMillis }, targets = steps,
            blendshapes = blendshapes, blinksPerMinute = 0.0,
        ),
    ).toList()

internal fun collect(frames: List<FaceFeatures>, config: DirectionCalibrationCollector.Config = DirectionCalibrationCollector.Config()): DirectionCalibrationCollector {
    val c = DirectionCalibrationCollector(config)
    frames.forEach(c::onFrame)
    return c
}
