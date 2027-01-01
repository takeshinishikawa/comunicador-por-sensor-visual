package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.gaze.DirectionCalibration
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkEnd
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkOutput
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkPrompt
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkProtocol
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkResult
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkSummary
import io.github.takeshinishikawa.comunicador.gaze.RapidBlinkTally
import io.github.takeshinishikawa.comunicador.gaze.Verdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/** Resultado com as condições em que foi medido ([conditions]: orientação, modo e resolução). */
internal data class RapidBlinkOutcome(val result: RapidBlinkResult, val conditions: String)

/**
 * Teste das piscadas rápidas (TK-243): liga o [RapidBlinkProtocol] de `:gaze` à voz ([GuideVoice]). Recebe os quadros da tela ao vivo.
 * [tallies] soma as contagens longas por condições iguais e sobrevive à sessão, só em RAM.
 */
internal class RapidBlinkSession(
    context: Context,
    scope: CoroutineScope,
    private val tallies: MutableMap<String, RapidBlinkTally>,
    private val conditions: () -> String,
) : RapidBlinkOutput {
    private val clock = Clock { System.nanoTime() }
    val voice = GuideVoice(context, scope, clock)
    private var protocol: RapidBlinkProtocol? = null
    private var startConditions = ""

    /** `null` = nada rodando. */
    var running by mutableStateOf<RapidBlinkProtocol.Mode?>(null)
        private set
    var outcome by mutableStateOf<RapidBlinkOutcome?>(null)
        private set

    /** O que a contagem longa já somou nas condições de agora; completa, a próxima começa do zero. */
    fun tally(): RapidBlinkTally = tallies[conditions()]?.takeUnless { it.complete } ?: RapidBlinkTally()

    fun start(mode: RapidBlinkProtocol.Mode, calibration: DirectionCalibration) {
        if (running != null) return
        startConditions = conditions()
        outcome = null
        running = mode
        // Guardado antes de começar: a 1ª fala já sai dentro de start().
        val fresh = RapidBlinkProtocol(calibration, clock, this, mode, seed = System.nanoTime(), previous = tally())
        protocol = fresh
        fresh.start()
    }

    fun onFrame(f: FaceFeatures) {
        protocol?.onFrame(f)
        refresh()
    }

    fun onTick() {
        protocol?.onTick()
        refresh()
    }

    fun stop(reason: RapidBlinkEnd) {
        protocol?.stop(reason)
        refresh()
    }

    /** Volta à escolha, para refazer. */
    fun again() {
        voice.stopSpeech()
        // A pessoa pode ter instalado uma voz; o motor do sistema só procura uma vez.
        if (outcome?.result?.end == RapidBlinkEnd.NO_VOICE) voice.recreateSystem {}
        protocol = null
        outcome = null
    }

    override fun say(id: Int, prompt: RapidBlinkPrompt) {
        val speaker = protocol // o fim de uma fala antiga nunca chega à execução seguinte
        voice.say(prompt.text) { audible ->
            speaker?.onSpeechDone(id, audible)
            refresh()
        }
    }

    override fun stopSpeech() = voice.stopSpeech()

    fun close() = voice.close()

    private fun refresh() {
        val r = protocol?.result ?: return
        if (running == null) return
        running = null
        r.tally?.let { tallies[startConditions] = it }
        outcome = RapidBlinkOutcome(r, startConditions)
    }
}

/**
 * Tela das piscadas rápidas. Durante o teste, fundo neutro e só o botão de encerrar: as ordens vêm por voz e o resultado, no fim.
 * Sem [calibration] na orientação atual, só oferece calibrar.
 */
