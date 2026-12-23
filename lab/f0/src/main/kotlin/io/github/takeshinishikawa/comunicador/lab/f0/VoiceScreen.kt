package io.github.takeshinishikawa.comunicador.lab.f0

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Debug
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource
import io.github.takeshinishikawa.comunicador.voice.EmbeddedVoices
import io.github.takeshinishikawa.comunicador.voice.EngineKind
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.SystemVoiceStatus
import io.github.takeshinishikawa.comunicador.voice.speechChainOrder
import io.github.takeshinishikawa.comunicador.voice.TextBeepEngine
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Frases-padrão curtas do spike (também exportadas para o teste de ouvintes). */
internal val STANDARD_PHRASES = listOf("Sim", "Não", "Estou com dor", "Quero água", "Chame alguém")

private val THREAD_OPTIONS = listOf(1, 2, 4)

/**
 * Spike de voz (TK-051, L07b): fala um texto pela cadeia "nunca mudo" (voz do sistema pt-BR offline → embutida →
 * texto + bipe; sem voz do sistema offline, embutida → texto + bipe) e mostra
 * qual motor falou, tempo até a 1ª amostra audível, síntese, RTF e memória (PSS), com a câmera + Face Landmarker
 * ligados ou não (interruptor) para medir o efeito da carga. Nada é gravado; o texto digitado só aparece na tela.
 */
