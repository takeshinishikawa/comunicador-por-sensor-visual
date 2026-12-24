package io.github.takeshinishikawa.comunicador.voice

import android.content.Context
import io.github.takeshinishikawa.comunicador.core.model.EventCode
import io.github.takeshinishikawa.comunicador.core.port.SafeLog
import io.github.takeshinishikawa.comunicador.core.port.SpeechResult
import io.github.takeshinishikawa.comunicador.g2p.PiperVoiceConfig
import java.io.File
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Motor A do spike (TK-049): voz Piper medium pt_BR ([voice]: faber fp32 ou faber/cadu/jeff int8, ver
 * [EmbeddedVoices]) num runner próprio sobre ONNX Runtime. Sem espeak-ng: os IDs vêm do G2P de `:g2p` com o
 * `phoneme_id_map` real do `.onnx.json` empacotado da voz.
 *
 * Uma thread de síntese própria (fora da principal); sessão criada uma vez em [load]. Fala frase a frase: sintetiza
 * a 1ª frase inteira, começa a tocar e sintetiza as próximas enquanto toca, com um escritor de áudio à parte
 * (produtor/consumidor; pausa de 0,2 s entre frases, como o Piper). Nenhuma exceção escapa de [speak] (vira `Failed`
 * ou `Stopped`); [stop] vale também durante a conversão em fonemas. [lastStats] traz 1ª amostra, síntese, áudio e RTF da última fala. Chame [close] no fim.
 */
