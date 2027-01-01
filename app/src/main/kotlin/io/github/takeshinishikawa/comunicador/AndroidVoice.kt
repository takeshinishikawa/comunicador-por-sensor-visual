package io.github.takeshinishikawa.comunicador

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.safety.AttentionSound
import io.github.takeshinishikawa.comunicador.voice.SpeechEngine
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.SystemVoiceChoice
import io.github.takeshinishikawa.comunicador.voice.TextBeepEngine
import io.github.takeshinishikawa.comunicador.wiring.Beep
import io.github.takeshinishikawa.comunicador.wiring.SystemVoice
import io.github.takeshinishikawa.comunicador.wiring.VoiceAnswer
import io.github.takeshinishikawa.comunicador.wiring.VoiceChain
import io.github.takeshinishikawa.comunicador.wiring.VoiceOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Voz do sistema em português **offline** e, sem ela, bipe (o texto quem mostra é a tela). Quem refaz a voz que morreu e a
 * mantém longe da thread da tela é [VoiceChain].
 */
class AndroidVoice(
    context: Context,
    clock: Clock,
    log: SafeLog,
    private val scope: CoroutineScope,
) : VoiceOutput {
    // Os bipes têm a sua thread para não esperar uma voz travada.
    private val toneWorker = Dispatchers.Default.limitedParallelism(1)
    private var tones: ToneGenerator? = null

    private val chain = VoiceChain(
        create = { engine -> SystemTts(SystemTtsEngine(context, engine)) },
        lastResort = TextBeepEngine(show = {}),
        clock = clock,
        log = log,
        scope = scope,
        lane = Dispatchers.Default.limitedParallelism(1),
        // IO, e não Default: uma thread presa num serviço de voz travado não faz falta ao resto do app.
        newWorker = { Dispatchers.IO.limitedParallelism(1) },
    )

    private class SystemTts(private val engine: SystemTtsEngine) : SystemVoice, SpeechEngine by engine {
        override var speechRate: Float by engine::speechRate
        override var speechPitch: Float by engine::speechPitch
        override suspend fun check(): VoiceAnswer? = engine.awaitStatus()?.let {
            val serves = when {
                it.usable -> if (engine.canSpeakNow()) true else null
                // Há a voz, mas o motor não a aceitou: dizer que falta seria falso.
                it.choice is SystemVoiceChoice.Offline || !it.answered -> null
                else -> false
            }
            VoiceAnswer(serves, it.defaultEngine, it.installedEngines)
        }
        override fun close() = engine.close()
    }

    override val state get() = chain.state

    /** Prepara a voz, ou procura outra se a de agora não serve. Chame ao abrir e ao voltar. */
    suspend fun refresh() = chain.refresh()

    override suspend fun say(text: String, rate: Float, pitch: Float): Boolean = chain.say(text, rate, pitch)

    override suspend fun attention(): Unit = AttentionSound().play()

    override suspend fun attentionOnAlarm(): Unit = AttentionSound(onAlarm = true).play()

    override fun beep(beep: Beep) {
        scope.launch(toneWorker) {
            // Sem saída de áudio o ToneGenerator lança: fica sem bipe e tenta de novo no próximo.
            val generator = tones ?: runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME) }.getOrNull().also { tones = it }
            val (tone, millis) = when (beep) {
                Beep.SELECTED, Beep.TARGET_DONE -> ToneGenerator.TONE_PROP_BEEP to 90
                Beep.GUIDE -> ToneGenerator.TONE_PROP_BEEP to 50
                Beep.FINISHED -> ToneGenerator.TONE_PROP_ACK to 330
                Beep.FAILED -> ToneGenerator.TONE_PROP_NACK to 450
            }
            generator?.startTone(tone, millis)
        }
    }

    private companion object {
        const val VOLUME = 80
    }
}