@Composable
internal fun RapidBlinkScreen(
    session: RapidBlinkSession,
    calibration: DirectionCalibration?,
    device: String,
    onCalibrate: () -> Unit,
    onExit: () -> Unit,
) {
    LaunchedEffect(session) { session.voice.prepare() }
    LaunchedEffect(session) {
        while (true) {
            session.onTick()
            delay(50L)
        }
    }
    val running = session.running
    val outcome = session.outcome
    BackHandler { if (running != null) session.stop(RapidBlinkEnd.USER) else onExit() }
    // O detector de toque impede que o toque chegue aos botões da tela ao vivo, por baixo.
    Box(Modifier.fillMaxSize().background(STAGE).pointerInput(Unit) { detectTapGestures {} }.safeDrawingPadding()) {
        when {
            running != null -> OutlinedButton(
                onClick = { session.stop(RapidBlinkEnd.USER) },
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).height(56.dp),
            ) { Text(if (running == RapidBlinkProtocol.Mode.LONG) "Encerrar e ver o parcial" else "Encerrar") }
            outcome != null -> RapidBlinkResultPanel(outcome, device, session.voice.rate, onAgain = { session.again() }, onExit = onExit)
            else -> RapidBlinkStartPanel(session, calibration, onCalibrate, onExit)
        }
    }
}

@Composable
private fun RapidBlinkStartPanel(session: RapidBlinkSession, calibration: DirectionCalibration?, onCalibrate: () -> Unit, onExit: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label("Piscadas rápidas", size = 22, bold = true)
        if (calibration == null) {
            Label("Falta calibrar nesta posição do celular. Toque em Calibrar e depois volte aqui.", color = WAITING)
            Button(onClick = onCalibrate, modifier = Modifier.fillMaxWidth().height(64.dp)) { Text("Calibrar", fontSize = 20.sp) }
        } else {
            Label("Celular apoiado, rosto na câmera. A voz diz o que fazer. No fim, fotografe o resultado.")
            Label(session.voice.status, color = Color(0xFF80D8FF))
            GuideRatePicker(session.voice)
            val tally = session.tally()
            val sum = if (tally.sessions > 0) ", já tem ${RapidBlinkSummary.clock(tally.faceMillis)}" else ""
            for ((text, mode) in listOf(
                "Teste guiado (3 min)" to RapidBlinkProtocol.Mode.TEST,
                "Contagem vendo TV (30 min$sum)" to RapidBlinkProtocol.Mode.LONG,
            )) {
                Button(
                    enabled = session.voice.ready,
                    onClick = { session.start(mode, calibration) },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                ) { Text(if (session.voice.ready) text else "Preparando…", fontSize = 18.sp) }
            }
        }
        OutlinedButton(onClick = onExit, modifier = Modifier.height(56.dp)) { Text("Voltar") }
    }
}

private val WAITING = Color(0xFFFFD54F)

private fun colorOf(v: Verdict): Color = when (v) {
    Verdict.PASSED -> Color(0xFF7CFC00)
    Verdict.FAILED -> Color(0xFFFF8A80)
    Verdict.NOT_MEASURED, Verdict.SMALL_MOVEMENT -> WAITING
}

/** Cabe numa foto. Os textos vêm de [RapidBlinkSummary] (testado em `:gaze`). */
@Composable
private fun RapidBlinkResultPanel(o: RapidBlinkOutcome, device: String, rate: GuideRate, onAgain: () -> Unit, onExit: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(8.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Label("Piscadas rápidas: resultado (fotografe)", size = 15, bold = true)
        for (v in RapidBlinkSummary.verdicts(o.result)) {
            Label(v.title, size = 18, bold = true, color = colorOf(v.verdict))
            Mono(v.detail)
        }
        RapidBlinkSummary.warnings(o.result).forEach { Label(it, size = 14, color = WAITING) }
        RapidBlinkSummary.details(o.result).forEach { Mono(it) }
        Mono(o.conditions)
        Mono("versão ${BuildConfig.VERSION_NAME}  voz ${rate.label}")
        Mono(device)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAgain) { Text("Fazer outra vez") }
            OutlinedButton(onClick = onExit) { Text("Voltar") }
        }
    }
}
