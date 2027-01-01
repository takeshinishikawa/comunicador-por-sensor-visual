package io.github.takeshinishikawa.comunicador.safety

import android.content.Context
import java.io.File

/** A [FailureHistory] do app, num arquivo da pasta privada que o Android nunca copia. Uma vez por processo. */
fun openFailureHistory(context: Context): FailureHistory =
    FailureHistory(PrivateFailureFile(File(context.noBackupFilesDir, "falhas")), System::currentTimeMillis)

/** Troca o arquivo de uma vez, para a queda no meio não deixar meio texto. Sem esperar o disco: só a falta de energia perderia a última. */
internal class PrivateFailureFile(private val file: File) : FailureFile {
    override fun read(): String? = if (file.exists()) file.readText() else null

    override fun write(text: String) {
        val next = File(file.path + ".novo")
        next.writeText(text)
        next.renameTo(file)
    }
}
