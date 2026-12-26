package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.gaze.CalibratedDirectionEstimator
import kotlin.test.Test

/**
 * Não é teste: imprime as tabelas de docs e PR. Só roda com `REPOUSO_TABELA=1` no ambiente:
 * `REPOUSO_TABELA=1 ./gradlew :tools:replay:jvmTest --tests '*RestTableTest*' -i | grep '^|'`.
 */
class RestTableTest {
    private val hours = 8
    private val dwells = listOf(600L, 800L, 1_000L, 1_500L)
    private val thresholds = listOf(0.5f to 0.3f, 0.65f to 0.5f, 0.8f to 0.6f)

    /** Metade das horas com desvio para cima, metade para baixo. */
    private fun bothSides(noise: RestNoise): (Int) -> RestNoise = { if (it % 2 == 0) noise else noise.copy(bias = -noise.bias) }

    @Test
    fun printTables() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        stats()
        println("|ruído|entra/sai|dwell|tela|campainha/h|fala/h (pior h)|seleção/h (pior h)|pede centro/h|")
        val (a, b, c) = A56_PROFILES
        for ((name, noise) in listOf("A" to a, "B" to b, "C" to c, "pior" to WORSE_PROFILE, "B centro refeito" to b.copy(bias = b.bias / 3))) {
            for ((enter, exit) in thresholds) falses("$name|$enter/$exit", bothSides(noise), CalibratedDirectionEstimator.Config(enter = enter, exit = exit))
        }
        correlation()
        intentionalTimes()
        bellReach()
        caregiver()
    }

    private fun caregiver() {
        println("|olhada até ms|tela|campainha/h (pior h)| cuidador em pé, perfis A e C, dwell 1000")
        for (max in listOf(1_500, 2_000, 2_500, 3_000)) for (screen in listOf(AppScreen.PAUSE, AppScreen.PHRASES)) {
            val bells = List(hours) { s ->
                countFalse(standingCaregiver(s, bothSides(A56_PROFILES[if (s % 4 < 2) 0 else 2])(s), 60, max), screen, AppSettings()).bells
            }
            println("|$max|$screen|%.1f (%d)|".format(bells.average(), bells.max()))
        }
    }

    private fun stats() {
        println("|desvio|semente|mediana v|v no centro|centro|")
        for (s in 0 until 6) {
            val t = directions(s, a56Noise(s), 60).stats
            println("|${a56Noise(s).bias}|$s|%.2f|%.2f|%.2f|".format(t.medianAbsVertical, t.verticalCentered, t.centered))
        }
    }

    private fun row(tracks: List<DirectionTrack>, screen: AppScreen, settings: AppSettings): String {
        val all = tracks.map { countFalse(it, screen, settings) }
        val t = all.reduce(FalseCounts::plus)
        val h = tracks.size.toFloat()
        return "%.1f|%.1f (%d)|%.1f (%d)|%.1f".format(
            t.bells / h, t.speeches / h, all.maxOf { it.speeches }, t.selections / h, all.maxOf { it.selections }, t.centerCues / h,
        )
    }

    private fun falses(name: String, noise: (Int) -> RestNoise, config: CalibratedDirectionEstimator.Config) {
        val tracks = List(hours) { directions(it, noise(it), 60, config) }
        for (dwell in dwells) {
            val s = AppSettings(dwellMillis = dwell)
            println("|$name|$dwell|frases|${row(tracks, AppScreen.PHRASES, s)}|")
            println("|$name|$dwell|sim=cima|${row(tracks, AppScreen.QUICK_PANEL, s)}|")
            println("|$name|$dwell|sim=esquerda|${row(tracks, AppScreen.QUICK_PANEL, s.copy(yesNo = YesNoMapping.LEFT_YES))}|")
            println("|$name|$dwell|pausa|${row(tracks, AppScreen.PAUSE, s)}|")
        }
    }

    private fun correlation() {
        println("|perfil|tau tremor s|parte lenta|campainha/h|fala/h (pior)|seleção/h (pior)|pede centro/h| (sim=cima, dwell 1000)")
        for ((name, base) in listOf("A", "B", "C").zip(A56_PROFILES)) for (tau in listOf(0.1, 0.25, 0.5, 1.0, 2.0)) for (share in listOf(0.2, 0.5, 0.8)) {
            val noise = bothSides(base.copy(tremorTauSeconds = tau, driftShare = share))
            val tracks = List(hours) { directions(it, noise(it), 60) }
            println("|$name|$tau|$share|${row(tracks, AppScreen.QUICK_PANEL, AppSettings())}|")
        }
    }

    private fun summary(runs: List<Intentional>, limit: Long): String {
        val ok = runs.mapNotNull { it.millis }.sorted()
        return "%.0f%%|%.0f%%|%.0f%%|%s|%s".format(
            100f * ok.size / runs.size, 100f * runs.count { it.wrong } / runs.size, 100f * ok.count { it <= limit } / runs.size,
            ok.getOrNull(ok.size / 2), ok.getOrNull(ok.size * 95 / 100),
        )
    }

    private fun intentionalTimes() {
        println("|entra/sai|dwell|alcance|lado|acerto|errado|até 1,5 dwell|mediana ms|p95 ms|")
        for ((enter, exit) in thresholds) for (dwell in dwells) for (reach in listOf(1.0, 0.8)) {
            val config = CalibratedDirectionEstimator.Config(enter = enter, exit = exit)
            for (sides in listOf(listOf(Direction.LEFT, Direction.RIGHT), listOf(Direction.UP))) {
                val runs = (0 until 240).flatMap { s -> sides.map { intentional(s, a56Noise(s), it, reach, false, AppSettings(dwellMillis = dwell), config) } }
                println("|$enter/$exit|$dwell|$reach|$sides|${summary(runs, dwell * 3 / 2)}|")
            }
        }
    }

    private fun bellReach() {
        println("|campainha a partir de|desvio do repouso soma no alvo|acerto|errado|até 3 s|mediana ms|p95 ms| (dwell 1000)")
        for (screen in listOf(AppScreen.PAUSE, AppScreen.PHRASES)) for (stays in listOf(false, true)) {
            val runs = (0 until 240).map {
                intentional(it, a56Noise(it), Direction.UP, 1.0, stays, AppSettings(), CalibratedDirectionEstimator.Config(), screen, bell = true)
            }
            println("|$screen|$stays|${summary(runs, 3_000)}|")
        }
    }
}