@Composable
fun VoiceScreen(lifecycleOwner: LifecycleOwner) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    var threads by remember { mutableStateOf(2) }
    var voice by remember { mutableStateOf(LabEmbeddedVoices.selected(context)) }
    var embedded by remember { mutableStateOf<OnnxPiperEngine?>(null) }
    var loadInfo by remember { mutableStateOf("Carregando voz embutida…") }
    // Recriado por "Verificar de novo" (o motor do sistema só lê as vozes ao iniciar).
    var system by remember { mutableStateOf(SystemTtsEngine(context)) }
    var systemStatus by remember { mutableStateOf<SystemVoiceStatus?>(null) }
    var systemChecked by remember { mutableStateOf(false) }
    var shownText by remember { mutableStateOf<String?>(null) }
    val beep = remember { TextBeepEngine { shownText = it } }
    var useEmbedded by remember { mutableStateOf(true) }
    var useSystem by remember { mutableStateOf(true) }
    var text by remember { mutableStateOf(STANDARD_PHRASES[2]) }
    var busy by remember { mutableStateOf(false) }
    var chain by remember { mutableStateOf<SpeechOrchestrator?>(null) }
    var report by remember { mutableStateOf("") }
    var showCredits by remember { mutableStateOf(false) }

    var cameraOn by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val source = remember { CameraFeatureSource(context, lifecycleOwner) }
    val perf by source.perf.collectAsState()
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraOn = granted
        if (!granted) cameraError = "Câmera negada: o teste com carga precisa dela."
    }

    // TK-059: exporta as frases-padrão (WAV) para a pasta escolhida no seletor do sistema (SAF, sem permissão).
    val exportFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        report = "Exportando WAVs…"
        scope.launch {
            report = try {
                val n = WavExporter.export(context, uri, embedded, EmbeddedVoices.ALL, system.takeIf { it.awaitReady() }) { done, total ->
                    report = "Exportando WAVs… voz $done de $total"
                }
                "Exportados $n WAVs (nomes cegos) + ${WavExporter.KEY_FILE}. Não mostre a chave aos ouvintes."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Exportação falhou (${e.javaClass.simpleName})."
            } finally {
                busy = false
            }
        }
    }

    DisposableEffect(system) {
        val current = system
        onDispose { current.close() }
    }
    DisposableEffect(Unit) {
        onDispose { embedded?.close() }
    }
    LaunchedEffect(system) {
        systemChecked = false
        systemStatus = system.awaitStatus()
        systemChecked = true
    }

    // Carrega (ou recarrega ao trocar o nº de threads) a sessão ONNX, com 1ª inferência fria medida à parte.
    // Trocar o nº de threads no meio da carga cancela este efeito: `load` fecha a sessão que criou se for cancelado, e
    // uma sessão já carregada mas ainda não entregue (cancelada no aquecimento) é fechada no finally.
    LaunchedEffect(threads, voice) {
        embedded?.close()
        embedded = null
        loadInfo = "Carregando voz embutida ${voice.label} ($threads threads)…"
        var pending: OnnxPiperEngine? = null
        try {
            val pssBefore = pssMb()
            val t0 = System.nanoTime()
            pending = OnnxPiperEngine.load(context.applicationContext, threads, voice = voice)
            val loadMs = (System.nanoTime() - t0) / 1_000_000
            val warmMs = pending.warmUp()
            embedded = pending
            val engine = pending
            pending = null
            loadInfo = "Voz embutida ${engine.voice.label} pronta (${assetMb(context, engine.voice.modelAsset)} MB): " +
                "carga $loadMs ms · 1ª inferência (fria) $warmMs ms · " +
                "PSS ${pssBefore} → ${pssMb()} MB · $threads threads · ${engine.sampleRate} Hz"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadInfo = "Voz embutida ${voice.label} INDISPONÍVEL (${e.javaClass.simpleName}); a cadeia segue sem ela."
        } finally {
            pending?.close()
        }
    }

    LaunchedEffect(cameraOn) {
        if (!cameraOn) return@LaunchedEffect
        cameraError = null
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            source.config = CameraFeatureSource.DEFAULT_CONFIG
            try {
                source.features.collect { }
            } catch (e: FeatureSourceException) {
                cameraError = "Falha da câmera: ${e.code.name}"
            }
        }
    }

    fun speak(phrase: String) {
        if (phrase.isBlank() || busy) return
        busy = true
        shownText = null
        val orchestrator = labSpeechChain(
            system = system.takeIf { useSystem },
            systemOffline = systemStatus?.usable == true,
            embedded = embedded?.takeIf { useEmbedded },
            beep = beep,
            clock = Clock { System.nanoTime() },
        )
        chain = orchestrator
        scope.launch {
            try {
                val pssBefore = withContext(Dispatchers.Default) { pssMb() }
                val out = orchestrator.speakDetailed(phrase)
                val pssAfter = withContext(Dispatchers.Default) { pssMb() }
                val lines = ArrayList<String>()
                lines += "Motor que falou: ${out.spokenBy?.let(::label) ?: "nenhum"}"
                lines += "Tentativas: " + out.attempts.joinToString(" → ") { "${label(it.engine)} ${it.outcome}" }
                when (val r = out.result) {
                    is SpeechResult.Completed -> lines += "1ª amostra audível: ${r.firstAudioMillis} ms · total ${r.totalMillis} ms"
                    is SpeechResult.Stopped -> lines += "Interrompida"
                    is SpeechResult.Failed -> lines += "Falhou: ${r.code.name}"
                }
                val stats = embedded?.lastStats
                if (out.spokenBy == EngineKind.EMBEDDED && stats != null) {
                    lines += "Voz embutida: ${embedded?.voice?.label}"
                    lines += "Síntese: 1ª frase ${stats.firstSentenceSynthMillis} ms · total ${stats.synthMillis} ms · " +
                        "áudio ${stats.audioMillis} ms · RTF ${"%.2f".format(Locale.ROOT, stats.rtf)} · " +
                        "${stats.sentences} frase(s) · ${stats.threads} threads"
                    if (stats.unknownSymbols > 0) lines += "Fonemas fora do mapa da voz: ${stats.unknownSymbols}"
                }
                lines += "Câmera: " + if (cameraOn) {
                    "LIGADA ${"%.1f".format(Locale.ROOT, perf.measuredFps)} fps · p95 ${"%.1f".format(Locale.ROOT, perf.inferenceP95Millis)} ms"
                } else {
                    "desligada"
                }
                lines += "PSS do app: $pssBefore → $pssAfter MB"
                report = lines.joinToString("\n")
            } finally {
                busy = false
                chain = null
            }
        }
    }

    Column(
        modifier = Modifier.safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Spike de voz (motor A: Piper + ONNX Runtime)", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(loadInfo, fontSize = 13.sp)
        Text(if (systemChecked) describeSystemVoice(systemStatus) else "Voz do sistema: verificando…", fontSize = 13.sp)
        Text("Cadeia ativa: " + activeChainLabel(useSystem && systemStatus?.usable == true, useEmbedded && embedded != null), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openTtsSettings(context) }) { Text("Configurar voz do sistema") }
            OutlinedButton(onClick = { system = SystemTtsEngine(context) }, enabled = !busy) { Text("Verificar de novo") }
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Voz embutida:")
            EmbeddedVoices.ALL.forEach { v ->
                if (v == voice) Button(onClick = {}, enabled = !busy) { Text(v.label) }
                else OutlinedButton(onClick = { voice = v; LabEmbeddedVoices.select(context, v) }, enabled = !busy) { Text(v.label) }
            }
        }
        Text(
            "int8 = compacta (≈ 19 MB, gerada no build); fp32 = como publicada (63 MB). Compare a mesma frase nas quatro; " +
                "a escolhida vale também para o teste guiado (reserva da voz do sistema).",
            fontSize = 12.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Threads:")
            THREAD_OPTIONS.forEach { n ->
                if (n == threads) Button(onClick = {}, enabled = !busy) { Text("$n") }
                else OutlinedButton(onClick = { threads = n }, enabled = !busy) { Text("$n") }
            }
        }
        OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Texto") }, modifier = Modifier.fillMaxWidth())
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            STANDARD_PHRASES.forEach { p -> OutlinedButton(onClick = { text = p; speak(p) }, enabled = !busy) { Text(p) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { speak(text) }, enabled = !busy) { Text("Falar") }
            OutlinedButton(onClick = { chain?.stop() }, enabled = busy) { Text("Parar") }
            OutlinedButton(onClick = { showCredits = true }) { Text("Créditos") }
        }
        OutlinedButton(onClick = { exportFolder.launch(null) }, enabled = !busy) {
            Text("Exportar WAVs das frases-padrão (teste cego: 4 vozes embutidas + sistema)")
        }
        embedded?.let { e ->
            if (text.isNotBlank()) Text("Fonemas: ${e.phonemize(text)}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        shownText?.let { Text(it, fontSize = 40.sp, fontWeight = FontWeight.Bold) }
        if (report.isNotEmpty()) Text(report, fontFamily = FontFamily.Monospace, fontSize = 13.sp)

        LabeledSwitch("Câmera + Face Landmarker ligados (carga)", cameraOn, enabled = !busy) { on ->
            if (!on) cameraOn = false
            else if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) cameraOn = true
            else cameraPermission.launch(Manifest.permission.CAMERA)
        }
        if (cameraOn) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AndroidView(factory = { source.previewView }, modifier = Modifier.size(96.dp, 128.dp))
                Text(
                    "${"%.1f".format(Locale.ROOT, perf.measuredFps)} fps · p50 ${"%.1f".format(Locale.ROOT, perf.inferenceP50Millis)} ms · " +
                        "p95 ${"%.1f".format(Locale.ROOT, perf.inferenceP95Millis)} ms",
                    fontSize = 13.sp,
                )
            }
        }
        cameraError?.let { Text(it) }
        Text("Testar a cadeia (desligue motores para forçar o próximo; a voz do sistema só entra se for offline):", fontSize = 13.sp)
        LabeledSwitch("Motor embutido", useEmbedded, enabled = !busy) { useEmbedded = it }
        LabeledSwitch("Voz do sistema", useSystem, enabled = !busy) { useSystem = it }
        Text("Último recurso sempre ativo: texto em destaque + bipe.", fontSize = 13.sp)
    }

    if (showCredits) {
        val cards = remember {
            listOf("faber" to EmbeddedVoices.FABER_FP32, "cadu" to EmbeddedVoices.CADU_INT8, "jeff" to EmbeddedVoices.JEFF_INT8)
                .map { (name, v) -> name to OnnxPiperEngine.readModelCard(context, v) }
        }
        AlertDialog(
            onDismissRequest = { showCredits = false },
            confirmButton = { TextButton(onClick = { showCredits = false }) { Text("Fechar") } },
            title = { Text("Sobre / Créditos") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(CREDITS, fontSize = 13.sp)
                    // Links só por Intent (o lab não tem INTERNET): abrem no navegador do aparelho.
                    CREDIT_LINKS.forEach { (label, url) ->
                        TextButton(onClick = { openLink(context, url) }) { Text("$label: $url", fontSize = 12.sp) }
                    }
                    Text("\nONNX Runtime — licença (texto integral):", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(ONNX_RUNTIME_LICENSE, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    cards.forEach { (name, card) ->
                        Text("\nMODEL_CARD da voz $name (como publicado):", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(card ?: "(MODEL_CARD não encontrado no APK)", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }
            },
        )
    }
}

private fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        // Sem navegador: o endereço continua visível no texto.
    }
}

@Composable
private fun LabeledSwitch(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(label)
    }
}

