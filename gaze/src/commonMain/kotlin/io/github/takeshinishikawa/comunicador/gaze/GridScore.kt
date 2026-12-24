package io.github.takeshinishikawa.comunicador.gaze

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/** Grade de células iguais que cobre a área medida (padrão 3 colunas × 4 linhas; célula = `linha × colunas + coluna`). */
data class GridCells(val columns: Int = 3, val rows: Int = 4) {
    init {
        require(columns >= 1 && rows >= 1) { "grade vazia" }
    }

    val count: Int get() = columns * rows

    /** Centro da célula [cell], em frações da área. */
    fun target(cell: Int): GridTarget = GridTarget((cell % columns + 0.5f) / columns, (rowOf(cell) + 0.5f) / rows)

    fun rowOf(cell: Int): Int = cell / columns

    /**
     * Célula de um ponto em frações da área, ou −1. Estimativa um pouco fora da área vale para a célula da borda, até
     * [EDGE_TOLERANCE] célula além (como faria a seleção no produto); mais longe que isso não acerta nada.
     */
    fun cellAt(xFrac: Float, yFrac: Float): Int {
        val c = indexOnAxis(xFrac, columns)
        val r = indexOnAxis(yFrac, rows)
        return if (c < 0 || r < 0) -1 else r * columns + c
    }

    private fun indexOnAxis(frac: Float, n: Int): Int {
        val p = frac * n
        if (!(p >= -EDGE_TOLERANCE && p <= n + EDGE_TOLERANCE)) return -1 // NaN também cai aqui
        return floor(p).toInt().coerceIn(0, n - 1)
    }

    /** [repeats] passadas por todas as células em ordem aleatória, sem a mesma célula duas vezes seguidas. */
    fun shuffled(repeats: Int, random: Random): List<Int> {
        val out = ArrayList<Int>(count * repeats)
        repeat(repeats) {
            val block = (0 until count).shuffled(random).toMutableList()
            if (block.size > 1 && out.isNotEmpty() && block.first() == out.last()) block.add(block.removeAt(0))
            out += block
        }
        return out
    }

    companion object {
        const val EDGE_TOLERANCE: Float = 0.5f
    }
}

/** Uma linha da grade: [meanErrorCm] sobre os alvos medidos (`NaN` sem nenhum). */
data class GridRowScore(val row: Int, val planned: Int, val measured: Int, val hits: Int, val meanErrorCm: Float)

/**
 * Acerto de um modelo sobre uma sequência de alvos: por alvo, a posição prevista para a **mediana** dos sinais contra o
 * centro da célula. Alvo não medido (pulado, não rodado ou sem sinal da variante) conta como **não acerto** em
 * [hitRate]. Só agregados.
 */
data class GridScore(
    val planned: Int,
    val measured: Int,
    val hits: Int,
    val rows: List<GridRowScore>,
    val meanErrorCm: Float,
    val maxErrorCm: Float,
    /** Viés (média de previsto − alvo): > 0 = para a direita / para baixo. Mostra a deriva. */
    val biasXCm: Float,
    val biasYCm: Float,
    /**
     * Fração dos **quadros** aceitos cuja previsão, sem filtro, caiu na célula certa. A mediana esconde o tremor; quem
     * escolhe por permanência vive com ele. `NaN` se não medido.
     */
    val framesInCell: Float = Float.NaN,
) {
    val hitRate: Float get() = if (planned == 0) Float.NaN else hits.toFloat() / planned

    /** Erro médio (cm) das [n] primeiras linhas, sobre os alvos medidos nelas. */
    fun topRowsErrorCm(n: Int): Float {
        val top = rows.filter { it.row < n && it.measured > 0 }
        val m = top.sumOf { it.measured }
        return if (m == 0) Float.NaN else (top.sumOf { it.meanErrorCm.toDouble() * it.measured } / m).toFloat()
    }

    companion object {
        /** [plannedCells] = células de todos os alvos previstos (inclusive os não medidos), na ordem do teste. */
        fun of(
            model: CalibrationModel,
            samples: List<GridPointSample>,
            plannedCells: List<Int>,
            cells: GridCells,
            framesInCell: Float = Float.NaN,
        ): GridScore {
            val planned = IntArray(cells.rows)
            for (c in plannedCells) planned[cells.rowOf(c)]++
            val measured = IntArray(cells.rows)
            val hits = IntArray(cells.rows)
            val errors = DoubleArray(cells.rows)
            var max = 0.0
            var sumX = 0.0
            var sumY = 0.0
            for (s in samples) {
                val p = model.predict(s) ?: continue
                val cell = cells.cellAt(s.target.xFrac, s.target.yFrac)
                val row = cells.rowOf(cell)
                val dx = (p.xCm - model.screen.xCm(s.target.xFrac)).toDouble()
                val dy = (p.yCm - model.screen.yCm(s.target.yFrac)).toDouble()
                val e = sqrt(dx * dx + dy * dy)
                measured[row]++
                errors[row] += e
                if (e > max) max = e
                sumX += dx
                sumY += dy
                if (cells.cellAt(p.xCm / model.screen.widthCm, p.yCm / model.screen.heightCm) == cell) hits[row]++
            }
            val n = measured.sum()
            return GridScore(
                planned = plannedCells.size,
                measured = n,
                hits = hits.sum(),
                rows = (0 until cells.rows).map { r ->
                    GridRowScore(r, planned[r], measured[r], hits[r], ratio(errors[r], measured[r]))
                },
                meanErrorCm = ratio(errors.sum(), n),
                maxErrorCm = if (n == 0) Float.NaN else max.toFloat(),
                biasXCm = ratio(sumX, n),
                biasYCm = ratio(sumY, n),
                framesInCell = framesInCell,
            )
        }

        private fun ratio(sum: Double, n: Int): Float = if (n == 0) Float.NaN else (sum / n).toFloat()
    }
}

/**
 * Critérios da F0 para a grade (spec, tabela de seguir/parar; TK-064): acerto ≥ [minHitRate]; erro médio ≤
 * [maxTopRowsErrorCm] nas [topRows] primeiras linhas; e, para a deriva, critério **absoluto** herdado da TK-063 — erro
 * médio depois da correção ≤ **meia célula** (metade do menor lado). Uma sessão de uma pessoa informa; quem decide é a
 * TK-065. Com menos de [minMeasuredFraction] dos alvos medidos, o erro não vale como aprovado.
 */
data class GridCriteria(
    val minHitRate: Float = 0.90f,
    val maxTopRowsErrorCm: Float = 1.5f,
    val topRows: Int = 2,
    val minMeasuredFraction: Float = 0.8f,
) {
    fun hitRateOk(s: GridScore): Boolean = s.hitRate >= minHitRate

    fun topRowsOk(s: GridScore): Boolean {
        val top = s.rows.filter { it.row < topRows }
        return top.sumOf { it.measured } >= minMeasuredFraction * top.sumOf { it.planned } && s.topRowsErrorCm(topRows) <= maxTopRowsErrorCm
    }

    fun maxDriftErrorCm(screen: ScreenGeometry, cells: GridCells): Float =
        min(screen.widthCm / cells.columns, screen.heightCm / cells.rows) / 2f

    fun driftOk(s: GridScore, screen: ScreenGeometry, cells: GridCells): Boolean =
        s.measured >= minMeasuredFraction * s.planned && s.meanErrorCm <= maxDriftErrorCm(screen, cells)
}