class OnnxPiperEngine private constructor(
    private val model: PiperOnnxModel,
    private val frontend: PiperFrontend,
    val sampleRate: Int,
    /** Voz carregada. */
    val voice: EmbeddedVoice,
) : SpeechEngine, AutoCloseable {
    override val kind: EngineKind = EngineKind.EMBEDDED

    val threads: Int get() = model.threads

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-synth") }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile private var player: PcmPlayer? = null
    private val stopEpoch = AtomicLong(0)

    @Volatile var lastStats: SynthesisStats? = null
        private set

    /**
     * Velocidade das próximas falas de [speak] (1 = a da voz; o teste guiado usa ~1,3 para a guia). Divide o
     * `length_scale` (ver [PiperFrontend.sentences]). [synthesize] (exportar WAV) fica sempre em 1, para o teste cego
     * comparar as vozes como publicadas.
     */
    @Volatile var speechRate: Float = 1f
        set(value) {
            require(value in PiperFrontend.MIN_RATE..PiperFrontend.MAX_RATE) { "velocidade fora da faixa" }
            field = value
        }

    /** Fonemas do texto (para o painel do lab; nunca registrar). */
    fun phonemize(text: String): String = frontend.phonemize(text)

    override suspend fun speak(text: String, onFirstAudio: () -> Unit): SpeechResult {
        // Capturado antes de trocar de thread: um stop() que chegue durante a conversão em fonemas (antes de existir
        // o PcmPlayer) ainda para esta fala.
        val epoch = stopEpoch.get()
        return withContext(dispatcher) { speakOnSynthThread(text, epoch, onFirstAudio) }
    }

    /**
     * Produtor/consumidor: esta thread (síntese) gera frase a frase e põe o PCM numa fila; um escritor em
     * `Dispatchers.IO` tira da fila e escreve na `AudioTrack` (escrita bloqueante, buffer curto de ~200 ms para a 1ª
     * amostra sair cedo). Assim a frase seguinte é sintetizada **enquanto** a anterior toca, e não só quando faltam
     * 200 ms dela: sem buraco entre frases quando a síntese de uma frase é mais rápida que a fala da anterior (RTF < 1).
     */
    private suspend fun speakOnSynthThread(text: String, epoch: Long, onFirstAudio: () -> Unit): SpeechResult = coroutineScope {
        val start = System.nanoTime()
        val p = PcmPlayer(sampleRate)
        player = p
        if (stopEpoch.get() != epoch) p.stop()
        val firstAudioAt = AtomicLong(0)
        val signal = {
            if (firstAudioAt.compareAndSet(0, System.nanoTime())) onFirstAudio()
        }
        val queue = Channel<ShortArray>(Channel.UNLIMITED)
        var writer: Deferred<Boolean>? = null
        try {
            val sentences = frontend.sentences(text, speechRate)
            if (p.stopped) return@coroutineScope SpeechResult.Stopped
            if (sentences.isEmpty()) return@coroutineScope SpeechResult.Completed(0, 0)
            if (!p.open()) return@coroutineScope SpeechResult.Failed(EventCode.SPEECH_FAILED)
            val w = async(Dispatchers.IO) { writeAll(p, queue, signal) }
            writer = w
            var synthNanos = 0L
            var firstSentenceNanos = 0L
            var samples = 0L
            var unknown = 0
            for ((i, s) in sentences.withIndex()) {
                if (p.stopped || w.isCompleted) break
                val t0 = System.nanoTime()
                val audio = model.run(s)
                val dt = System.nanoTime() - t0
                if (i == 0) firstSentenceNanos = dt
                synthNanos += dt
                samples += audio.size
                unknown += s.unknownSymbols
                queue.trySend(Pcm.floatToPcm16(audio))
            }
            queue.close()
            val played = w.await()
            if (p.stopped) return@coroutineScope SpeechResult.Stopped
            if (!played) return@coroutineScope SpeechResult.Failed(EventCode.SPEECH_FAILED)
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
            SpeechResult.Completed((first - start) / NANOS_PER_MILLI, (end - start) / NANOS_PER_MILLI)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // OrtException (inclui a interrupção por stop()), sessão já fechada (IllegalStateException), erro de
            // AudioTrack ou do G2P: nunca escapa; a cadeia passa ao próximo motor.
            if (p.stopped) SpeechResult.Stopped else SpeechResult.Failed(EventCode.SPEECH_FAILED)
        } finally {
            queue.close()
            writer?.let { w ->
                if (w.isActive) {
                    p.stop() // destrava a escrita bloqueante
                    withContext(NonCancellable) { w.cancelAndJoin() }
                }
            }
            p.release()
            player = null
        }
    }

    // Consumidor: escreve cada frase (com 0,2 s de silêncio entre elas) e espera tocar tudo. false = parada ou erro.
    private suspend fun writeAll(p: PcmPlayer, queue: Channel<ShortArray>, signal: () -> Unit): Boolean = try {
        var first = true
        var ok = true
        for (pcm in queue) {
            if (!first && !p.writeSilence(sampleRate * SENTENCE_SILENCE_MS / 1000, signal)) { ok = false; break }
            first = false
            if (!p.write(pcm, signal)) { ok = false; break }
        }
        ok && p.drain()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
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
        stopEpoch.incrementAndGet()
        player?.stop()
        model.terminate()
    }

    override fun close() {
        stop()
        executor.execute { model.close() }
        executor.shutdown()
    }

    companion object {

        private const val SENTENCE_SILENCE_MS = 200
        private const val NANOS_PER_MILLI = 1_000_000L

        /**
         * Lê o `.onnx.json` e cria a sessão **direto do APK**: o `.onnx` é asset sem compressão (`noCompress`), então
         * é mapeado em memória (`openFd` + `FileChannel.map`, só leitura) e entregue ao ONNX Runtime como
         * `ByteBuffer` — sem cópia de 19–63 MB para o armazenamento do app e sem cópia a validar (a integridade é a da
         * assinatura do APK). Apaga a cópia deixada por versões anteriores do lab. Fora da thread principal. Lança
         * `IOException` (asset faltando ou comprimido), `OrtException` ou `IllegalArgumentException` se o modelo não
         * abrir (a cadeia segue sem o motor embutido). Cancelada no meio, fecha a sessão já criada (sem vazamento).
         */
        suspend fun load(
            context: Context,
            threads: Int = 2,
            log: SafeLog? = null,
            voice: EmbeddedVoice = EmbeddedVoices.DEFAULT,
        ): OnnxPiperEngine {
            // withContext descarta o resultado se o chamador for cancelado durante a carga: a sessão criada fica aqui
            // e é fechada no finally, a menos que seja entregue.
            var created: OnnxPiperEngine? = null
            try {
                withContext(Dispatchers.IO) {
                    File(context.noBackupFilesDir, LEGACY_COPY_DIR).deleteRecursively()
                    val json = context.assets.open(voice.configAsset).use { it.readBytes().decodeToString() }
                    val config = PiperVoiceConfig.fromOnnxJson(json)
                    val model = PiperOnnxModel(mapAsset(context, voice.modelAsset), threads)
                    created = OnnxPiperEngine(model, PiperFrontend(config, log = log), config.sampleRate, voice)
                }
                currentCoroutineContext().ensureActive()
                val engine = checkNotNull(created)
                created = null
                return engine
            } finally {
                created?.close()
            }
        }

        /** Texto do MODEL_CARD da [voice] (créditos), ou `null` se faltar. */
        fun readModelCard(context: Context, voice: EmbeddedVoice = EmbeddedVoices.DEFAULT): String? =
            runCatching { context.assets.open(voice.modelCardAsset).use { it.readBytes().decodeToString() } }.getOrNull()

        // Mapeamento só leitura do trecho do APK que contém o asset (precisa estar sem compressão; senão openFd lança
        // FileNotFoundException). O mapeamento continua válido depois de fechar o descritor.
        private fun mapAsset(context: Context, name: String): MappedByteBuffer =
            context.assets.openFd(name).use { afd ->
                FileInputStream(afd.fileDescriptor).channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
                }
            }

        /** Pasta da cópia do `.onnx` feita por versões anteriores (apagada em [load]). */
        private const val LEGACY_COPY_DIR = "voice"
    }
}
