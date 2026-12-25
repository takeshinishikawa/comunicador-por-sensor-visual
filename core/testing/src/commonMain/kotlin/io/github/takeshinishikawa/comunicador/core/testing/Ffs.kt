package io.github.takeshinishikawa.comunicador.core.testing

import io.github.takeshinishikawa.comunicador.core.model.FaceFeatures
import io.github.takeshinishikawa.comunicador.core.model.QualityFlags

/**
 * Formato `.ffs` (*face feature series*, ADR-008): texto, **uma linha por quadro** de [FaceFeatures].
 * Só existe em `:core:testing` — nunca em código de produção nem no laboratório (nada do rosto em disco).
 *
 * ```
 * #ffs 2
 * #columns tsNanos,facePresent,irisLeftX,…,qualityFlags
 * # comentário livre opcional (ex.: parâmetros do gerador)
 * 1000000000,1,0.1,-0.05,…,16
 * ```
 * - Linha 1: `#ffs <versão>`; versão diferente de [VERSION] é rejeitada. A versão 2 acrescentou `faceX`/`faceY`.
 * - Linha 2: `#columns` + nomes separados por vírgula; ordem livre, mas exatamente o conjunto [COLUMNS].
 * - Demais linhas iniciadas por `#`: comentário. Linhas vazias são ignoradas.
 * - Valores: `Long`/`Int` decimais; `Boolean` como `1`/`0`; `Float` por [FfsNumber] (igual em toda plataforma).
 *
 * Erros de formato lançam [FfsFormatException] com o número da linha.
 */
object Ffs {
    const val VERSION: Int = 2

    private class Column(val name: String, val write: (FaceFeatures) -> String)

    private fun f(name: String, get: (FaceFeatures) -> Float) = Column(name) { FfsNumber.format(get(it)) }
    private fun b(name: String, get: (FaceFeatures) -> Boolean) = Column(name) { if (get(it)) "1" else "0" }

    private val columns: List<Column> = listOf(
        Column("tsNanos") { it.tsNanos.toString() },
        b("facePresent") { it.facePresent },
        f("irisLeftX") { it.irisLeftX }, f("irisLeftY") { it.irisLeftY },
        f("irisRightX") { it.irisRightX }, f("irisRightY") { it.irisRightY },
        f("openLeft") { it.openLeft }, f("openRight") { it.openRight },
        b("hasBlendshapes") { it.hasBlendshapes },
        f("eyeLookInLeft") { it.eyeLookInLeft }, f("eyeLookOutLeft") { it.eyeLookOutLeft },
        f("eyeLookUpLeft") { it.eyeLookUpLeft }, f("eyeLookDownLeft") { it.eyeLookDownLeft },
        f("eyeLookInRight") { it.eyeLookInRight }, f("eyeLookOutRight") { it.eyeLookOutRight },
        f("eyeLookUpRight") { it.eyeLookUpRight }, f("eyeLookDownRight") { it.eyeLookDownRight },
        f("eyeBlinkLeft") { it.eyeBlinkLeft }, f("eyeBlinkRight") { it.eyeBlinkRight },
        f("headYaw") { it.headYaw }, f("headPitch") { it.headPitch }, f("headRoll") { it.headRoll },
        f("headZ") { it.headZ },
        f("faceX") { it.faceX }, f("faceY") { it.faceY },
        f("irisDiameterPx") { it.irisDiameterPx }, f("faceLuma") { it.faceLuma },
        Column("qualityFlags") { it.qualityFlags.bits.toString() },
    )

    /** Nomes das colunas da versão atual, na ordem em que o escritor grava. */
    val COLUMNS: List<String> = columns.map { it.name }

    /** Grava o cabeçalho, os [comments] (uma linha cada, sem quebra) e os quadros em [out]. */
    fun write(frames: Sequence<FaceFeatures>, out: Appendable, comments: List<String> = emptyList()) {
        out.append("#ffs ").append(VERSION.toString()).append('\n')
        out.append("#columns ").append(COLUMNS.joinToString(",")).append('\n')
        comments.forEach {
            require('\n' !in it && '\r' !in it) { "comentário com quebra de linha" }
            out.append("# ").append(it).append('\n')
        }
        frames.forEach { frame ->
            columns.forEachIndexed { i, c ->
                if (i > 0) out.append(',')
                out.append(c.write(frame))
            }
            out.append('\n')
        }
    }

