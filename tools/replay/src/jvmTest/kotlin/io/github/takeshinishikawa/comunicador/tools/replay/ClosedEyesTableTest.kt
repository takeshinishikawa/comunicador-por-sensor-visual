package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.AppEffect
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.core.ui.CueKind
import io.github.takeshinishikawa.comunicador.gaze.AppDirectionReading
import io.github.takeshinishikawa.comunicador.gaze.ClosedEyesParams
import kotlin.test.Test

private const val T0 = 1_000_000_000L

/** Pálpebras de suposição: comum, caída (já baixa no centro), que desce muito e que quase não desce ao olhar para baixo. */
internal val LIDS = listOf(
    "comum" to Lid(0.30, 0.05, 0.18, 0.35),
    "caída" to Lid(0.16, 0.25, 0.10, 0.50),
    "desce muito" to Lid(0.30, 0.05, 0.10, 0.60),
    "quase não desce" to Lid(0.30, 0.05, 0.28, 0.10),
)

/** A leitura do app com outro critério de olho fechado; `null` = a de antes da TK-224, que exigia todos os sinais. */
internal fun closedReading(params: ClosedEyesParams?) = GazeReading(
    AppDirectionReading.VARIANT,
    AppDirectionReading.config().let { if (params == null) it.copy(closedEyes = null, filterFreezeMaxMillis = 300) else it.copy(closedEyes = params) },
)

/** Quanto tempo depois de [side] sair a resposta (ou a campainha); `null` = não veio em [limit] ms, ou veio outra. */
internal fun answer(
    seed: Int, lid: Lid, noise: RestNoise, side: Direction, dwell: Long, reading: GazeReading, bell: Boolean = false,
    reach: Double = 1.0, limit: Long = dwell + 5_000, tired: Double = 1.0,
): Long? {
    val lookAt = 6_000L
    val goal = GazeTarget(0.0, if (side == Direction.UP) reach else -reach)
    val now = lid.copy(open = lid.open * tired, downOpen = lid.downOpen * tired)
    val series = RestSeries(seed * 31L + side.ordinal, noise, lid = now) { if (it >= lookAt) goal else GazeTarget(0.0, noise.bias) }
    val estimator = reading.estimator(lid.calibration)
    val session = sessionAt(if (bell) AppScreen.PAUSE else AppScreen.QUICK_PANEL, AppSettings(dwellMillis = dwell))
    while (true) {
        val sample = estimator.update(series.next())
        val millis = (sample.tsNanos - T0) / 1_000_000L - lookAt
        if (millis < -4_000) continue
        if (millis > limit) return null
        val effects = session.onGaze(sample)
        if (bell && AppEffect.RingBell in effects) return millis.takeIf { it >= 0 }
        if (!bell && effects.any { it is AppEffect.Speak }) {
            return millis.takeIf { it >= 0 && session.state.speaking == if (side == Direction.UP) "Sim" else "Não" }
        }
    }
}

/**
 * 4 s no centro e um fechamento de [millis], contando descer em [down] e reabrir em [up], até os níveis dados, com a íris lida em
 * ([horizontal], [vertical]). Algo saiu até 2 s depois?
 */
internal fun closing(
    seed: Int, lid: Lid, noise: RestNoise, open: Double, blink: Double, vertical: Double, millis: Long, dwell: Long, reading: GazeReading,
    horizontal: Double = 0.0, down: Long = 100, up: Long = 200,
): Boolean {
    val from = 4_000L
    val to = from + millis
    val series = RestSeries(seed * 31L + 7, noise, blinksPerMinute = 0, lid = lid, shut = { ms ->
        if (ms !in from..to) null else Shut(minOf(1.0, (ms - from) / down.toDouble(), (to - ms) / up.toDouble()), open, blink, vertical)
    }) { GazeTarget(if (it in from..to) horizontal else 0.0, 0.0) }
    val estimator = reading.estimator(lid.calibration)
    val session = sessionAt(AppScreen.QUICK_PANEL, AppSettings(dwellMillis = dwell))
    while (true) {
        val sample = estimator.update(series.next())
        val ms = (sample.tsNanos - T0) / 1_000_000L
        if (ms > to + 2_000) return false
        val effects = session.onGaze(sample)
        if (effects.any { it is AppEffect.Speak || it == AppEffect.RingBell || it == AppEffect.Cue(CueKind.SELECTED) }) return true
    }
}

