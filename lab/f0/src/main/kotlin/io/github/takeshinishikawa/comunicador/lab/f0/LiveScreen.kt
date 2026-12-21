package io.github.takeshinishikawa.comunicador.lab.f0

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.FeatureSourceException
import io.github.takeshinishikawa.comunicador.gaze.ProvisionalDirectionEstimator
import io.github.takeshinishikawa.comunicador.vision.CameraFeatureSource
import io.github.takeshinishikawa.comunicador.vision.CameraStatus
import io.github.takeshinishikawa.comunicador.vision.device.DeviceProbe

private data class LiveReading(
    val features: FaceFeatures? = null,
    val direction: Direction = Direction.UNKNOWN,
    val horizontal: Float = Float.NaN,
    val vertical: Float = Float.NaN,
)

/**
 * Tela ao vivo do laboratório: pré-visualização da câmera frontal + painel com fps, latência de inferência p50/p95,
 * rosto sim/não, direção provisória (sem calibração) e a ficha do aparelho. Tela sempre ligada (`keepScreenOn`, sem
 * permissão). Nada é gravado.
 *
 * Modo leve (TK-039): interruptor que troca para [CameraFeatureSource.LITE_CONFIG] (320×240, teto 15 fps, CPU) para
 * aproximar um aparelho de entrada. A troca cancela a coleta; a nova só liga câmera e Landmarker depois que a anterior
 * desligou por completo (garantido por [CameraFeatureSource]).
 */
