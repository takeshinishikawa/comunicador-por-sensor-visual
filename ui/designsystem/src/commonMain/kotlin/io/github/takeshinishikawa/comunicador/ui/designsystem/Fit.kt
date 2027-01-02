package io.github.takeshinishikawa.comunicador.ui.designsystem

/** Menor letra que o app usa, em dp já com a fonte do sistema aplicada. */
const val TEXT_FLOOR_DP: Int = 13

/**
 * Tamanhos (sp) a tentar, do maior ao menor. A fonte aumentada do sistema vale sempre que couber; quando não cabe, a
 * letra diminui de [stepSp] em [stepSp] até [floorDp] **efetivos** em vez de cortar o texto.
 */
fun fitSizes(maxSp: Int, fontScale: Float, floorDp: Int = TEXT_FLOOR_DP, stepSp: Int = 2): List<Float> {
    val floorSp = floorDp / fontScale
    if (maxSp <= floorSp) return listOf(maxSp.toFloat())
    return generateSequence(maxSp.toFloat()) { it - stepSp }.takeWhile { it > floorSp }.toList() + floorSp
}

/** @property fits `false` = não coube nem no menor tamanho: quem desenha deixa rolar, nunca corta. */
data class GridFit(val columns: Int, val sizeSp: Float, val fits: Boolean)

/**
 * Maior letra, igual para todos, e o número de colunas em que todos os [labels] cabem em [width] × [height] px.
 *
 * @param minCell menor lado de cada célula (alvo de toque).
 * @param columns máximo de colunas.
 * @param measure altura do texto em px nesse tamanho e largura, ou `null` se alguma palavra teria de ser partida.
 */
fun fitGrid(
    labels: List<String>,
    width: Int,
    height: Int,
    gap: Int,
    padding: Int,
    minCell: Int,
    sizes: List<Float>,
    columns: Int = MAX_COLUMNS,
    measure: (label: String, sizeSp: Float, width: Int) -> Int?,
): GridFit {
    val maxColumns = minOf(labels.size, columns)
    for (size in sizes) {
        for (columns in 1..maxColumns) {
            val rows = (labels.size + columns - 1) / columns
            val cellWidth = (width - gap * (columns - 1)) / columns
            val cellHeight = (height - gap * (rows - 1)) / rows
            if (cellWidth < minCell || cellHeight < minCell) continue
            val fits = labels.all { label ->
                val text = measure(label, size, cellWidth - 2 * padding)
                text != null && text + 2 * padding <= cellHeight
            }
            if (fits) return GridFit(columns, size, fits = true)
        }
    }
    return GridFit(1, sizes.last(), fits = false)
}

/**
 * [text] com as palavras de mais de [longest] letras partidas com hífen e quebra de linha, de preferência entre vogal e
 * consoante, onde quase toda sílaba do português acaba. Só para a palavra sugerida que não cabe inteira num lado estreito.
 */
fun breakLongWords(text: String, longest: Int): String = text.split(' ').joinToString(" ") { word ->
    buildString {
        var rest = word
        while (rest.length > longest) {
            val at = (longest - 1 downTo longest / 2).firstOrNull { rest[it - 1].isVowel() && !rest[it].isVowel() } ?: (longest - 1)
            append(rest, 0, at).append("-\n")
            rest = rest.substring(at)
        }
        append(rest)
    }
}

private fun Char.isVowel() = lowercaseChar() in "aeiouáâãàéêíóôõú"

/** O fim de [text] que [fits], por palavras inteiras, com "…" na frente se algo ficou de fora. Nem a última cabe: o fim dela. */
fun tailThatFits(text: String, fits: (String) -> Boolean): String {
    if (fits(text)) return text
    var start = text.length
    while (start > 0) {
        val previous = text.lastIndexOf(' ', start - 2) + 1
        if (!fits(CUT + text.substring(previous))) break
        start = previous
    }
    if (start < text.length) return CUT + text.substring(start)
    val last = text.substring(text.trimEnd().lastIndexOf(' ') + 1)
    return (1 until last.length).firstNotNullOfOrNull { cut -> (CUT + last.substring(cut)).takeIf(fits) } ?: CUT
}

private const val CUT = "…"
internal const val MAX_COLUMNS = 4

/** Pedaço de palavra partida que cabe num lado estreito do teclado. */
internal const val LONGEST_PIECE = 11
