package io.github.takeshinishikawa.comunicador.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Motor 2 da cadeia: `TextToSpeech` do sistema em PT-BR. Iniciado na construção (assíncrono); se não houver motor ou
 * voz PT-BR, [speak] devolve `Failed` e a cadeia passa ao próximo. 1ª amostra = `onStart` do utterance (aproximação:
 * o sistema não expõe a cabeça de reprodução). Precisa de `<queries>` para `TTS_SERVICE` (manifesto de `:voice`);
 * nenhuma permissão. Chame [close] no fim.
 */
class SystemTtsEngine(context: Context) : SpeechEngine {
    override val kind: EngineKind = EngineKind.SYSTEM_TTS

    private val ready = CompletableDeferred<Boolean>()
    private val ids = AtomicLong()

    private class Pending(val id: String, val onFirstAudio: () -> Unit, val done: (SpeechResult) -> Unit)

    @Volatile private var pending: Pending? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        onInit(status)
    }

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ready.complete(false)
            return
        }
        val lang = runCatching { tts.setLanguage(Locale.forLanguageTag("pt-BR")) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {
                pending?.takeIf { it.id == utteranceId }?.onFirstAudio?.invoke()
            }

            override fun onDone(utteranceId: String) = finish(utteranceId, SpeechResult.Completed(0, 0))

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = finish(utteranceId, SpeechResult.Failed(EventCode.SPEECH_FAILED))

            override fun onError(utteranceId: String, errorCode: Int) =
                finish(utteranceId, SpeechResult.Failed(EventCode.SPEECH_FAILED))

            override fun onStop(utteranceId: String, interrupted: Boolean) = finish(utteranceId, SpeechResult.Stopped)
        })
        ready.complete(lang >= TextToSpeech.LANG_AVAILABLE)
    }

    private fun finish(id: String, result: SpeechResult) {
        val p = pending ?: return
        if (p.id != id) return
        pending = null
        p.done(result)
    }

    /** Espera o motor do sistema iniciar (até [timeoutMillis]); `true` se há voz PT-BR. */
    suspend fun awaitReady(timeoutMillis: Long = INIT_TIMEOUT_MILLIS): Boolean =
        withTimeoutOrNull(timeoutMillis) { ready.await() } ?: false

    override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
        if (!awaitReady()) return SpeechResult.Failed(EventCode.SPEECH_FAILED)
        return run(onFirstAudio) { id -> tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) }
    }

    /** Sintetiza [text] em [file] (WAV do motor do sistema) sem tocar; só para frases-padrão do teste de ouvintes. */
    suspend fun synthesizeToFile(text: String, file: File): Boolean {
        if (!awaitReady()) return false
        val r = run({}) { id -> tts.synthesizeToFile(text, Bundle(), file, id) }
        return r is SpeechResult.Completed && file.length() > 0
    }

    private suspend fun run(onFirstAudio: () -> Unit, start: (String) -> Int): SpeechResult {
        val id = "u" + ids.incrementAndGet()
        return suspendCancellableCoroutine { cont ->
            pending = Pending(id, onFirstAudio) { r -> if (cont.isActive) cont.resume(r) }
            cont.invokeOnCancellation { if (pending?.id == id) stop() }
            if (start(id) != TextToSpeech.SUCCESS) finish(id, SpeechResult.Failed(EventCode.SPEECH_FAILED))
        }
    }

    override fun stop() {
        val p = pending
        tts.stop()
        // Alguns motores não chamam onStop depois de stop(): libera quem espera.
        if (p != null) finish(p.id, SpeechResult.Stopped)
    }

    fun close() {
        stop()
        tts.shutdown()
    }

    private companion object {
        const val INIT_TIMEOUT_MILLIS = 3_000L
    }
}