@Composable
fun LiveScreen(lifecycleOwner: LifecycleOwner) {
    val context = LocalContext.current
    val source = remember { CameraFeatureSource(context, lifecycleOwner) }
    val specs = remember { DeviceProbe.read(context.applicationContext) }
    var lite by remember { mutableStateOf(false) }
    val estimator = remember { ProvisionalDirectionEstimator() }
    var reading by remember { mutableStateOf(LiveReading()) }
    var failure by remember { mutableStateOf<String?>(null) }
    val perf by source.perf.collectAsState()
    val stats by source.stats.collectAsState()
    val cameraStatus by source.cameraStatus.collectAsState()

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Coleta só em STARTED: em STOPPED (app em segundo plano, tela apagada) a coleta é cancelada e a fonte desliga
    // câmera e Landmarker; ao voltar, uma nova coleta liga tudo de novo.
    LaunchedEffect(source, lite, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            failure = null
            reading = LiveReading()
            estimator.reset()
            source.config = if (lite) CameraFeatureSource.LITE_CONFIG else CameraFeatureSource.DEFAULT_CONFIG
            try {
                source.features.collect { f ->
                    val sample = estimator.update(f)
                    reading = LiveReading(f, sample.direction, estimator.lastHorizontal, estimator.lastVertical)
                }
            } catch (e: FeatureSourceException) {
                failure = "Falha: ${e.code.name} (${e.code.code})"
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { source.previewView }, modifier = Modifier.fillMaxSize())

        val f = reading.features
        val face = f?.facePresent == true
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(8.dp)
                .background(Color(0xAA000000))
                .padding(8.dp),
        ) {
            val cfg = perf.config
            val received = if (stats.frameWidth > 0) "${stats.frameWidth}×${stats.frameHeight} rot ${stats.rotationDegrees}°" else "—"
            Mono(
                "modo ${if (lite) "LEVE" else "padrão"}  |  pedido ${cfg.width}×${cfg.height}  recebido $received",
                color = if (lite) Color(0xFFFFD54F) else Color.White,
            )
            Mono(
                "alvo/teto ${cfg.targetFps} fps  |  delegado ${cfg.delegate}  |  blendshapes " +
                    "${if (cfg.blendshapesEnabled) "sim" else "não"}  |  threads: MediaPipe não expõe",
            )
            Mono("fps ${fmt(perf.measuredFps, 1)}  |  inferência p50 ${fmt(perf.inferenceP50Millis, 1)} ms  p95 ${fmt(perf.inferenceP95Millis, 1)} ms")
            Mono("em voo ${stats.inFlight}  enviados ${stats.admitted}  descartes ocupado ${stats.droppedBusy} taxa ${stats.droppedRate}")
            Mono("fora de ordem ${stats.outOfOrder}  prazo ${stats.staleReleases}  erros ${stats.errors}  conv. lenta ${stats.bitmapFallbacks}")
            Mono(
                "câmera: ${cameraLabel(cameraStatus)}",
                color = if (cameraStatus.isError) Color(0xFFFF6B6B) else Color.White,
            )
            Mono(if (face) "ROSTO: sim" else "ROSTO: não", color = if (face) Color(0xFF7CFC00) else Color(0xFFFF6B6B))
            if (f != null && face) {
                Mono("íris x E ${fmt(f.irisLeftX)} D ${fmt(f.irisRightX)}  y E ${fmt(f.irisLeftY)} D ${fmt(f.irisRightY)}")
                Mono("abertura E ${fmt(f.openLeft)} D ${fmt(f.openRight)}  íris ${fmt(f.irisDiameterPx, 1)} px")
                Mono("cabeça yaw ${fmt(f.headYaw, 0)}° pitch ${fmt(f.headPitch, 0)}° roll ${fmt(f.headRoll, 0)}° z ${fmt(f.headZ, 0)} cm")
                Mono("sinal h ${fmt(reading.horizontal)}  v ${fmt(reading.vertical)}  flags ${f.qualityFlags.bits}")
            }
            failure?.let { Mono(it, color = Color(0xFFFF6B6B)) }
        }

        Text(
            text = directionLabel(reading.direction),
            color = Color.White,
            fontSize = 44.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color(0x88000000))
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Mono(
            "direção PROVISÓRIA, sem calibração: cabeça parada e de frente",
            modifier = Modifier.align(Alignment.Center).padding(top = 120.dp),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .safeDrawingPadding()
                .padding(8.dp)
                .background(Color(0xAA000000))
                .padding(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = lite, onCheckedChange = { lite = it })
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Modo leve (simula aparelho de entrada — não substitui teste real)",
                    color = Color.White,
                    fontSize = 14.sp,
                )
            }
            Mono("${specs.manufacturer} ${specs.model}  API ${specs.sdkInt}")
            Mono("RAM ${"%.1f".format(specs.totalRamBytes / 1_073_741_824.0)} GiB  lowRam ${specs.isLowRamDevice}  núcleos ${specs.cpuCores}  máx ${specs.maxCpuFreqKhz?.let { it / 1000 } ?: "?"} MHz")
            Mono("SoC ${specs.socManufacturer ?: "?"} ${specs.socModel ?: "?"}  faixa provisória ${specs.provisionalTier}")
        }
    }
}

private fun cameraLabel(s: CameraStatus): String = when (s) {
    CameraStatus.OFF -> "desligada"
    CameraStatus.WAITING -> "aguardando ficar livre"
    CameraStatus.OPENING -> "abrindo"
    CameraStatus.OPEN -> "aberta"
    CameraStatus.CLOSED -> "fechada"
    CameraStatus.IN_USE -> "EM USO por outro app (feche-o)"
    CameraStatus.DISABLED -> "DESATIVADA (política do aparelho ou Não perturbe)"
    CameraStatus.UNAVAILABLE -> "INDISPONÍVEL (sem câmera frontal ou falha ao ligar)"
    CameraStatus.ERROR -> "ERRO (o sistema tenta reabrir)"
}

private fun directionLabel(d: Direction): String = when (d) {
    Direction.CENTER -> "CENTRO"
    Direction.LEFT -> "ESQUERDA"
    Direction.RIGHT -> "DIREITA"
    Direction.UP -> "CIMA"
    Direction.DOWN -> "BAIXO"
    Direction.UNKNOWN -> "—"
}

private fun fmt(v: Float, decimals: Int = 2): String = if (v.isNaN()) "—" else "%.${decimals}f".format(v)

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier, color: Color = Color.White) {
    Text(text = text, color = color, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = modifier)
}