private fun activeChainLabel(systemOffline: Boolean, embedded: Boolean): String =
    speechChainOrder(systemOffline, embedded).joinToString(" → ") { kind ->
        if (kind == EngineKind.SYSTEM_TTS) "SISTEMA (offline)" else label(kind)
    }

private fun label(kind: EngineKind): String = when (kind) {
    EngineKind.EMBEDDED -> "EMBUTIDO"
    EngineKind.SYSTEM_TTS -> "SISTEMA"
    EngineKind.TEXT_AND_BEEP -> "TEXTO+BIPE"
}

/** Tamanho do asset (sem compressão no APK), em MB; `?` se não der para ler. */
private fun assetMb(context: Context, name: String): String =
    runCatching { context.assets.openFd(name).use { "%.1f".format(Locale.ROOT, it.length / 1_000_000.0) } }.getOrDefault("?")

/** PSS total do processo, em MB (aproximado; `Debug.getPss` leva alguns ms). */
private fun pssMb(): Long = Debug.getPss() / 1024

private const val CREDITS = """Vozes embutidas: Piper pt_BR-faber-medium, pt_BR-cadu-medium e pt_BR-jeff-medium (repositório rhasspy/piper-voices, MIT). As versões int8 foram geradas a partir das originais por quantização dinâmica no build deste projeto (modificadas).
Datasets de fala faber, cadu e jeff: CC0 (OHF-Voice, voice-datasets).
faber é um ajuste fino (fine-tune) da voz base hifi_tts_92 (leitora 92 do Hi-Fi TTS, Cori Samuel), treinada no Hi-Fi TTS — Bakhturina et al., OpenSLR SLR109 — licença CC BY 4.0 (exige atribuição).
cadu e jeff são ajustes finos da voz base rdh (nl_BE, um locutor flamengo), CC0.
Licença do Hi-Fi TTS (CC BY 4.0) e página do conjunto de dados nos links abaixo.
Motor: ONNX Runtime 1.28.0, Copyright (c) Microsoft Corporation, licença MIT (texto integral abaixo). Pronúncia: G2P próprio deste projeto (sem espeak-ng).
Rastreamento: MediaPipe Face Landmarker (Google), Apache-2.0.
App: MIT."""

private val CREDIT_LINKS = listOf(
    "Licença CC BY 4.0 (Hi-Fi TTS)" to "https://creativecommons.org/licenses/by/4.0/",
    "Hi-Fi TTS (OpenSLR SLR109)" to "https://www.openslr.org/109/",
    "Licença do ONNX Runtime" to "https://github.com/microsoft/onnxruntime/blob/v1.28.0/LICENSE",
)

private const val ONNX_RUNTIME_LICENSE = """MIT License

Copyright (c) Microsoft Corporation

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE."""