/** Não é teste: as tabelas de olho fechado de `tools/replay/AGENTS.md`. Só com `REPOUSO_TABELA=1`, como [RestTableTest]. */
class ClosedEyesTableTest {
    private val first = System.getenv("REPOUSO_SEMENTE")?.toInt() ?: 50_000
    private val on = System.getenv("REPOUSO_TABELA") == "1"
    private val rules = listOf<Pair<String, ClosedEyesParams?>>("antes" to null) +
        listOf(0.6f to 0.3f, 0.7f to 0.25f, 0.75f to 0.2f, 0.8f to 0.2f, 0.85f to 0.15f, 0.9f to 0.1f)
            .map { (o, b) -> "$o / $b" to ClosedEyesParams(downOpennessRatio = o, downBlinkMargin = b) }
    private val n = System.getenv("REPOUSO_AMOSTRA")?.toInt() ?: 4_000

    private fun cell(all: List<Long?>, within: Long): String {
        val ok = all.filterNotNull().sorted()
        return "%.1f%%|%s|%s".format(100.0 * ok.count { it <= within } / all.size, ok.getOrNull(ok.size / 2), ok.getOrNull(ok.size * 95 / 100))
    }

    @Test
    fun printThresholds() {
        if (!on) return
        println("|regra|pálpebra|permanência|Não em perm.+1 s|mediana|p95|campainha em 5 s|mediana|p95|20% mais baixa: Não|mediana|p95|campainha|mediana|p95|30%: Não|mediana|p95|campainha|mediana|p95|")
        for ((name, lid) in LIDS) for (dwell in listOf(400L, 700L, 1_000L, 4_000L)) for ((rule, params) in rules) {
            val r = closedReading(params)
            val noise = IRIS_PROFILES[0].copy(bias = 0.0)
            val cells = listOf(1.0, 0.8, 0.7).flatMap { height ->
                listOf(
                    cell(each(n) { answer(first + it, lid, noise, Direction.DOWN, dwell, r, tired = height) }, dwell + 1_000),
                    cell(each(n) { answer(first + it, lid, noise, Direction.UP, dwell, r, bell = true, limit = 9_000, tired = height) }, dwell + 4_000),
                )
            }
            println("|$rule|$name|$dwell|${cells.joinToString("|")}|")
        }
    }

    /** O fechamento parado a uma fração da altura do BAIXO: 1 = igual a olhar para baixo, 0 = todo fechado. */
    @Test
    fun printFractions() {
        if (!on) return
        println("|regra|pálpebra|sinais|" + FRACTIONS.joinToString("|") + "| fechamentos de 3 s que escolheram, permanência 400")
        for ((name, lid) in LIDS) for (signals in SIGNALS) for ((rule, params) in rules) {
            val r = closedReading(params)
            val cells = FRACTIONS.map { "%.1f%%".format(share(lid, signals, it, r)) }
            println("|$rule|$name|$signals|${cells.joinToString("|")}|")
        }
    }

