package io.github.takeshinishikawa.comunicador.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** O que o motor do sistema ofereceu e o que foi escolhido (para a tela; sem texto falado). */
data class SystemVoiceStatus(
    /** Pacote do motor padrão do aparelho (ex.: `com.google.android.tts`), ou `null` se este não iniciou. */
    val enginePackage: String?,
    /** Motores de TTS instalados (pacotes). */
    val installedEngines: List<String>,
    val choice: SystemVoiceChoice,
    /** `setVoice` na voz offline escolhida deu certo. */
    val applied: Boolean,
    /** O motor listou as vozes: só assim "não há voz em português" é resposta dele. */
    val answered: Boolean = true,
    /** Pacote do motor padrão do aparelho, mesmo se este não iniciou. */
    val defaultEngine: String? = enginePackage,
) {
    /** Só fala se há voz pt-BR offline aplicada. */
    val usable: Boolean get() = applied && choice is SystemVoiceChoice.Offline
}

/**
 * Motor da cadeia: `TextToSpeech` do sistema em PT-BR, **só com voz offline**. Iniciado na construção (assíncrono):
 * lista as vozes do motor padrão, ou do de [enginePackage], escolhe por [SystemVoicePolicy] (pt-BR instalada e sem rede) e força `setVoice`
 * nela. Sem essa voz (só voz de rede, não baixada ou nenhuma em português), [speak] devolve `Failed` sem falar — a
 * frase do usuário nunca vai para o servidor do motor — e a cadeia passa ao próximo. A voz é conferida e reaplicada
 * antes de cada fala. 1ª amostra = `onStart` do utterance (aproximação: o sistema não expõe a cabeça de reprodução).
 * Precisa de `<queries>` para `TTS_SERVICE` (manifesto de `:voice`); nenhuma permissão. Chame [close] no fim.
 *
 * @param enginePackage `null` = o padrão do aparelho. Se o pedido não abrir, o Android pode dar outro: a regra da voz é a mesma.
 */
class SystemTtsEngine(context: Context, enginePackage: String? = null) : SpeechEngine {
    override val kind: EngineKind = EngineKind.SYSTEM_TTS

    private val ready = CompletableDeferred<SystemVoiceStatus>()
    @Volatile private var chosen: Voice? = null
    private val ids = AtomicLong()

    private class Pending(val id: String, val onFirstAudio: () -> Unit, val done: (SpeechResult) -> Unit)

    @Volatile private var pending: Pending? = null

    /**
     * Velocidade das próximas falas de [speak] (`setSpeechRate`: 1 = normal do motor; o teste guiado usa ~1,3 para a
     * guia). [synthesizeToFile] fala sempre em 1 (teste cego de vozes).
     */
    @Volatile var speechRate: Float = 1f
        set(value) {
            require(value in MIN_RATE..MAX_RATE) { "velocidade fora da faixa" }
            field = value
        }

    /** Tom das próximas falas de [speak] (`setPitch`: 1 = normal do motor). [synthesizeToFile] fala sempre em 1. */
    @Volatile var speechPitch: Float = 1f
        set(value) {
            require(value in MIN_PITCH..MAX_PITCH) { "tom fora da faixa" }
            field = value
        }

    private val started = CompletableDeferred<Int>()
    private val tts: TextToSpeech = TextToSpeech.OnInitListener { status -> started.complete(status) }.let { listener ->
        if (enginePackage == null) TextToSpeech(context.applicationContext, listener) else TextToSpeech(context.applicationContext, listener, enginePackage)
    }

