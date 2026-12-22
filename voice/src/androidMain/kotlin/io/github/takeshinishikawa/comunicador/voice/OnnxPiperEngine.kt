package io.github.takeshinishikawa.comunicador.voice

import ai.onnxruntime.OrtException
import android.content.Context
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.g2p.PiperVoiceConfig
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Motor A do spike (TK-049): voz Piper `pt_BR-faber-medium` num runner próprio sobre ONNX Runtime. Sem espeak-ng:
 * os IDs vêm do G2P de `:g2p` com o `phoneme_id_map` real do `.onnx.json` empacotado.
 *
 * Uma thread de síntese própria (fora da principal); sessão criada uma vez em [load]. Fala frase a frase: sintetiza
 * a 1ª frase inteira, começa a tocar e sintetiza as próximas enquanto toca (pausa de 0,2 s entre frases, como o
 * Piper). [lastStats] traz 1ª amostra, síntese, áudio e RTF da última fala. Chame [close] no fim.
 */
class OnnxPiperEngine private constructor(
    private val model: PiperOnnxModel,
    private val frontend: PiperFrontend,
    val sampleRate: Int,
) : SpeechEngine, AutoCloseable {
    override val kind: EngineKind = EngineKind.EMBEDDED

    val threads: Int get() = model.threads

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-synth") }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile private var player: PcmPlayer? = null

    @Volatile var lastStats: SynthesisStats? = null
        private set

    /** Fonemas do texto (para o painel do lab; nunca registrar). */
    fun phonemize(text: String): String = frontend.phonemize(text)

    override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult =
        withContext(dispatcher) { speakOnSynthThread(text, onFirstAudio) }

    private suspend fun speakOnSynthThread(text: String, onFirstAudio: () -> Unit): SpeechResult {
        val start = System.nanoTime()
        val sentences = frontend.sentences(text)
        if (sentences.isEmpty()) return SpeechResult.Completed(0, 0)
        val p = PcmPlayer(sampleRate)
        player = p
        val firstAudioAt = AtomicLong(0)
        val signal = {
            if (firstAudioAt.compareAndSet(0, System.nanoTime())) onFirstAudio()
        }
        try {
            if (!p.open()) return SpeechResult.Failed(EventCode.SPEECH_FAILED)
            var synthNanos = 0L
            var firstSentenceNanos = 0L
            var samples = 0L
            var unknown = 0
            for ((i, s) in sentences.withIndex()) {
                if (p.stopped) return SpeechResult.Stopped
                val t0 = System.nanoTime()
                val audio = model.run(s)
                val dt = System.nanoTime() - t0
                if (i == 0) firstSentenceNanos = dt
                synthNanos += dt
                samples += audio.size
                unknown += s.unknownSymbols
                if (i > 0 && !p.writeSilence(sampleRate * SENTENCE_SILENCE_MS / 1000, signal)) return SpeechResult.Stopped
                if (!p.write(Pcm.floatToPcm16(audio), signal)) return SpeechResult.Stopped
            }
            if (!p.drain()) return SpeechResult.Stopped
            val end = System.nanoTime()
            val first = firstAudioAt.get().takeIf { it != 0L } ?: end
            lastStats = SynthesisStats(
                sentences = sentences.size,
                firstAudioMillis = (first - start) / NANOS_PER_MILLI,
                firstSentenceSynthMillis = firstSentenceNanos / NANOS_PER_MILLI,
                synthMillis = synthNanos / NANOS_PER_MILLI,
                audioMillis = Pcm.durationMillis(samples, sampleRate),
                rtf = Pcm.realTimeFactor(synthNanos, samples, sampleRate),
                unknownSymbols = unknown,
                threads = model.threads,
            )
            return SpeechResult.Completed((first - start) / NANOS_PER_MILLI, (end - start) / NANOS_PER_MILLI)
        } catch (e: OrtException) {
            return if (p.stopped) SpeechResult.Stopped else SpeechResult.Failed(EventCode.SPEECH_FAILED)
        } finally {
            p.release()
            player = null
        }
    }

    /** Sintetiza sem tocar (PCM 16-bit mono a [sampleRate] Hz, frases separadas por 0,2 s). Para exportar WAV. */
    suspend fun synthesize(text: String): ShortArray = withContext(dispatcher) {
        val parts = frontend.sentences(text).map { Pcm.floatToPcm16(model.run(it)) }
        val gap = ShortArray(sampleRate * SENTENCE_SILENCE_MS / 1000)
        val out = ShortArray(parts.sumOf { it.size } + gap.size * maxOf(0, parts.size - 1))
        var pos = 0
        parts.forEachIndexed { i, pcm ->
            if (i > 0) pos += gap.size
            pcm.copyInto(out, pos)
            pos += pcm.size
        }
        out
    }

    /** 1ª inferência (fria) com uma palavra curta, sem tocar. Devolve os ms. */
    suspend fun warmUp(): Long = withContext(dispatcher) {
        val t0 = System.nanoTime()
        frontend.sentences("olá").forEach { model.run(it) }
        (System.nanoTime() - t0) / NANOS_PER_MILLI
    }

    override fun stop() {
        player?.stop()
        model.terminate()
    }

    override fun close() {
        stop()
        executor.execute { model.close() }
        executor.shutdown()
    }

    companion object {
        const val MODEL_ASSET = "pt_BR-faber-medium.onnx"
        const val CONFIG_ASSET = "pt_BR-faber-medium.onnx.json"
        const val MODEL_CARD_ASSET = "pt_BR-faber-medium.MODEL_CARD.txt"

        private const val SENTENCE_SILENCE_MS = 200
        private const val NANOS_PER_MILLI = 1_000_000L

        /**
         * Lê o `.onnx.json`, copia o `.onnx` do APK para o armazenamento do app (uma vez; conferido pelo tamanho) e
         * cria a sessão. Fora da thread principal. Lança `IOException`, `OrtException` ou `IllegalArgumentException`
         * se o modelo faltar ou não abrir (a cadeia segue sem o motor embutido).
         */
        suspend fun load(context: Context, threads: Int = 2, log: SafeLog? = null): OnnxPiperEngine =
            withContext(Dispatchers.IO) {
                val json = context.assets.open(CONFIG_ASSET).use { it.readBytes().decodeToString() }
                val config = PiperVoiceConfig.fromOnnxJson(json)
                val modelFile = copyAssetOnce(context, MODEL_ASSET)
                OnnxPiperEngine(PiperOnnxModel(modelFile.absolutePath, threads), PiperFrontend(config, log = log), config.sampleRate)
            }

        /** Texto do MODEL_CARD da voz (créditos), ou `null` se faltar. */
        fun readModelCard(context: Context): String? =
            runCatching { context.assets.open(MODEL_CARD_ASSET).use { it.readBytes().decodeToString() } }.getOrNull()

        private fun copyAssetOnce(context: Context, name: String): File {
            val expected = context.assets.openFd(name).use { it.length } // asset sem compressão (noCompress)
            val dir = File(context.noBackupFilesDir, "voice").apply { mkdirs() }
            val target = File(dir, name)
            if (target.isFile && target.length() == expected) return target
            val part = File(dir, "$name.part")
            context.assets.open(name).use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } }
            if (part.length() != expected) {
                part.delete()
                throw IOException("cópia do modelo incompleta")
            }
            target.delete()
            if (!part.renameTo(target)) throw IOException("não consegui mover o modelo")
            return target
        }
    }
}