    fun writeToString(frames: Iterable<FaceFeatures>, comments: List<String> = emptyList()): String =
        StringBuilder().also { write(frames.asSequence(), it, comments) }.toString()

    /** Lê um `.ffs` inteiro. */
    fun read(text: String): List<FaceFeatures> = read(text.lineSequence()).toList()

    /** Lê linha a linha (preguiçoso); o cabeçalho é validado ao pedir o 1º quadro. */
    fun read(lines: Sequence<String>): Sequence<FaceFeatures> = sequence {
        var order: IntArray? = null // posição no arquivo de cada coluna canônica
        var headerLines = 0
        lines.forEachIndexed { index, raw ->
            val lineNo = index + 1
            val line = raw.trimEnd('\r')
            when {
                headerLines == 0 -> { checkVersion(line, lineNo); headerLines++ }
                headerLines == 1 -> { order = parseColumns(line, lineNo); headerLines++ }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> yield(parseFrame(line, order!!, lineNo))
            }
        }
        if (headerLines < 2) throw FfsFormatException("cabeçalho incompleto")
    }

    private fun checkVersion(line: String, lineNo: Int) {
        val version = line.removePrefix("#ffs ").takeIf { line.startsWith("#ffs ") }?.trim()?.toIntOrNull()
            ?: throw FfsFormatException("linha $lineNo: esperado '#ffs <versão>'")
        if (version != VERSION) throw FfsFormatException("versão .ffs $version não suportada (esperado $VERSION)")
    }

    private fun parseColumns(line: String, lineNo: Int): IntArray {
        if (!line.startsWith("#columns ")) throw FfsFormatException("linha $lineNo: esperado '#columns ...'")
        val names = line.removePrefix("#columns ").split(',').map { it.trim() }
        val unknown = names.filterNot { it in COLUMNS }
        val missing = COLUMNS.filterNot { it in names }
        if (unknown.isNotEmpty() || missing.isNotEmpty() || names.size != names.toSet().size) {
            throw FfsFormatException("linha $lineNo: colunas inválidas (desconhecidas=$unknown, faltando=$missing)")
        }
        return IntArray(COLUMNS.size) { names.indexOf(COLUMNS[it]) }
    }

    private fun parseFrame(line: String, order: IntArray, lineNo: Int): FaceFeatures {
        val fields = line.split(',')
        if (fields.size != COLUMNS.size) {
            throw FfsFormatException("linha $lineNo: ${fields.size} campos, esperado ${COLUMNS.size}")
        }
        try {
            var k = 0
            fun next(): String = fields[order[k++]]
            fun float(): Float = FfsNumber.parse(next())
            fun bool(): Boolean = when (next()) {
                "1" -> true
                "0" -> false
                else -> throw NumberFormatException("booleano inválido")
            }
            return FaceFeatures(
                tsNanos = next().toLong(), facePresent = bool(),
                irisLeftX = float(), irisLeftY = float(), irisRightX = float(), irisRightY = float(),
                openLeft = float(), openRight = float(),
                hasBlendshapes = bool(),
                eyeLookInLeft = float(), eyeLookOutLeft = float(), eyeLookUpLeft = float(), eyeLookDownLeft = float(),
                eyeLookInRight = float(), eyeLookOutRight = float(), eyeLookUpRight = float(), eyeLookDownRight = float(),
                eyeBlinkLeft = float(), eyeBlinkRight = float(),
                headYaw = float(), headPitch = float(), headRoll = float(), headZ = float(),
                faceX = float(), faceY = float(),
                irisDiameterPx = float(), faceLuma = float(),
                qualityFlags = QualityFlags(next().toInt()),
            )
        } catch (e: NumberFormatException) {
            throw FfsFormatException("linha $lineNo: valor inválido")
        }
    }
}

/** `.ffs` malformado ou de versão não suportada. */
class FfsFormatException(message: String) : IllegalArgumentException(message)
