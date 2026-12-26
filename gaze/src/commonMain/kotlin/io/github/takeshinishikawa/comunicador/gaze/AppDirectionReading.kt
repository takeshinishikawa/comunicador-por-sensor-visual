package io.github.takeshinishikawa.comunicador.gaze

import io.github.takeshinishikawa.comunicador.core.model.Direction

/**
 * Como o **app** lê o olhar: a variante, os limiares e o que fica desligado. Um lugar só: o estimador, o lado fraco da
 * calibração, a medição de teste e as simulações de `:tools:replay` saem daqui.
 *
 * **Só a íris, sem compensação de pose.** No teste de movimento do A56 (25/12/2026, uma pessoa, retrato), baixar o queixo
 * uns 6° deslocou o centro vertical em +1,35 nos blendshapes (sobravam ~+0,8 com a compensação: além do limiar, para o lado
 * do "sim") e em +0,31 na íris. A compensação prevê demais para a íris (+1,11) e a piorou. Acertos: íris sem compensação
 * 43 de 48, blendshapes com compensação 41 de 48; no teste guiado, 59 de 60 nas duas. A compensação sai inteira porque foi
 * essa a leitura medida; na horizontal não há prova a favor nem contra.
 *
 * **Olho fechado na dúvida** ([ClosedEyes]): no A56, em 26/12/2026, fechar os olhos falou "Não". Um "Não" falso é pior que um
 * silêncio.
 */
object AppDirectionReading {
    val VARIANT: SignalVariant = SignalVariant.IRIS_ONLY
    private val CLOSED_EYES = ClosedEyesParams()

    /** @param restCorrection desconta o descanso torto ([RestCenteringParams]); no app, só pelo interruptor de teste. */
    fun config(restCorrection: Boolean = false): CalibratedDirectionEstimator.Config = CalibratedDirectionEstimator.Config(
        enter = 0.5f,
        exit = 0.3f,
        poseCompensation = false,
        closedEyes = CLOSED_EYES,
        // Este critério vê a piscada inteira, com as rampas: com os 300 ms padrão, a de 400 ms apagaria a direção e atrasaria a campainha.
        filterFreezeMaxMillis = CLOSED_EYES.longMillis,
        restCentering = if (restCorrection) RestCenteringParams() else null,
    )

    fun estimator(calibration: DirectionCalibration, restCorrection: Boolean = false): CalibratedDirectionEstimator =
        CalibratedDirectionEstimator(calibration, VARIANT, config(restCorrection))

    /** Lados que esta leitura não reconhece em [calibration]. */
    fun weakSides(calibration: DirectionCalibration): Set<Direction> = calibration.weakSides(VARIANT, config())
}
