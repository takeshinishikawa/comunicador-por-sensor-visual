package io.github.takeshinishikawa.comunicador.lab.f0

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.takeshinishikawa.comunicador.voice.OnnxPiperEngine
import io.github.takeshinishikawa.comunicador.voice.Pcm
import io.github.takeshinishikawa.comunicador.voice.SystemTtsEngine
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Exporta as frases-padrão sintetizadas (TK-059) para o teste cego de ouvintes, na pasta que a pessoa escolher pelo
 * seletor do sistema (SAF: nenhuma permissão). Só texto fixo sintetizado — nada do usuário, nada da câmera.
 * Para cada frase: voz embutida e, se houver, voz do sistema. Nomes cegos e embaralhados (`amostra_01.wav`…) e a chave
 * (arquivo → frase, motor) num CSV à parte, para não mostrar aos ouvintes.
 */
internal object WavExporter {
    const val KEY_FILE = "chave_NAO_MOSTRAR_AOS_OUVINTES.csv"

    private class Sample(val phrase: String, val engine: String, val wav: ByteArray)

    /** Devolve quantos WAV foram gravados. Lança `IOException`/`SecurityException` se a pasta não aceitar. */
    suspend fun export(context: Context, treeUri: Uri, embedded: OnnxPiperEngine?, system: SystemTtsEngine?): Int {
        val samples = ArrayList<Sample>()
        for (phrase in STANDARD_PHRASES) {
            embedded?.let { samples += Sample(phrase, "embutida_piper_faber_medium", Pcm.wav(it.synthesize(phrase), it.sampleRate)) }
            if (system != null) systemWav(context, system, phrase)?.let { samples += Sample(phrase, "sistema", it) }
        }
        samples.shuffle(Random(System.nanoTime()))
        return withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            fun write(name: String, mime: String, bytes: ByteArray) {
                val uri = DocumentsContract.createDocument(resolver, parent, mime, name)
                    ?: throw java.io.IOException("a pasta recusou $name")
                (resolver.openOutputStream(uri) ?: throw java.io.IOException("sem saída para $name")).use { it.write(bytes) }
            }
            val key = StringBuilder("arquivo;frase;motor\n")
            samples.forEachIndexed { i, s ->
                val name = "amostra_%02d.wav".format(i + 1)
                write(name, "audio/x-wav", s.wav)
                key.append(name).append(';').append(s.phrase).append(';').append(s.engine).append('\n')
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
