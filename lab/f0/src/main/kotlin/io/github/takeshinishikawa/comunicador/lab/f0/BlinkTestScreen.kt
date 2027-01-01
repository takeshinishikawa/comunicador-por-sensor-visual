package io.github.takeshinishikawa.comunicador.lab.f0

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.gaze.LongBlinkDetector
import io.github.takeshinishikawa.comunicador.gaze.LongBlinkTrial

/** Condições do teste de piscada, mostradas junto do resumo (nada é gravado). */
internal data class BlinkTestMeta(
    val orientation: String,
    val mode: String,
    val resolution: String,
    val fps: Float,
    val p50: Float,
    val p95: Float,
    val device: String,
    val calibrated: Boolean,
) {
    /** Condições que precisam ser iguais para somar sessões na meta de falsos. */
    fun tallyKey(minHoldMillis: Long): String = "$orientation|$mode|$resolution|$minHoldMillis|$calibrated"
}

private val NATURAL_OPTIONS = listOf(600_000L to "10 min", 120_000L to "2 min (ensaio)")
private val HOLD_OPTIONS = listOf(700L, 1_000L, 1_500L)
private val CUE_OPTIONS = listOf(10, 20)

/** Escolhas antes do teste de piscada (TK-036): duração da fase natural, piscada mínima e número de pedidos. */
@Composable
internal fun BlinkSetupScreen(calibrated: Boolean, onStart: (LongBlinkTrial.Config) -> Unit, onRapid: () -> Unit, onCancel: () -> Unit) {
    var natural by remember { mutableStateOf(NATURAL_OPTIONS.first().first) }
    var hold by remember { mutableStateOf(LongBlinkDetector.Config().minHoldMillis) }
    var cues by remember { mutableStateOf(CUE_OPTIONS.first()) }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onRapid) { Text("Piscadas rápidas (3 ou 4, por voz)") }
            BlinkText("Teste de piscada longa", bold = true)
            BlinkText(
                "1) Fase natural: siga com os olhos o ponto, que muda de lugar (fica embaixo por 1,5–3 s várias " +
                    "vezes), sem piscar de propósito. Toda piscada longa detectada aqui é FALSO acionamento. A meta " +
                    "(≤ 1 falso por 10 min) só vale com 30 min efetivos somados (sessões iguais desde que o app abriu). " +
                    "2) Pedidos: quando a tela pedir, feche os olhos até " +
                    "passar a duração mínima e abra. Dá para pular a fase natural ou encerrar a qualquer momento " +
                    "sem perder o que já foi contado.",
            )
            if (!calibrated) {
                BlinkText(
                    "Sem calibração nesta orientação: olho fechado usa limite fixo e olhar para baixo pode contar " +
                        "como piscada. Calibre antes para medir de verdade.",
                    color = Color(0xFFFFD54F),
                )
            }
            BlinkText("Fase natural")
            Row { NATURAL_OPTIONS.forEach { (v, label) -> Choice(label, natural == v) { natural = v } } }
            BlinkText("Piscada mínima (padrão 1.000 ms, a confirmar na F0)")
            Row { HOLD_OPTIONS.forEach { v -> Choice("$v ms", hold == v) { hold = v } } }
            BlinkText("Pedidos de piscada")
            Row { CUE_OPTIONS.forEach { v -> Choice("$v", cues == v) { cues = v } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        onStart(
                            LongBlinkTrial.Config(
                                naturalMillis = natural,
                                intentionalCount = cues,
                                detector = LongBlinkDetector.Config(minHoldMillis = hold),
                            ),
                        )
                    },
                ) { Text("Começar") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onCancel) { Text("Voltar") }
            }
        }
    }
}

/** Tela durante o teste: cronômetro da fase natural ou ponto central com o pedido de piscada. */
@Composable
internal fun BlinkTrialOverlay(trial: LongBlinkTrial, faceOk: Boolean, onSkipNatural: () -> Unit, onFinish: () -> Unit) {
    val s = trial.summary()
    val phase = trial.phase
    val cue = phase == LongBlinkTrial.Phase.CUE
    val target = if (phase == LongBlinkTrial.Phase.NATURAL) trial.naturalTarget else Direction.CENTER
    TargetOverlay(target = target, dim = phase != LongBlinkTrial.Phase.NATURAL && !cue) {
        Column(modifier = Modifier.align(Alignment.TopStart).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (phase == LongBlinkTrial.Phase.NATURAL) {
                BlinkText("Fase natural — ${clock(trial.naturalElapsedMillis())} de ${clock(trial.config.naturalMillis)}", bold = true)
                BlinkText("Siga o ponto com os olhos. Não pisque de propósito.")
                BlinkText("falsos até agora: ${s.naturalFalse} (com o ponto embaixo: ${s.naturalFalseWhileDown})")
            } else {
                BlinkText("Pedido ${trial.cueIndex.coerceAtLeast(1)}/${trial.config.intentionalCount}  acertos ${s.hits}  perdas ${s.misses}", bold = true)
                if (cue) {
                    BlinkText(
                        "PISQUE LONGO AGORA (≥ ${trial.config.detector.minHoldMillis} ms)",
                        bold = true,
                        color = Color(0xFFFF8A80),
                        size = 24,
                    )
                } else {
                    BlinkText("Aguarde o pedido olhando o ponto.", color = Color(0xFFBBBBBB))
                }
            }
            if (!faceOk) BlinkText("SEM ROSTO", color = Color(0xFFFF6B6B))
            if (trial.isClosed) BlinkText("olho fechado", color = Color(0xFFFFD54F))
        }
        Row(modifier = Modifier.align(Alignment.BottomStart)) {
            if (phase == LongBlinkTrial.Phase.NATURAL) {
                Button(onClick = onSkipNatural) { Text("Pular para os pedidos") }
                Spacer(Modifier.width(8.dp))
            }
            Button(onClick = onFinish) { Text("Encerrar") }
        }
    }
}

