package io.github.takeshinishikawa.comunicador

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import io.github.takeshinishikawa.comunicador.core.port.Clock
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.safety.AttentionSound
import io.github.takeshinishikawa.comunicador.voice.EngineKind
import io.github.takeshinishikawa.comunicador.voice.SpeechOrchestrator
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import io.github.takeshinishikawa.comunicador.voice.TextBeepEngine
import io.github.takeshinishikawa.comunicador.wiring.Beep
import io.github.takeshinishikawa.comunicador.wiring.VoiceOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Voz do sistema em português **offline** e, sem ela, bipe (o texto quem mostra é a tela). O motor é criado e chamado fora da
 * thread da tela: um serviço de voz travado prende só a fala.
 */
class AndroidVoice(
    private val context: Context,
    private val clock: Clock,
    private val log: SafeLog,
    private val scope: CoroutineScope,
) : VoiceOutput {
    private class Chain(val system: SystemTtsEngine?, val speech: SpeechOrchestrator)

    // Uma tarefa por vez em cada um. Os bipes têm o seu para não esperar uma voz travada.
    private val voiceWorker = Dispatchers.Default.limitedParallelism(1)
    private val toneWorker = Dispatchers.Default.limitedParallelism(1)
    private val creating = Mutex()
    private var chain: Chain? = null
    private var tones: ToneGenerator? = null

    /** Prepara a voz; sem voz utilizável, procura de novo: a pessoa pode ter acabado de instalar uma. Chame ao abrir. */
    suspend fun refresh(): Unit = withContext(voiceWorker) {
        creating.withLock {
            val old = chain
            if (old?.system?.awaitReady() == true) return@withLock
            chain = create()
            old?.system?.close()
        }
    }

    override suspend fun say(text: String, rate: Float): Boolean = withContext(voiceWorker) {
        val chain = chain ?: create().also { chain = it }
        chain.system?.speechRate = rate
        chain.speech.speakDetailed(text).spokenBy == EngineKind.SYSTEM_TTS
    }

    override suspend fun attention(): Unit = AttentionSound().play()

    override fun beep(beep: Beep) {
        scope.launch(toneWorker) {
            // Sem saída de áudio o ToneGenerator lança: fica sem bipe e tenta de novo no próximo.
            val generator = tones ?: runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME) }.getOrNull().also { tones = it }
            val (tone, millis) = when (beep) {
                Beep.SELECTED, Beep.TARGET_DONE -> ToneGenerator.TONE_PROP_BEEP to 90
                Beep.FINISHED -> ToneGenerator.TONE_PROP_ACK to 330
                Beep.FAILED -> ToneGenerator.TONE_PROP_NACK to 450
            }
            generator?.startTone(tone, millis)
        }
    }

    private fun create(): Chain {
        val system = runCatching { SystemTtsEngine(context) }.getOrNull()
        return Chain(system, SpeechOrchestrator(listOfNotNull(system, TextBeepEngine(show = {})), clock, log))
    }

    private companion object {
        const val VOLUME = 80
    }
}
