package io.github.takeshinishikawa.comunicador.lab.recording

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Pasta das gravações do Teste do olhar. Um arquivo só aparece em [list] inteiro: é escrito com nome provisório e renomeado no fim;
 * falhou, o provisório é apagado (e o que um app morto deixou some ao criar o [RecordingStore]). **Um por processo:** [deleteAll] vale
 * também para o que ainda está sendo escrito, em qualquer thread, mesmo que [save] nem tenha começado (ver [ticket]).
 */
internal class RecordingStore(private val dir: File) {
    private val lock = Any()
    private var erasures = 0

    init {
        dir.listFiles()?.filter { it.name.endsWith(PARTIAL) }?.forEach { it.delete() }
    }

    /** Pegue quando a gravação passa a existir e entregue a [save]: apagar tudo depois disto a descarta. */
    fun ticket(): Int = synchronized(lock) { erasures }

    /** Escreve [name] com [write]. `null` = apagaram as gravações no meio; nada ficou. Falha lança, também sem deixar resto. */
    fun save(ticket: Int, name: String, write: (OutputStream) -> Unit): File? {
        val target = File(dir, name)
        val partial = File(dir, name + PARTIAL)
        val out = synchronized(lock) {
            if (ticket != erasures) return null
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("não consegui criar a pasta")
            FileOutputStream(partial)
        }
        try {
            out.use {
                val buffered = BufferedOutputStream(it, BUFFER)
                write(buffered)
                buffered.flush()
                it.fd.sync()
            }
            return synchronized(lock) {
                when {
                    ticket != erasures -> null
                    partial.renameTo(target) -> target
                    else -> throw IOException("não consegui renomear o arquivo")
                }
            }
        } finally {
            partial.delete() // já renomeado: não existe mais
        }
    }

    /** Gravações inteiras, da mais nova para a mais velha. */
    fun list(): List<File> = dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(PARTIAL) }.sortedByDescending { it.name }

    /** `false` = o arquivo continua lá. */
    fun delete(file: File): Boolean = file.delete() || !file.exists()

    /** Apaga a pasta inteira; `false` = sobrou algo. */
    fun deleteAll(): Boolean = synchronized(lock) {
        erasures++
        dir.deleteRecursively()
        !dir.exists()
    }

    private companion object {
        const val PARTIAL = ".parcial"
        const val BUFFER = 64 * 1024
    }
}
