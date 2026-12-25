package io.github.takeshinishikawa.comunicador.lab.f0

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.takeshinishikawa.comunicador.gaze.CenterShift
import io.github.takeshinishikawa.comunicador.gaze.GuidedOrientationProtocol
import io.github.takeshinishikawa.comunicador.gaze.GuidedPrompt
import io.github.takeshinishikawa.comunicador.gaze.SignalVariant
import io.github.takeshinishikawa.comunicador.gaze.TestMovement

/**
 * Falas do teste de movimento (TK-221); as que não mudam vêm do teste guiado ([promptText]). "Meio palmo" para o lado: com um
 * palmo (~20 cm a 45 cm de distância) o rosto sairia do quadro em retrato.
 */
internal fun movementPromptText(p: GuidedPrompt): String = when (p) {
    GuidedPrompt.Preparation ->
        "Teste de movimento. Celular no suporte, a uns quarenta centímetros. " +
            "Só mexa a cabeça ou o celular quando eu pedir. Não precisa ler a tela."
    GuidedPrompt.TrialIntro ->
        "Agora doze pedidos. Eu falo o lado e toca um bipe: olhe para lá, para fora do celular. " +
            "No bipe de resposta, volte ao ponto do centro."
    is GuidedPrompt.Move -> when (p.movement) {
        TestMovement.CHIN_DOWN -> "Agora abaixe um pouco o queixo e fique assim."
        TestMovement.PHONE_ASIDE -> "Volte a cabeça. Empurre o celular meio palmo para o lado."
        TestMovement.PHONE_FARTHER -> "Volte o celular para o meio e afaste um palmo."
    }
    else -> promptText(p)
}

/** Textos da tela inicial do teste de movimento. */
internal val MOVEMENT_START_TEXT = listOf(
    "Mede as quatro direções parado e depois de três movimentos, sem recalibrar. Tudo é falado: depois de tocar em Começar, " +
        "você não precisa ler nada. Aumente o volume.",
    "Deixe o celular na posição em que vai testar, num suporte que deslize na mesa. Vai pedir para abaixar o queixo, empurrar " +
        "o celular meio palmo para o lado e afastá-lo um palmo.",
    "Leva uns 4 minutos. No fim, fotografe a tela de resultados. Nada é gravado.",
)

/** Resumo do teste de movimento, para uma foto: uma coluna em pé, duas deitado. */
@Composable
internal fun MovementSummary(session: GuidedSession, deviceLine: String, onExit: () -> Unit) {
    val entries = session.results
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val columns = if (maxWidth > maxHeight) 2 else 1
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp).verticalScroll(rememberScrollState())) {
            Label("Teste de movimento — resultado (fotografe)", size = 15, bold = true)
            session.ui.endReason?.let {
                val why = if (it == GuidedOrientationProtocol.EndReason.WAIT_LIMIT) {
                    "tempo esgotado esperando o rosto ou a posição da calibração"
                } else {
                    "saiu na pausa"
                }
                Label("TERMINOU ANTES: $why", size = 13, bold = true, color = Color(0xFFFF8A80))
            }
            val first = entries.firstOrNull()?.result
            if (first?.calibrationFailed == true) {
                Label("CALIBRAÇÃO FALHOU (${first.calibrationRestarts} recomeços): sem medida", size = 13, bold = true, color = Color(0xFFFF8A80))
            } else {
                entries.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        for (e in row) Column(Modifier.weight(1f).padding(top = 6.dp, end = 6.dp)) { StageBlock(e) }
                    }
                }
            }
            first?.let { r ->
                val weak = r.weakSidesByVariant.filterValues { it.isNotEmpty() }
                Mono(
                    "${orientationLabel(r.rotationDegrees)}  tela ${fmt(session.screenLongSideCm ?: Float.NaN, 1)} cm  lados fracos: " +
                        if (weak.isEmpty()) "nenhum" else weak.entries.joinToString(" ") { (v, d) -> "${name(v)} " + d.joinToString(",") { short(it) } },
                )
            }
            entries.lastOrNull()?.perf?.let { Mono("fps ${fmt(it.fps, 1)}  p95 ${fmt(it.p95, 1)} ms  modo ${it.mode}  ${it.resolution}") }
            Mono("versão ${BuildConfig.VERSION_NAME}  voz ${session.voice.rate.label}")
            Mono(deviceLine)
            Mono(
                "s→c = sem → com compensação, mesmos quadros. Falso = alvos em que a leitura já dava direção com o olhar parado no " +
                    "centro; se era a pedida, não vale acerto. Centro: 1 = um extremo; + = direita/cima.",
            )
            Button(onClick = onExit) { Text("Voltar") }
        }
    }
}

@Composable
private fun StageBlock(entry: GuidedEntry) {
    val r = entry.result
    val stage = r.movement ?: return
    val title = when (stage.movement) {
        null -> "PARADO"
        TestMovement.CHIN_DOWN -> "QUEIXO ABAIXADO"
        TestMovement.PHONE_ASIDE -> "CELULAR AO LADO"
        TestMovement.PHONE_FARTHER -> "CELULAR LONGE"
    }
    Label(title + if (stage.settled) "" else " (movimento não percebido)", size = 13, bold = true)
    for (v in listOf(SignalVariant.BLENDSHAPES, SignalVariant.IRIS_ONLY)) {
        val off = r.results.firstOrNull { it.variant == v && !it.compensated } ?: continue
        val on = r.results.firstOrNull { it.variant == v && it.compensated } ?: continue
        Mono("${name(v)} s→c: acerto ${off.hits}→${on.hits}/${off.planned}  falso ${off.falseCenter}→${on.falseCenter}/${off.total}")
    }
    val h = r.headPose
    val c = stage.poseChange
    // Só na parada: nas outras, "mudou" já dá a diferença, e o resumo precisa caber numa foto.
    if (stage.movement == null) Mono("z ${fmt(h.headZMedian, 1)} cm  yaw ${fmt(h.yawMedian, 1)}°  pitch ${fmt(h.pitchMedian, 1)}°")
    Mono(
        if (c == null) {
            "mudou: sem pose"
        } else {
            "mudou: z ${signed(c.headZ, 1)}  yaw ${signed(c.headYaw, 1)}  pitch ${signed(c.headPitch, 1)}  rosto ${signed(c.faceX)};${signed(c.faceY)}"
        },
    )
    for ((v, s) in stage.centerShift) Mono("centro ${name(v)} medido|previsto ${shiftLine(s)}")
    if (r.discarded > 0 || r.targetsNotRun > 0) {
        Mono("descartes ${r.discarded}  não rodaram ${r.targetsNotRun}" + if (r.stoppedForUnstableCenter) "  OLHAR INSTÁVEL" else "", color = Color(0xFFFF8A80))
    }
    if (r.interruptions + r.pauses > 0) Mono("giros ${r.interruptions}  pausas ${r.pauses}")
}

private fun shiftLine(s: CenterShift) =
    "h ${signed(s.measuredHorizontal)}|${signed(s.predictedHorizontal)} v ${signed(s.measuredVertical)}|${signed(s.predictedVertical)}"

private fun signed(v: Float, decimals: Int = 2): String = (if (v > 0f) "+" else "") + fmt(v, decimals)

private fun name(v: SignalVariant): String = if (v == SignalVariant.BLENDSHAPES) "BLEND" else "ÍRIS"