    /** Repouso com a pálpebra comum, 24 h por linha, metade com o desvio para cada lado: o que sai sozinho, por permanência. */
    @Test
    fun printRest() {
        if (!on) return
        println("|regra|ruído|parte|permanência|frases: fala/h|frases: escolha/h|painel: fala/h|painel: escolha/h|campainha/h (pior tela)|")
        for ((rule, r) in listOf("antes" to closedReading(null), "depois" to FIXED_CONFIG)) for (wandering in listOf(false, true)) for (p in 0..2) {
            val tracks = each(24) { h ->
                val noise = IRIS_PROFILES[p].let { if (h % 2 == 0) it else it.copy(bias = -it.bias) }
                directions(first + h, noise, 60, r, if (wandering) wanderingRest(first + h, 60, noise.bias) else { _ -> null }, LIDS[0].second)
            }
            for (dwell in listOf(400L, 700L, 1_000L, 4_000L)) {
                val (phrases, panel, pause) = listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE).map { screen ->
                    each(24) { countFalse(tracks[it], screen, AppSettings(dwellMillis = dwell)) }.reduce(FalseCounts::plus)
                }
                val cells = listOf(phrases.speeches, phrases.selections, panel.speeches, panel.selections, maxOf(phrases.bells, panel.bells, pause.bells))
                println("|$rule|${if (wandering) "desvio que muda" else "base"}|${"ABC"[p]}|$dwell|${cells.joinToString("|") { "%.1f".format(it / 24f) }}|")
            }
        }
    }

    /** Fechamentos de 3 s com a íris lida para outro lado, no pior dos quatro formatos de pálpebra: o que a regra não vê fora de BAIXO. */
    @Test
    fun printElsewhere() {
        if (!on) return
        println("|regra|íris para|sinais|" + ELSEWHERE.joinToString("|") + "| fechamentos de 3 s que escolheram, permanência 400, pior pálpebra")
        for ((to, x, y) in listOf(Triple("lado", 1.0, 0.0), Triple("cima", 0.0, 1.1), Triple("pouco para baixo", 0.0, -0.6))) for (signals in SIGNALS) {
            for ((rule, r) in listOf("antes" to closedReading(null), "app" to FIXED_CONFIG)) {
                val cells = ELSEWHERE.map { frac -> LIDS.maxOf { (_, lid) -> share(lid, signals, frac, r, y, x) } }
                println("|$rule|$to|$signals|${cells.joinToString("|") { "%.1f%%".format(it) }}|")
            }
        }
    }

    /** Fechamento completo muito lento, sem ficar fechado: a pálpebra passa devagar pela altura do BAIXO na descida e na volta. */
    @Test
    fun printSlow() {
        if (!on) return
        println("|regra|pálpebra|rampa|fechado|" + SLOW_DWELLS.joinToString("|") + "| que escolheram, por permanência")
        for ((name, lid) in LIDS) for (ramp in listOf(500L, 800L, 1_200L)) for (held in listOf(0L, 300L)) {
            for ((rule, r) in listOf("antes" to closedReading(null), "app" to FIXED_CONFIG)) {
                val cells = SLOW_DWELLS.map { dwell ->
                    val hits = each(n) {
                        closing(first + it, lid, IRIS_PROFILES[0].copy(bias = 0.0), 0.02, 0.9, -1.1, 2 * ramp + held, dwell, r, down = ramp, up = ramp)
                    }
                    "%.2f%%".format(100.0 * hits.count { it } / n)
                }
                println("|$rule|$name|$ramp|$held|${cells.joinToString("|")}|")
            }
        }
    }

    private fun share(lid: Lid, signals: String, frac: Double, r: GazeReading, vertical: Double = -1.1, horizontal: Double = 0.0): Double {
        val open = if (signals == "eyeBlink") lid.downOpen else 0.02 + (lid.downOpen - 0.02) * frac
        val blink = if (signals == "abertura") lid.downBlink else 0.9 + (lid.downBlink - 0.9) * frac
        return 100.0 * each(CLOSINGS) {
            closing(first + it, lid, IRIS_PROFILES[0].copy(bias = 0.0), open, blink, vertical, 3_000, 400, r, horizontal = horizontal)
        }.count { it } / CLOSINGS
    }

    private companion object {
        const val CLOSINGS = 1_000
        val SIGNALS = listOf("os dois", "abertura", "eyeBlink")
        val ELSEWHERE = listOf(0.7, 0.5, 0.4, 0.3, 0.2, 0.0)
        val SLOW_DWELLS = listOf(400L, 700L, 1_000L)
        val FRACTIONS = listOf(1.0, 0.95, 0.9, 0.85, 0.8, 0.75, 0.7, 0.6, 0.5, 0.4, 0.2, 0.0)
    }
}
