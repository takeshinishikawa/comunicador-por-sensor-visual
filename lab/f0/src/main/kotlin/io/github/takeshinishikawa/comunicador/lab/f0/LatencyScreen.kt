package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.vision.device.DeviceSpecs
import io.github.takeshinishikawa.comunicador.vision.perf.LatencyHistogram
import io.github.takeshinishikawa.comunicador.vision.perf.PipelineWindow
import io.github.takeshinishikawa.comunicador.vision.perf.StageStats
import kotlinx.coroutines.delay
import java.util.Date

/**
 * Carimbos do lado do consumidor (TK-045), na thread principal: entrega (quadro chegou ao app → coletado pela tela),
 * estimador (as duas variantes) e render (mudança de direção detectada → quadro desenhado com o marcador novo). As
 * etapas dentro de `:vision` vêm de `CameraFeatureSource.pipelineWindow`.
 */
internal class LatencyProbe {
    val delivery = LatencyHistogram()
    val estimator = LatencyHistogram()
    val render = LatencyHistogram()

    /** Sobe a cada mudança de direção; lido só no desenho do marcador (invalida só o desenho). */
    var seq by mutableIntStateOf(0)
        private set
    var direction by mutableStateOf(Direction.UNKNOWN)
        private set
    var changes = 0
        private set

    private var last = Direction.UNKNOWN
    private var changeNanos = 0L
    private var drawnSeq = 0

    fun onFrame(frameTsNanos: Long, collectNanos: Long, estimatorNanos: Long, primary: Direction) {
        delivery.addNanos(collectNanos - frameTsNanos)
        estimator.addNanos(estimatorNanos)
        // Sem rosto/sem calibração (UNKNOWN) não troca o marcador: só mudança entre direções conhecidas.
        if (primary == Direction.UNKNOWN || primary == last) return
        if (last != Direction.UNKNOWN) {
            changes++
            changeNanos = SystemClock.elapsedRealtimeNanos()
            seq++
        }
        last = primary
        direction = primary
    }

    /** Chamado no desenho do marcador com o [drawnValue] de [seq] lido ali. */
    fun onDraw(drawnValue: Int) {
        if (drawnValue == drawnSeq) return
        if (drawnValue > 0) render.addNanos(SystemClock.elapsedRealtimeNanos() - changeNanos)
        drawnSeq = drawnValue
    }

    fun reset() {
        delivery.reset()
        estimator.reset()
        render.reset()
        changes = 0
    }
}

/** Orçamento por etapa (arquitetura §4 "Latência", E1, p95 ≤ 150 ms), em ms. */
private object Budget {
    const val CAMERA = 40f
    const val CONVERSION_QUEUE = 8f
    const val INFERENCE = 50f
    const val FEATURES_ESTIMATOR = 5f
    const val RENDER = 35f
    const val TOTAL = 150f
}

private data class StageRow(val name: String, val stats: StageStats, val budgetMillis: Float?, val note: String = "")

private fun rows(w: PipelineWindow, p: LatencyProbe): List<StageRow> {
    val est = p.estimator.stats()
    val delivery = p.delivery.stats()
    // Fila até a tela, estimada pelas medianas (não há carimbo por quadro entre :vision e a tela).
    val queueP50 = delivery.p50Millis - w.conversion.p50Millis - w.inference.p50Millis - w.extraction.p50Millis
    return listOf(
        StageRow("câmera (sensor→app)", w.camera, Budget.CAMERA, "base ${w.sensorTimeBase}"),
        StageRow("conversão do quadro", w.conversion, Budget.CONVERSION_QUEUE, "orçamento junto com a fila"),
        StageRow("inferência", w.inference, Budget.INFERENCE),
        StageRow("extração", w.extraction, null, "orçamento junto com o estimador"),
        StageRow("estimador (2 variantes)", est, Budget.FEATURES_ESTIMATOR, "orçamento = extração + estimador"),
        StageRow("render (mudança→desenho)", p.render.stats(), Budget.RENDER, "sem o tempo de exibição da tela"),
        StageRow("app→tela (conv+inf+extr+fila)", delivery, null, "fila ≈ ${fmt(queueP50, 1)} ms (p50)"),
    )
}

/** p95 acima do orçamento da etapa (os que dividem orçamento somam as duas p95). */
private fun overBudget(w: PipelineWindow, p: LatencyProbe, row: StageRow): Boolean {
    val p95 = row.stats.p95Millis
    val budget = row.budgetMillis ?: return false
    if (p95.isNaN()) return false
    if (budget == Budget.FEATURES_ESTIMATOR) {
        val extraction = w.extraction.p95Millis
        return p95 + (if (extraction.isNaN()) 0f else extraction) > budget
    }
    return p95 > budget
}

