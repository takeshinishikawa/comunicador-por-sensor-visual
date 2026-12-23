package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.takeshinishikawa.comunicador.voice.EmbeddedVoice
import io.github.takeshinishikawa.comunicador.voice.EmbeddedVoices
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.Pcm
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import java.io.File
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Exporta as frases-padrão sintetizadas (TK-059) para o teste cego de ouvintes, na pasta que a pessoa escolher pelo
 * seletor do sistema (SAF: nenhuma permissão). Só texto fixo sintetizado — nada do usuário, nada da câmera.
 * Para cada frase: cada voz embutida de [EmbeddedVoices.ALL] (faber fp32 e int8, cadu e jeff int8 — fp32 × int8 e
 * voz × voz no mesmo teste cego) e, se houver, a voz do sistema (só offline). As vozes embutidas são carregadas uma de
 * cada vez (a já carregada na tela é reaproveitada) e fechadas em seguida. Nomes cegos e embaralhados (`amostra_01.wav`…) e a chave
 * (arquivo → frase, motor) num CSV à parte, para não mostrar aos ouvintes.
 *
 * **Volume igualado:** todas as amostras saem com o mesmo RMS dos trechos com fala (`Pcm.equalizeRms`: alvo -20 dBFS,
 * ou menos se alguma amostra saturaria), senão a voz mais alta tende a ser escolhida. A chave registra o RMS final
 * (dBFS). WAV do sistema em formato que não seja PCM 16-bit mono sai como veio e é marcado `nao_igualado` na chave.
 */
internal object WavExporter {
    const val KEY_FILE = "chave_NAO_MOSTRAR_AOS_OUVINTES.csv"

    private class Sample(val phrase: String, val engine: String, val pcm: Pcm.WavPcm?, val raw: ByteArray?)

    /** Devolve quantos WAV foram gravados. Lança `IOException`/`SecurityException` se a pasta não aceitar. */
    suspend fun export(
        context: Context,
        treeUri: Uri,
        loaded: OnnxPiperEngine?,
        voices: List<EmbeddedVoice>,
        system: SystemTtsEngine?,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int {
        val collected = ArrayList<Sample>()
        voices.forEachIndexed { i, voice ->
            onProgress(i + 1, voices.size + 1)
            val engine = loaded?.takeIf { it.voice == voice } ?: try {
                OnnxPiperEngine.load(context.applicationContext, EXPORT_THREADS, voice = voice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            try {
                // Voz que não carrega (asset faltando) fica fora; a chave mostra só o que foi exportado.
                if (engine != null) for (phrase in STANDARD_PHRASES) {
                    collected += Sample(phrase, "embutida_piper_${voice.id}", Pcm.WavPcm(engine.synthesize(phrase), engine.sampleRate), null)
                }
            } finally {
                if (engine != null && engine !== loaded) engine.close()
            }
        }
        onProgress(voices.size + 1, voices.size + 1)
        for (phrase in STANDARD_PHRASES) {
            if (system != null) systemWav(context, system, phrase)?.let { bytes ->
                val parsed = Pcm.parseWav(bytes)
                collected += Sample(phrase, "sistema", parsed, if (parsed == null) bytes else null)
            }
        }
        val equalizable = collected.filter { it.pcm != null }
        val equalized = withContext(Dispatchers.Default) { Pcm.equalizeRms(equalizable.map { it.pcm!! }) }
        val samples = collected.map { s ->
            val i = equalizable.indexOf(s)
            if (i >= 0) Sample(s.phrase, s.engine, equalized[i], null) else s
        }.toMutableList()
        samples.shuffle(Random(System.nanoTime()))
        return withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            fun write(name: String, mime: String, bytes: ByteArray) {
                val uri = DocumentsContract.createDocument(resolver, parent, mime, name)
                    ?: throw java.io.IOException("a pasta recusou $name")
                (resolver.openOutputStream(uri) ?: throw java.io.IOException("sem saída para $name")).use { it.write(bytes) }
            }
            val key = StringBuilder("arquivo;frase;motor;rms_dbfs\n")
            samples.forEachIndexed { i, s ->
                val name = "amostra_%02d.wav".format(i + 1)
                val pcm = s.pcm
                write(name, "audio/x-wav", if (pcm != null) Pcm.wav(pcm.pcm, pcm.sampleRate) else s.raw!!)
                val level = if (pcm != null) {
                    "%.1f".format(Locale.ROOT, Pcm.dbfs(Pcm.activeRms(pcm.pcm, pcm.sampleRate)))
                } else {
                    "nao_igualado"
                }
                key.append(name).append(';').append(s.phrase).append(';').append(s.engine).append(';').append(level).append('\n')
            }
            write(KEY_FILE, "text/csv", key.toString().toByteArray(Charsets.UTF_8))
            samples.size
        }
    }

    private const val EXPORT_THREADS = 2

    // O TTS do sistema só sintetiza para arquivo: temporário no cache do app, lido e apagado logo em seguida.
    private suspend fun systemWav(context: Context, system: SystemTtsEngine, phrase: String): ByteArray? {
        val tmp = File(context.cacheDir, "tts_export.wav")
        return try {
            if (system.synthesizeToFile(phrase, tmp)) withContext(Dispatchers.IO) { tmp.readBytes() } else null
        } finally {
            tmp.delete()
        }
    }
}
