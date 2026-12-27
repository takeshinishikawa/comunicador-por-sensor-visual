package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.gaze.GuidedBeep
import io.github.takeshinishikawa.comunicador.voice.EngineKind
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.TextBeepEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Velocidade da voz da **guia** dos testes (não das frases do usuário): `setSpeechRate` na voz do sistema e
 * `length_scale ÷ valor` na voz embutida. Escolhida na tela inicial e lembrada (`lab_guided_test`, só o id).
 */
internal enum class GuideRate(val label: String, val value: Float) {
    SLOW("lenta", 1.0f),
    NORMAL("normal", 1.3f),
    FAST("rápida", 1.6f),
    ;

    companion object {
        val DEFAULT = NORMAL
        fun byId(id: String?): GuideRate = entries.firstOrNull { it.name == id } ?: DEFAULT
    }
}

/**
 * Voz e bipes dos testes guiados (retrato × paisagem, movimento e olhar): cadeia do L07b (voz do sistema pt-BR **offline** → voz
 * embutida → texto + bipe) e [ToneGenerator] (sem permissão). Quem usa chama [prepare] e [playTones] num efeito e
 * [close] ao sair. Só a velocidade da guia fica guardada.
 */
internal class GuideVoice(private val context: Context, private val scope: CoroutineScope, private val clock: Clock) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Já há voz para começar. */
    var ready by mutableStateOf(false)
        private set
    var status by mutableStateOf("Preparando a voz…")
        private set

    /** Velocidade da voz da guia (lembrada entre execuções). */
    var rate by mutableStateOf(GuideRate.byId(prefs.getString(KEY_RATE, null)))
        private set

    /** Texto do último recurso da cadeia (só aparece se nenhuma voz falou). */
    var fallbackText by mutableStateOf<String?>(null)
        private set

    private var system = SystemTtsEngine(context)
    private val textBeep = TextBeepEngine { fallbackText = it }
    private var embedded: OnnxPiperEngine? = null
    private var chain: SpeechOrchestrator? = null
    private var speechJob: Job? = null
    private val tones = Channel<GuidedBeep>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val toneGenerator: ToneGenerator? = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME) }.getOrNull()
    /** Um bipe da fila está tocando. */
    private var toning = false
    private var closed = false

    private var systemOffline = false
    private var systemLine = "Voz do sistema: verificando…"
    private var embeddedLine = "Voz embutida: carregando…"

    fun selectRate(r: GuideRate) {
        rate = r
        prefs.edit().putString(KEY_RATE, r.name).apply()
        applyRate()
    }

    private fun applyRate() {
        system.speechRate = rate.value
        embedded?.speechRate = rate.value
    }

    /**
     * Prepara a cadeia do L07b: voz do sistema pt-BR **offline** primeiro (se houver), voz embutida de reserva, texto +
     * bipe por último. Com voz do sistema offline, Começar libera logo e a embutida carrega em seguida (até 20 s); sem
     * ela, espera a embutida como antes.
     */
    suspend fun prepare() {
        applyRate()
        val found = system.awaitStatus()
        systemOffline = found?.usable == true
        systemLine = describeSystemVoice(found)
        if (closed) return
        if (systemOffline) {
            chain = labSpeechChain(system, true, null, textBeep, clock)
            ready = true
        }
        updateStatus()
        var loaded: OnnxPiperEngine? = null
        try {
            loaded = withTimeoutOrNull(VOICE_LOAD_TIMEOUT_MILLIS) {
                OnnxPiperEngine.load(context.applicationContext, VOICE_THREADS, voice = LabEmbeddedVoices.selected(context))
                    .also { it.warmUp() }
            }
            embeddedLine = if (loaded != null) {
                "Voz embutida pronta (${loaded.voice.label}, reserva; troque em Lab F0 · Voz)."
            } else {
                "Voz embutida demorou: fica fora."
            }
        } catch (e: CancellationException) {
            loaded?.close()
            throw e
        } catch (e: Exception) {
            embeddedLine = "Voz embutida indisponível (${e.javaClass.simpleName})."
        }
        if (closed) {
            loaded?.close()
            return
        }
        embedded = loaded
        applyRate()
        chain = labSpeechChain(system, systemOffline, loaded, textBeep, clock)
        ready = true
        updateStatus()
    }

    private fun updateStatus() {
        val first = when {
            systemOffline -> "Fala: voz do sistema (offline)."
            embedded != null -> "Fala: voz embutida."
            else -> "Fala: ainda sem voz."
        }
        status = "$first\n$systemLine\n$embeddedLine"
    }

    /** Toca os bipes em fila, um depois do outro (acerto seguido de fim não se atropelam). */
    suspend fun playTones() {
        for (b in tones) {
            val (tone, millis) = when (b) {
                GuidedBeep.TARGET -> ToneGenerator.TONE_PROP_BEEP to 90L
                GuidedBeep.HIT -> ToneGenerator.TONE_PROP_ACK to 330L
                GuidedBeep.MISS -> ToneGenerator.TONE_PROP_NACK to 450L
                GuidedBeep.END -> ToneGenerator.TONE_PROP_PROMPT to 300L
                GuidedBeep.GUIDE -> continue // nunca entra na fila: ver [beep]
            }
            toning = true
            try {
                runCatching { toneGenerator?.startTone(tone, millis.toInt()) }
                delay(millis + 60L)
            } finally {
                toning = false
            }
        }
    }

    /**
     * O bipe do guia (grave e curto, até 5 por segundo) toca na hora ou se perde, sem fila: não acumula nem atrasa os outros, e o que
     * chega em seguida o corta.
     */
    fun beep(beep: GuidedBeep) {
        if (beep != GuidedBeep.GUIDE) {
            tones.trySend(beep)
        } else if (!toning) {
            runCatching { toneGenerator?.startTone(ToneGenerator.TONE_SUP_DIAL, GUIDE_BEEP_MILLIS) }
        }
    }

    /** Fala [text] (interrompe a anterior); [onDone] recebe se **alguma voz** falou (texto + bipe não conta). */
    fun say(text: String, onDone: (audible: Boolean) -> Unit) {
        speechJob?.cancel()
        fallbackText = null
        val orchestrator = chain ?: labSpeechChain(system, systemOffline, embedded, textBeep, clock).also { chain = it }
        speechJob = scope.launch {
            val outcome = orchestrator.speakDetailed(text)
            onDone(
                outcome.result is SpeechResult.Stopped ||
                    outcome.spokenBy == EngineKind.EMBEDDED || outcome.spokenBy == EngineKind.SYSTEM_TTS,
            )
        }
    }

    fun stopSpeech() {
        chain?.stop()
        speechJob?.cancel()
        speechJob = null
    }

    /** A pessoa pode ter instalado uma voz: recria o motor do sistema (ele só inicializa uma vez) e chama [then]. */
    fun recreateSystem(then: () -> Unit) {
        val old = system
        val fresh = SystemTtsEngine(context)
        system = fresh
        applyRate()
        old.close()
        scope.launch {
            val found = fresh.awaitStatus()
            systemOffline = found?.usable == true
            systemLine = describeSystemVoice(found)
            chain = labSpeechChain(fresh, systemOffline, embedded, textBeep, clock)
            updateStatus()
            then()
        }
    }

    fun close() {
        closed = true
        stopSpeech()
        tones.close()
        embedded?.close()
        embedded = null
        system.close()
        runCatching { toneGenerator?.release() }
    }

    companion object {
        /** Também guarda o contador de execuções do teste guiado. */
        const val PREFS = "lab_guided_test"
        private const val VOICE_LOAD_TIMEOUT_MILLIS = 20_000L
        private const val VOICE_THREADS = 2
        private const val TONE_VOLUME = 80
        private const val GUIDE_BEEP_MILLIS = 60
        private const val KEY_RATE = "guide_rate"
    }
}

