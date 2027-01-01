package io.github.takeshinishikawa.comunicador

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.os.ParcelFileDescriptor.AutoCloseOutputStream
import androidx.activity.result.contract.ActivityResultContracts
import io.github.takeshinishikawa.comunicador.wiring.CopyFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Os arquivos da tela do Android, que outro app serve. Sem permissão: quem cuida escolheu cada um. */
class AndroidCopyFiles(private val resolver: ContentResolver) : CopyFiles {
    override suspend fun read(place: String, limit: Int): ByteArray = withContext(Dispatchers.IO) {
        AutoCloseInputStream(open(place, "r")).use { input ->
            val all = ByteArrayOutputStream()
            val piece = ByteArray(8 * 1024)
            while (all.size() < limit) {
                ensureActive() // um arquivo que pinga sem fim para quando quem pediu desiste
                val count = input.read(piece, 0, minOf(piece.size, limit - all.size()))
                if (count < 0) break
                all.write(piece, 0, count)
            }
            all.toByteArray()
        }
    }

    /** `t`: sem ele, gravar sobre um arquivo maior deixaria o fim do antigo. */
    override suspend fun write(place: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        AutoCloseOutputStream(open(place, "wt")).use { it.write(bytes) }
    }

    private fun open(place: String, mode: String) = resolver.openFileDescriptor(Uri.parse(place), mode) ?: throw IOException()
}

/** Onde salvar, só no próprio celular: o arquivo só sai dele se quem cuida o enviar. Tipo genérico: com `text/plain` o Android poria `.txt` no nome. */
class SaveCopyFile : ActivityResultContracts.CreateDocument("application/octet-stream") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

/** Qualquer arquivo: o Android não conhece a extensão `.comunicador`, e quem confere é o app, ao ler. */
class OpenCopyFile : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addCategory(Intent.CATEGORY_OPENABLE)
}
