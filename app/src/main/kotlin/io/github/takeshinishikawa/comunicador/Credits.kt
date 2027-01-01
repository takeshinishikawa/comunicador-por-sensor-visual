package io.github.takeshinishikawa.comunicador

import io.github.takeshinishikawa.comunicador.ui.screens.Credit
import java.io.IOException

/** Onde ficam, nos assets, a lista e os textos. A CI compara a lista com as dependências e com o APK (`scripts/check-licenses`). */
internal const val CREDITS_FOLDER = "creditos"
internal const val CREDITS_LIST = "componentes.txt"

/** Uma linha da lista; o formato está no começo do arquivo. O último campo é só da CI. */
internal class CreditLine(val name: String, val license: String, val texts: List<String>, val copyright: String, val use: String)

internal fun creditLines(list: String): List<CreditLine> =
    list.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val fields = line.split("|").map { it.trim() }
        if (fields.size != 6) throw IOException("linha com ${fields.size} campos")
        CreditLine(fields[0], fields[1], fields[2].split(" "), fields[3], fields[4].replace("\\n", "\n"))
    }

/** A lista com os textos inteiros. @param read lê um arquivo de [CREDITS_FOLDER]. @return vazia se algum não pôde ser lido. */
internal fun readCredits(read: (String) -> String): List<Credit> =
    try {
        val texts = mutableMapOf<String, String>()
        creditLines(read(CREDITS_LIST)).map { line ->
            Credit(line.name, line.license, line.copyright, line.use, line.texts.joinToString("\n\n") { name -> texts.getOrPut(name) { read(name) } })
        }
    } catch (e: IOException) {
        emptyList()
    }