/** Seletor da velocidade da guia (lembrada). Não muda tempos do teste nem as frases do usuário. */
@Composable
internal fun GuideRatePicker(voice: GuideVoice) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label("Voz da guia: ")
        for (r in GuideRate.entries) {
            val selected = voice.rate == r
            OutlinedButton(
                onClick = { voice.selectRate(r) },
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (selected) Color(0xFF2E7D32) else Color.Transparent,
                    contentColor = Color.White,
                ),
                modifier = Modifier.padding(end = 6.dp),
            ) { Text(r.label) }
        }
    }
}

/** Pausa dos testes guiados; [hint] diz de onde o Continuar segue. */
@Composable
internal fun PausePanel(noVoice: Boolean, hint: String, onResume: () -> Unit, onExit: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.align(Alignment.Center).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (noVoice) {
                Label("Sem voz", size = 26, bold = true)
                Label(
                    "Sem voz: instale uma voz Português (Brasil) offline no sistema e toque para continuar. " +
                        "O teste não segue sem voz, para você não precisar ler. Voz que só funciona com internet não é usada.",
                )
                Label(SETUP_HINT, color = Color(0xFFBBBBBB))
                OutlinedButton(onClick = { openTtsSettings(context) }) { Text("Abrir voz do sistema") }
            } else {
                Label("Pausado", size = 26, bold = true)
            }
            Label(hint)
            Button(onClick = onResume, modifier = Modifier.height(72.dp).width(240.dp)) { Text("Continuar", fontSize = 22.sp) }
            OutlinedButton(onClick = onExit, modifier = Modifier.height(56.dp)) { Text("Sair do teste") }
        }
    }
}

@Composable
internal fun Label(text: String, size: Int = 16, bold: Boolean = false, color: Color = Color.White) {
    Text(text = text, color = color, fontSize = size.sp, fontFamily = FontFamily.SansSerif, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

/** Fundo neutro dos testes guiados. */
internal val STAGE = Color(0xFF202124)
