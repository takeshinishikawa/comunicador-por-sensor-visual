package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.Pcm
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import java.io.File
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Exporta as frases-padrão sintetizadas (TK-059) para o teste cego de ouvintes, na pasta que a pessoa escolher pelo
 * seletor do sistema (SAF: nenhuma permissão). Só texto fixo sintetizado — nada do usuário, nada da câmera.
 * Para cada frase: voz embutida e, se houver, voz do sistema. Nomes cegos e embaralhados (`amostra_01.wav`…) e a chave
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
    suspend fun export(context: Context, treeUri: Uri, embedded: OnnxPiperEngine?, system: SystemTtsEngine?): Int {
        val collected = ArrayList<Sample>()
        for (phrase in STANDARD_PHRASES) {
            embedded?.let { collected += Sample(phrase, "embutida_piper_faber_medium", Pcm.WavPcm(it.synthesize(phrase), it.sampleRate), null) }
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
