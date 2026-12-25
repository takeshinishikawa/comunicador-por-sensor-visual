package io.github.takeshinishikawa.comunicador.ui.designsystem

/** Menor letra que o app usa, em dp já com a fonte do sistema aplicada. */
const val TEXT_FLOOR_DP: Int = 13

/**
 * Tamanhos (sp) a tentar, do maior ao menor. A fonte aumentada do sistema vale sempre que couber; quando não cabe, a
 * letra diminui até [floorDp] **efetivos** em vez de cortar o texto.
 */
fun fitSizes(maxSp: Int, fontScale: Float, floorDp: Int = TEXT_FLOOR_DP): List<Float> {
    val floorSp = floorDp / fontScale
    if (maxSp <= floorSp) return listOf(maxSp.toFloat())
    return generateSequence(maxSp.toFloat()) { it - 2f }.takeWhile { it > floorSp }.toList() + floorSp
}

/** @property fits `false` = não coube nem no menor tamanho: quem desenha deixa rolar, nunca corta. */
data class GridFit(val columns: Int, val sizeSp: Float, val fits: Boolean)

/**
 * Maior letra, igual para todos, e o número de colunas em que todos os [labels] cabem em [width] × [height] px.
 *
 * @param minCell menor lado de cada célula (alvo de toque).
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
    measure: (label: String, sizeSp: Float, width: Int) -> Int?,
): GridFit {
    val maxColumns = minOf(labels.size, MAX_COLUMNS)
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

private const val MAX_COLUMNS = 4