/** Resumo do teste de piscada, só exibido (fotografe ou anote). */
@Composable
internal fun BlinkSummaryScreen(
    s: LongBlinkTrial.Summary,
    meta: BlinkTestMeta,
    tally: LongBlinkTrial.FalseRateTally,
    onBack: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BlinkText("Teste de piscada — resultado", bold = true)
            BlinkText("orientação ${meta.orientation}  |  modo ${meta.mode} (${meta.resolution})")
            BlinkText("fps ${fmt(meta.fps, 1)}  p50 ${fmt(meta.p50, 1)} ms  p95 ${fmt(meta.p95, 1)} ms")
            BlinkText("piscada mínima ${s.minHoldMillis} ms  |  calibração ${if (meta.calibrated) "sim" else "NÃO (limite fixo)"}")
            if (s.interrupted) BlinkText("TESTE ENCERRADO ANTES DO FIM: resultado parcial.", bold = true, color = Color(0xFFFFD54F))
            BlinkText("")
            BlinkText(
                "Natural: ${clock(s.naturalElapsedMillis)} − sem rosto ${clock(s.naturalNoFaceMillis)} = " +
                    "efetivo ${clock(s.naturalEffectiveMillis)}",
                bold = true,
            )
            BlinkText(
                "sessão: falsos ${s.naturalFalse} = ${rateText(s.falsePer10Min)} por 10 min efetivos" +
                    if (s.naturalEffectiveMillis in 1 until 600_000) "  — extrapolado de menos de 10 min" else "",
            )
            BlinkText("ponto embaixo ${clock(s.naturalDownMillis)}: falsos ${s.naturalFalseWhileDown}")
            BlinkText(
                "acumulado (${tally.sessions} sessões iguais): efetivo ${clock(tally.effectiveMillis)}, falsos " +
                    "${tally.falses} = ${rateText(tally.falsePer10Min)} por 10 min — " + verdictText(tally.verdict),
                bold = true,
                color = verdictColor(tally.verdict),
            )
            val labels = histogramLabels()
            BlinkText("durações dos fechamentos: " + labels.indices.joinToString("  ") { "${labels[it]}: ${s.closureHistogram[it]}" })
            BlinkText("")
            BlinkText("Pedidos: ${s.hits}/${s.cues} = ${if (s.hitRate.isNaN()) "—" else "${(s.hitRate * 100).toInt()}%"}", bold = true)
            BlinkText("perdas ${s.misses}  |  falsos na fase de pedidos ${s.intentionalFalse}")
            BlinkText(
                if (s.hits == 0) "tempo de reação —"
                else "tempo de reação médio ${s.meanReactionMillis.toInt()} ms (mín ${s.minReactionMillis}, máx ${s.maxReactionMillis}); " +
                    "fechamento médio ${s.meanHoldMillis.toInt()} ms",
            )
            BlinkText("cancelados por perda de rosto ${s.cancelledByFaceLoss}  |  fechamentos > 5 s ignorados ${s.ignoredTooLong}")
            BlinkText("")
            Mono(meta.device)
            Mono(
                "Falso = piscada longa detectada na fase natural (ou fora do pedido). Taxa = falsos por 10 min de " +
                    "tempo com rosto. Acumulado = sessões com mesma orientação, modo, resolução, piscada mínima e " +
                    "calibração desde que o app abriu (só em RAM). Reação = do pedido até reabrir (inclui a piscada " +
                    "mínima). Nada foi gravado: fotografe ou anote.",
            )
            Button(onClick = onBack) { Text("Voltar") }
        }
    }
}

private fun rateText(rate: Double): String = if (rate.isNaN()) "—" else "%.1f".format(rate)

private fun verdictText(v: LongBlinkTrial.FalseRateVerdict): String = when (v) {
    LongBlinkTrial.FalseRateVerdict.INSUFFICIENT ->
        "AMOSTRA INSUFICIENTE (meta ≤ 1 só vale com ${LongBlinkTrial.MIN_EVIDENCE_MILLIS / 60_000} min efetivos)"
    LongBlinkTrial.FalseRateVerdict.MEETS -> "meta ≤ 1 atingida"
    LongBlinkTrial.FalseRateVerdict.FAILS -> "meta ≤ 1 NÃO atingida"
}

private fun verdictColor(v: LongBlinkTrial.FalseRateVerdict): Color = when (v) {
    LongBlinkTrial.FalseRateVerdict.INSUFFICIENT -> Color(0xFFFFD54F)
    LongBlinkTrial.FalseRateVerdict.MEETS -> Color(0xFF7CFC00)
    LongBlinkTrial.FalseRateVerdict.FAILS -> Color(0xFFFF6B6B)
}

private fun histogramLabels(): List<String> {
    val e = LongBlinkTrial.HISTOGRAM_EDGES_MILLIS
    return listOf("<${e.first()}") + e.zipWithNext { a, b -> "$a–$b" } + listOf("≥${e.last()}")
}

private fun clock(millis: Long): String {
    val total = millis / 1000
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val m = Modifier.padding(end = 8.dp)
    if (selected) Button(onClick = onClick, modifier = m) { Text(label) } else OutlinedButton(onClick = onClick, modifier = m) { Text(label) }
}

@Composable
private fun BlinkText(text: String, bold: Boolean = false, color: Color = Color.White, size: Int = 16) {
    Text(
        text = text,
        color = color,
        fontSize = size.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    )
}
