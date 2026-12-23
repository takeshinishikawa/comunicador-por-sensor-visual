package io.github.takeshinishikawa.comunicador.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext

/**
 * Saída PCM 16-bit mono em `AudioTrack` no modo **stream**, uma instância por fala (cabeça de reprodução começa em 0).
 *
 * **1ª amostra audível:** depois da 1ª escrita, um vigia consulta `playbackHeadPosition` a cada [POLL_MILLIS] ms e
 * chama `onFirstAudio` quando a cabeça sai de 0 (o mixer consumiu a 1ª amostra). A latência de saída do aparelho
 * (dezenas de ms) vem depois disso e não entra na medida.
 *
 * **Threads:** [write]/[drain] numa única thread escritora — o consumidor do motor, separado da síntese (escrita
 * bloqueante, em pedaços de ~100 ms, buffer de ~200 ms para a 1ª amostra sair cedo); [stop] de qualquer thread (pausa
 * e descarta o que falta: a escrita bloqueada retorna). [release] sempre no fim da fala, depois que o escritor terminou.
 *
 * **Por que buffer curto + produtor/consumidor, e não buffer de 2–5 s:** no modo stream a reprodução só começa com o
 * buffer cheio o bastante (limiar de início = tamanho do buffer; `setStartThresholdInFrames` só existe da API 31 em
 * diante e o minSdk é 26), então um buffer grande atrasaria a 1ª sílaba de frases curtas. O motor mantém o buffer
 * curto e escreve de outra thread: a síntese da próxima frase não espera a escrita da anterior.
 */
internal class PcmPlayer(private val sampleRate: Int) {
    private val lock = Any()
    private var track: AudioTrack? = null
    private var watcher: Job? = null
    private var framesWritten = 0L

    @Volatile var stopped: Boolean = false
        private set

    /** Cria e inicia a faixa. `false` se o aparelho recusar (ex.: áudio ocupado). */
    fun open(): Boolean = synchronized(lock) {
        try {
            val minBytes = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBytes <= 0) return false
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBytes, sampleRate / 5 * BYTES_PER_FRAME)) // ≥ 200 ms
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                t.release()
                return false
            }
            t.play()
            track = t
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    /**
     * Escreve [pcm] (bloqueia enquanto o buffer estiver cheio). Na 1ª escrita liga o vigia da 1ª amostra.
     * Devolve `false` se a fala foi parada.
     */
    suspend fun write(pcm: ShortArray, onFirstAudio: () -> Unit): Boolean {
        val t = synchronized(lock) { track } ?: return false
        if (watcher == null) watcher = startWatcher(t, onFirstAudio)
        var offset = 0
        val chunk = sampleRate / 10 // ~100 ms
        while (offset < pcm.size) {
            currentCoroutineContext().ensureActive()
            if (stopped) return false
            val n = minOf(chunk, pcm.size - offset)
            val written = t.write(pcm, offset, n, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) return false // erro, ou escrita bloqueada interrompida por stop()
            offset += written
            framesWritten += written
        }
        return !stopped
    }

    /** Escreve [frames] amostras de silêncio (pausa entre frases). */
    suspend fun writeSilence(frames: Int, onFirstAudio: () -> Unit): Boolean = write(ShortArray(frames), onFirstAudio)

    /**
     * Espera tocar tudo o que foi escrito (ou a parada). `false` se parada. Empurra um buffer de silêncio depois do
     * áudio: no modo stream o mixer só consome com o buffer cheio o bastante, e sem isso a cauda curta poderia ficar
     * presa; o silêncio que sobrar é descartado em [release].
     */
    suspend fun drain(): Boolean {
        val t = synchronized(lock) { track } ?: return false
        val target = framesWritten
        val padding = ShortArray(maxOf(t.bufferSizeInFrames, sampleRate / 10))
        if (!write(padding) {}) return false
        val limitMillis = Pcm.durationMillis(target, sampleRate) + DRAIN_SLACK_MILLIS
        var waited = 0L
        while (!stopped && waited < limitMillis) {
            currentCoroutineContext().ensureActive()
            val head = synchronized(lock) { if (track != null) headOf(t) else -1L }
            if (head < 0 || head >= target) break
            delay(POLL_MILLIS)
            waited += POLL_MILLIS
        }
        return !stopped
    }

    /** Para já (qualquer thread). */
    fun stop() {
        stopped = true
        synchronized(lock) {
            track?.let {
                try {
                    it.pause()
                    it.flush()
                } catch (_: IllegalStateException) {
                    // Faixa já parada/liberada: nada a fazer.
                }
            }
        }
    }

    fun release() {
        watcher?.cancel()
        synchronized(lock) {
            track?.let {
                try {
                    it.stop()
                } catch (_: IllegalStateException) {
                    // Nunca iniciada: só liberar.
                }
                it.release()
            }
            track = null
        }
    }

    private fun startWatcher(t: AudioTrack, onFirstAudio: () -> Unit): Job =
        CoroutineScope(Dispatchers.Default).launch {
            while (isActive && !stopped) {
                val head = synchronized(lock) { if (track === t) headOf(t) else -1L }
                if (head < 0) return@launch
                if (head > 0) {
                    onFirstAudio()
                    return@launch
                }
                delay(POLL_MILLIS)
            }
        }

    // playbackHeadPosition é um int sem sinal de 32 bits (frames).
    private fun headOf(t: AudioTrack): Long = t.playbackHeadPosition.toLong() and 0xFFFF_FFFFL

    private companion object {
        const val BYTES_PER_FRAME = 2
        const val POLL_MILLIS = 2L
        const val DRAIN_SLACK_MILLIS = 1_000L
    }
}