/**
 * Tela de latência (TK-045). Marcador de alto contraste (quadrado que troca branco ↔ preto) no instante em que a
 * direção principal muda, perto da câmera, para um 2º celular filmar em câmera lenta o olho e o marcador juntos
 * (ponta a ponta = do movimento do olho à troca do quadrado). Os carimbos por etapa (p50/p95) dizem onde o tempo foi
 * gasto. Só números; nada é gravado (CSV só ao exportar).
 */
@Composable
internal fun LatencyScreen(
    probe: LatencyProbe,
    calibrated: Boolean,
    window: suspend (reset: Boolean) -> PipelineWindow,
    meta: () -> String,
    specs: DeviceSpecs,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    var w by remember { mutableStateOf(PipelineWindow.EMPTY) }
    var resetCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(resetCount) {
        probe.reset()
        window(true)
        while (true) {
            delay(1_000)
            w = window(false)
        }
    }
    BackHandler { onExit() }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Marcador junto ao topo (perto da câmera frontal): olho e marcador no mesmo quadro do vídeo.
            Box(
                modifier = Modifier
                    .size(150.dp)
                    .border(6.dp, Color(0xFF808080))
                    .drawBehind {
                        val s = probe.seq
                        probe.onDraw(s)
                        drawRect(if (s % 2 == 1) Color.White else Color.Black)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = shortDirection(probe.direction),
                    color = Color(0xFF808080),
                    fontSize = 56.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!calibrated) {
                    Mono("SEM CALIBRAÇÃO nesta orientação: o marcador não troca. Calibre na tela ao vivo.", color = Color(0xFFFF6B6B))
                }
                Mono(
                    "Filme o rosto e o quadrado com outro celular em câmera lenta (240 fps). Olhe para os lados e volte " +
                        "ao centro. Ponta a ponta = do olho começar a mexer até o quadrado trocar de cor.",
                    color = Color(0xFFBBBBBB),
                )
                Mono("mudanças ${probe.changes}  |  resultados ${w.results}  fps ${fmt(w.fps, 1)}  |  ${meta()}")
                Mono("etapa                           n     p50     p95  orç.")
                val list = rows(w, probe)
                for (r in list) {
                    val over = overBudget(w, probe, r)
                    Mono(
                        "%-30s %5d %7s %7s %5s%s".format(
                            r.name, r.stats.count, fmt(r.stats.p50Millis, 1), fmt(r.stats.p95Millis, 1),
                            r.budgetMillis?.let { fmt(it, 0) } ?: "",
                            if (over) "  ESTOURO" else "",
                        ),
                        color = if (over) Color(0xFFFF6B6B) else Color.White,
                    )
                    if (r.note.isNotEmpty()) Mono("    ${r.note}", color = Color(0xFF999999))
                }
                val sum = list.take(6).sumOf { r -> r.stats.p95Millis.let { if (it.isNaN()) 0.0 else it.toDouble() } }
                Mono(
                    "soma das p95 (pessimista, sem fila nem exibição): ${fmt(sum.toFloat(), 1)} ms  |  meta ponta a ponta p95 ≤ ${Budget.TOTAL.toInt()} ms",
                    color = if (sum > Budget.TOTAL) Color(0xFFFF6B6B) else Color.White,
                )
                Mono(
                    "Render não inclui o tempo até a tela acender (≈ 1 quadro de exibição): o vídeo do 2º celular mede. " +
                        "Fila e exibição = ponta a ponta do vídeo − soma das etapas.",
                    color = Color(0xFF999999),
                )
            }
            Row {
                OutlinedButton(onClick = { resetCount++ }) { Text("Zerar") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { exportLatency(context, w, probe, meta(), specs) }) { Text("Exportar CSV") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onExit) { Text("Voltar") }
            }
        }
    }
}

private fun shortDirection(d: Direction): String = when (d) {
    Direction.CENTER -> "C"
    Direction.LEFT -> "E"
    Direction.RIGHT -> "D"
    Direction.UP -> "↑"
    Direction.DOWN -> "↓"
    Direction.UNKNOWN -> "—"
}

private fun exportLatency(context: Context, w: PipelineWindow, p: LatencyProbe, meta: String, specs: DeviceSpecs) {
    val date = Date()
    val text = buildString {
        appendLine(
            csvLine(
                listOf(
                    "data_hora", "etapa", "n", "p50_ms", "p95_ms", "media_ms", "max_ms", "orcamento_ms", "estouro",
                    "mudancas", "fps", "condicoes", "base_carimbo",
                ) + deviceCsvHeader(),
            ),
        )
        for (r in rows(w, p)) {
            val s = r.stats
            appendLine(
                csvLine(
                    listOf(
                        fileStamp(date), r.name, s.count, s.p50Millis, s.p95Millis, s.meanMillis, s.maxMillis,
                        r.budgetMillis, if (overBudget(w, p, r)) 1 else 0, p.changes, w.fps, meta, w.sensorTimeBase.name,
                    ) + deviceCsvValues(specs),
                ),
            )
        }
    }
    shareCsvText(context, "latencia_${safeName("${specs.manufacturer}_${specs.model}")}_${fileStamp(date)}.csv", text)
}