    init {
        // O Android pode avisar antes de [tts] existir: o aviso só é tratado daqui, com a construção acabada. Fora da thread principal,
        // porque listar as vozes é chamada a outro processo: preso lá, travaria a tela.
        CoroutineScope(Dispatchers.IO).launch { onInit(started.await()) }
    }

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            // Quem lista os motores é o Android, e não o que falhou.
            ready.complete(SystemVoiceStatus(null, installedEngines(), SystemVoiceChoice.NoPortuguese, applied = false, answered = false, defaultEngine()))
            return
        }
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
        ready.complete(selectOfflineVoice())
    }

    private fun defaultEngine(): String? = runCatching { tts.defaultEngine }.getOrNull()

    private fun installedEngines(): List<String> = runCatching { tts.engines.map { it.name } }.getOrDefault(emptyList())

    // Escolhe e aplica a voz offline. Qualquer erro do motor = sem voz utilizável (a cadeia segue).
    private fun selectOfflineVoice(): SystemVoiceStatus {
        val listed = runCatching { tts.voices?.toList() }.getOrNull()
        val voices = listed.orEmpty()
        val infos = voices.map { it.toInfo() }
        val choice = SystemVoicePolicy.choose(infos)
        var applied = false
        if (choice is SystemVoiceChoice.Offline) {
            val voice = voices.firstOrNull { it.name == choice.voice.name }
            if (voice != null && runCatching { tts.setVoice(voice) }.getOrDefault(TextToSpeech.ERROR) == TextToSpeech.SUCCESS) {
                chosen = voice
                applied = true
            }
        }
        return SystemVoiceStatus(defaultEngine(), installedEngines(), choice, applied, answered = listed != null)
    }

    // Antes de cada fala: a voz em uso tem de ser a escolhida E continuar aceitável pela política com os dados atuais
    // do motor (a voz pode ter sido desinstalada ou passado a exigir rede com o app aberto). Reaplica se o motor a
    // trocou. false = não dá para garantir voz offline (a cadeia passa ao próximo motor sem falar).
    private fun ensureVoice(): Boolean {
        val voice = chosen ?: return false
        var current = runCatching { tts.voice }.getOrNull()
        if (current?.name != voice.name) {
            if (runCatching { tts.setVoice(voice) }.getOrDefault(TextToSpeech.ERROR) != TextToSpeech.SUCCESS) return false
            current = runCatching { tts.voice }.getOrNull()
        }
        val active = current ?: return false
        return active.name == voice.name && SystemVoicePolicy.isUsable(active.toInfo())
    }

    private fun finish(id: String, result: SpeechResult) {
        val p = pending ?: return
        if (p.id != id) return
        pending = null
        p.done(result)
    }

    /** Espera o motor do sistema iniciar (até [timeoutMillis]); `true` se há voz pt-BR **offline** aplicada. */
    suspend fun awaitReady(timeoutMillis: Long = INIT_TIMEOUT_MILLIS): Boolean = awaitStatus(timeoutMillis)?.usable ?: false

    /** O mesmo que [speak] confere antes de falar: o motor ainda responde, com a voz escolhida. Pode prender a thread. */
    fun canSpeakNow(): Boolean = ensureVoice()

    /** Estado da escolha da voz (até [timeoutMillis]); `null` se o motor não respondeu a tempo. */
    suspend fun awaitStatus(timeoutMillis: Long = INIT_TIMEOUT_MILLIS): SystemVoiceStatus? =
        withTimeoutOrNull(timeoutMillis) { ready.await() }

    override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
        if (!awaitReady() || !ensureVoice()) return SpeechResult.Failed(EventCode.SPEECH_FAILED)
        runCatching { tts.setSpeechRate(speechRate) }
        runCatching { tts.setPitch(speechPitch) }
        return run(onFirstAudio) { id -> tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) }
    }

    /** Sintetiza [text] em [file] (WAV do motor do sistema) sem tocar; só para frases-padrão do teste de ouvintes. */
    suspend fun synthesizeToFile(text: String, file: File): Boolean {
        if (!awaitReady() || !ensureVoice()) return false
        runCatching { tts.setSpeechRate(1f) }
        runCatching { tts.setPitch(1f) }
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
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 2.5f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2f

        // Alguns motores informam o código ISO 3 (por/BRA) e outros o de 2 letras: a política aceita os dois.
        fun Voice.toInfo(): SystemVoiceInfo = SystemVoiceInfo(
            name = name,
            language = locale?.language.orEmpty(),
            country = locale?.country.orEmpty(),
            networkRequired = isNetworkConnectionRequired,
            notInstalled = features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true,
            quality = quality,
            latency = latency,
            engineAlias = name.endsWith(ALIAS_SUFFIX, ignoreCase = true) || features?.contains(ALIAS_FEATURE) == true,
            networkCapable = features?.let {
                TextToSpeech.Engine.KEY_FEATURE_NETWORK_TIMEOUT_MS in it ||
                    TextToSpeech.Engine.KEY_FEATURE_NETWORK_RETRIES_COUNT in it
            } == true,
        )

        // Voz "apelido" do Google TTS (a que setLanguage usa): o motor decide qual voz real e se usa rede.
        const val ALIAS_SUFFIX = "-language"
        const val ALIAS_FEATURE = "legacySetLanguageVoice"
    }
}
