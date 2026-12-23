package io.github.takeshinishikawa.comunicador.lab.f0

import android.os.SystemClock
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Tela inicial da sessão longa (TK-041): explica, mostra o aviso de sessão não encerrada e exporta a última. */
@Composable
internal fun LongSessionSetupScreen(
    configLabel: String,
    notice: String?,
    onStart: () -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val lastFile = remember(notice) { LongSessionFiles.lastFile(context) }
    BackHandler { onExit() }
    Box(modifier = Modifier.fillMaxSize().background(Color(0xF0000000))) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LongText("Sessão longa (TK-041)", bold = true)
            LongText(
                "Registra uma linha por minuto até você tocar em Encerrar (meta da F0: 4 h): fps sustentado, inferência " +
                    "p50/p95, temperatura da bateria, status térmico e headroom (quando o Android informa) e memória. " +
                    "Grava só esses números no armazenamento interno do app, em lote a cada " +
                    "${LongSessionRun.FLUSH_EVERY_MINUTES} min. A tela fica ligada.",
            )
            LongText(
                "Celular no suporte, rosto (ou rosto impresso/manequim) na frente da câmera, mesma luz. Anote se está no " +
                    "carregador. Se o app fechar sozinho, na próxima abertura o lab avisa e marca no arquivo.",
            )
            LongText("Configuração: $configLabel (escolha modo/resolução na tela ao vivo antes).")
            notice?.let { LongText(it, color = Color(0xFFFFD54F)) }
            Row {
                Button(onClick = onStart) { Text("Começar") }
                Spacer(Modifier.width(8.dp))
                if (lastFile != null) {
                    OutlinedButton(onClick = { shareFile(context, lastFile, lastFile.name) }) { Text("Exportar última") }
                    Spacer(Modifier.width(8.dp))
                }
                OutlinedButton(onClick = onExit) { Text("Voltar") }
            }
            lastFile?.let { Mono("última: ${it.name} (${it.length() / 1024} KB)", color = Color(0xFFBBBBBB)) }
        }
    }
}

/** Sessão longa em andamento: tempo, linhas, a última linha e Encerrar. Voltar (gesto) não encerra. */
@Composable
internal fun LongSessionRunningScreen(run: LongSessionRun, configLabel: String, onFinish: () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(run) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    BackHandler { hint = true }
    val elapsed = (now - run.startElapsedMillis) / 1000
    Box(modifier = Modifier.fillMaxSize().background(Color(0xB0000000))) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LongText("Sessão longa — %d:%02d:%02d".format(elapsed / 3600, elapsed / 60 % 60, elapsed % 60), bold = true)
            LongText("$configLabel  |  ${run.minutes} min registrados (${run.pending} a gravar)")
            run.last?.let { Mono(it) }
            Mono("arquivo ${run.file.name}", color = Color(0xFFBBBBBB))
            if (hint) LongText("Para parar, toque em Encerrar.", color = Color(0xFFFFD54F))
            Spacer(Modifier.weight(1f))
            Button(onClick = onFinish) { Text("Encerrar e salvar") }
        }
    }
}

@Composable
private fun LongText(text: String, bold: Boolean = false, color: Color = Color.White) {
    Text(text = text, color = color, fontSize = 15.sp, fontWeight = if (bold) FontWeight.Bold else null)
}
