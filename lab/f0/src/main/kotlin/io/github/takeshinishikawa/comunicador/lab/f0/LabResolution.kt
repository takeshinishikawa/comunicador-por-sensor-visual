package io.github.takeshinishikawa.comunicador.lab.f0

import io.github.takeshinishikawa.comunicador.core.model.PipelineConfig
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource

/**
 * Resolução de análise escolhida antes dos testes (TK-042, D05: nunca muda durante uma sessão). Vale no modo padrão; o
 * modo leve usa a dele (320×240). A câmera pode entregar outra resolução (a suportada mais próxima): os resumos mostram
 * a pedida e a recebida.
 */
internal enum class LabResolution(val width: Int, val height: Int) {
    VGA(640, 480),
    R480(480, 360),
    ;

    val label: String get() = "${width}×${height}"
}

/** Configuração da câmera para a próxima coleta: modo leve ou o padrão com a [resolution] escolhida. */
internal fun pipelineConfigFor(lite: Boolean, resolution: LabResolution): PipelineConfig =
    if (lite) {
        CameraFeatureSource.LITE_CONFIG
    } else {
        CameraFeatureSource.DEFAULT_CONFIG.copy(width = resolution.width, height = resolution.height)
    }

/** "pedido A×B, recebido C×D" com aviso quando a câmera entregou outra resolução. */
internal fun resolutionLine(requested: PipelineConfig, receivedWidth: Int, receivedHeight: Int): String {
    val req = "${requested.width}×${requested.height}"
    if (receivedWidth <= 0) return "pedido $req, recebido —"
    val got = "${receivedWidth}×${receivedHeight}"
    // O quadro chega antes da rotação: compara sem importar a ordem dos lados.
    val same = (receivedWidth == requested.width && receivedHeight == requested.height) ||
        (receivedWidth == requested.height && receivedHeight == requested.width)
    return "pedido $req, recebido $got" + if (same) "" else " (ATENÇÃO: câmera entregou outra resolução)"
}
