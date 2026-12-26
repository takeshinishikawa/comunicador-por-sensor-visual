package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.YesNoMapping
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import io.github.takeshinishikawa.comunicador.gaze.AppDirectionReading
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
            for ((enter, exit) in thresholds) falses("$name|$enter/$exit", bothSides(noise), GazeReading(AppDirectionReading.VARIANT, AppDirectionReading.config().copy(enter = enter, exit = exit)))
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

    private fun falses(name: String, noise: (Int) -> RestNoise, config: GazeReading) {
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
            val config = GazeReading(AppDirectionReading.VARIANT, AppDirectionReading.config().copy(enter = enter, exit = exit))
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
                intentional(it, a56Noise(it), Direction.UP, 1.0, stays, AppSettings(), FIXED_CONFIG, screen, bell = true)
            }
            println("|$screen|$stays|${summary(runs, 3_000)}|")
        }
    }

    /**
     * Antes e depois de refazer o centro em repouso. As sementes a partir de 50.000 são de **conferência**: os parâmetros foram
     * escolhidos com as de 1.000 em diante. Quem mudar parâmetro escolhe com umas e relata as outras.
     */
    @Test
    fun printCentering() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        val first = System.getenv("REPOUSO_SEMENTE")?.toInt() ?: 50_000
        val hours = 24
        val models = listOf<Pair<String, (RestNoise) -> RestNoise>>(
            "base" to { it },
            "tremor rápido" to { it.copy(tremorTauSeconds = 0.1, driftShare = 0.2) },
            "lento" to { it.copy(tremorTauSeconds = 1.0, driftShare = 0.8, driftTauSeconds = 10.0) },
            "desvio que muda" to { it },
        )
        println("|centro|ruído|perfil|frases: fala/h|frases: seleção/h|painel: fala/h|campainha/h (pior tela)|")
        for ((name, config) in CENTERS) {
            for ((model, change) in models) for ((profile, noise) in listOf("A", "B", "C").zip(A56_PROFILES)) {
                val counts = each(hours) { hour ->
                    val n = bothSides(change(noise))(hour)
                    val target = if (model == "desvio que muda") wanderingRest(first + hour, 60, n.bias) else { _ -> null }
                    val track = directions(first + hour, n, 60, config, target)
                    listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE).map { countFalse(track, it, AppSettings()) }
                }
                val (phrases, panel, pause) = List(3) { screen -> counts.map { it[screen] }.reduce(FalseCounts::plus) }
                println(
                    "|$name|$model|$profile|%.1f|%.1f|%.1f|%.2f|".format(
                        phrases.speeches / 24f, phrases.selections / 24f, panel.speeches / 24f,
                        maxOf(phrases.bells, panel.bells, pause.bells) / 24f,
                    ),
                )
            }
        }
        println("|centro|perfil|desvio soma no alvo|alcance|lado|sim ou não em 3 s|p95 ms|campainha em 3 s|em 6 s|")
        for ((name, config) in CENTERS) for ((profile, noise) in listOf("A", "B", "C").zip(A56_PROFILES)) {
            for (stays in listOf(false, true)) for (reach in listOf(1.0, 0.8)) for (skewed in listOf(true, false)) {
                fun runs(bell: Boolean) = each(600) { answerOnSide(first + it, noise, skewed, reach, stays, config, bell) }.filterNotNull().sorted()
                val (yes, bell) = runs(false) to runs(true)
                fun share(ok: List<Long>, limit: Long) = 100f * ok.count { it <= limit } / 600
                println(
                    "|$name|$profile|$stays|$reach|${if (skewed) "do desvio" else "oposto"}|%.0f%%|%s|%.0f%%|%.0f%%|".format(
                        share(yes, 3_000), yes.getOrNull(yes.size * 95 / 100), share(bell, 3_000), share(bell, 6_000),
                    ),
                )
            }
        }
    }

    private val readings = listOf(
        Triple("BLEND", BLEND_READING, A56_PROFILES), Triple("ÍRIS", FIXED_CONFIG, IRIS_PROFILES), Triple("ÍRIS+correção", CORRECTED_CONFIG, IRIS_PROFILES),
    )

    /** 24 h: falas e seleções nas frases, falas no painel e campainhas (na pior tela), por hora. */
    private fun perHour(first: Int, config: GazeReading, noise: (Int) -> RestNoise, target: (Int, RestNoise) -> (Long) -> GazeTarget?): String {
        val counts = each(24) { h ->
            val n = noise(h)
            val track = directions(first + h, n, 60, config, target(first + h, n))
            listOf(AppScreen.PHRASES, AppScreen.QUICK_PANEL, AppScreen.PAUSE).map { countFalse(track, it, AppSettings()) }
        }
        val (phrases, panel, pause) = List(3) { s -> counts.map { it[s] }.reduce(FalseCounts::plus) }
        return listOf(phrases.speeches, phrases.selections, panel.speeches, maxOf(phrases.bells, panel.bells, pause.bells))
            .joinToString("|") { "%.1f".format(it / 24f) }
    }

    /** Parte de 600 respostas em até 3 s, e o p95 das que saíram. */
    private fun answers(
        first: Int, noise: (Int) -> RestNoise, config: GazeReading, reach: Double, side: (Int) -> Direction, bell: Boolean = false, shift: Double = 0.0,
    ): Pair<String, Long?> {
        val ok = each(600) { answerAfterRest(first + it, noise(it / 2), side(it), reach, false, config, bell, shift) }.filterNotNull().sorted()
        return "%.0f%%".format(100f * ok.count { it <= 3_000 } / 600) to ok.getOrNull(ok.size * 95 / 100)
    }

    /** A leitura do app contra a anterior, cada uma com os perfis de repouso medidos nela. */
    @Test
    fun printReadings() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        val first = System.getenv("REPOUSO_SEMENTE")?.toInt() ?: 50_000
        val models = listOf<Pair<String, (RestNoise) -> RestNoise>>(
            "base" to { it },
            "tremor rápido" to { it.copy(tremorTauSeconds = 0.1, driftShare = 0.2) },
            "lento" to { it.copy(tremorTauSeconds = 1.0, driftShare = 0.8, driftTauSeconds = 10.0) },
            "desvio que muda" to { it },
            "horizontal σ 0,29" to { it.copy(sigmaHorizontal = 0.29) },
            "σ 0,26 em todos" to { it.copy(sigma = 0.26) },
        )
        println("|leitura|ruído|parte|frases: fala/h|frases: seleção/h|painel: fala/h|campainha/h (pior tela)|")
        for ((model, change) in models) for (p in 0..2) for ((name, config, profiles) in readings) {
            val falses = perHour(first, config, bothSides(change(profiles[p]))) { seed, n ->
                if (model == "desvio que muda") wanderingRest(seed, 60, n.bias) else { _ -> null }
            }
            println("|$name|$model|${"ABC"[p]}|$falses|")
        }
        println("|leitura|parte|alcance|sim ou não em 3 s|p95 ms|campainha em 3 s|p95 ms|lê e responde, 3 terços: sim ou não|campainha|")
        for (p in 0..2) for (reach in listOf(1.0, 0.85, 0.8)) for ((name, config, profiles) in readings) {
            val noise = bothSides(profiles[p])
            val (yes, yesP95) = answers(first, noise, config, reach, { if (it % 2 == 0) Direction.UP else Direction.DOWN })
            val (bell, bellP95) = answers(first, noise, config, reach, { Direction.UP }, bell = true)
            val cycles = listOf(false, true).map { rings ->
                val runs = each(300) { readThenAnswer(first + it, profiles[p].sigma, 0.4, reach, rings, config) }
                (0 until 12).chunked(4).joinToString("/") { g -> "%.0f".format(runs.sumOf { r -> g.count { r[it] } } / 12f) }
            }
            println("|$name|${"ABC"[p]}|$reach|$yes|$yesP95|$bell|$bellP95|${cycles.joinToString("|")}|")
        }
    }

    /**
     * O centro vertical deslocado com a calibração pronta (queixo mais baixo: para cima). Falsos com o deslocamento indo e voltando
     * a cada 30 s; respostas com ele parado há 1 min. "Torto" = o descanso da parte soma-se para o **mesmo** lado, o pior caso.
     */
    @Test
    fun printChin() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        val first = System.getenv("REPOUSO_SEMENTE")?.toInt() ?: 50_000
        println("|leitura|parte|descanso|deslocamento|frases: fala/h|frases: seleção/h|painel: fala/h|campainha/h|sim em 3 s|não em 3 s|a 80%: sim|a 80%: não|")
        for (rest in listOf("no centro", "torto")) for (p in 0..2) for ((name, config, profiles) in readings.take(2)) {
            for (shift in listOf(0.0, 0.1, 0.15, 0.2, 0.25, 0.31, 0.4, 0.45, 0.5, 0.6, 0.8)) for (sign in if (shift == 0.0) listOf(1) else listOf(1, -1)) {
                val noise = profiles[p].copy(bias = if (rest == "torto") sign * profiles[p].bias else 0.0)
                val s = sign * shift
                val falses = perHour(first, config, { noise }) { _, n -> chinDown(n, s) }
                val replies = listOf(1.0, 0.8).flatMap { reach ->
                    listOf(Direction.UP, Direction.DOWN).map { side -> answers(first, { noise }, config, reach, { side }, shift = s).first }
                }
                println("|$name|${"ABC"[p]}|$rest|${"%+.2f".format(s)}|$falses|${replies.joinToString("|")}|")
            }
        }
    }

    /** Situações novas para o estimador: o que cada uma dispara e se a resposta de propósito sobrevive. */
    @Test
    fun printScripts() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        val first = System.getenv("REPOUSO_SEMENTE")?.toInt() ?: 50_000
        val hours = 12
        println("|centro|ruído|situação|fala no painel|campainha na pausa|")
        for ((name, config) in CENTERS) for (sigma in listOf(0.08, 0.16)) {
            val noise = RestNoise(0.0, sigma)
            for ((label, script) in SURPRISES) {
                fun share(screen: AppScreen, hit: (ScriptResult) -> Boolean) =
                    100f * each(400) { hit(runScript(first + it, noise, script, screen, config, openAt = 56_000)) }.count { it } / 400
                println("|$name|$sigma|$label|%.1f%%|%.1f%%|".format(share(AppScreen.QUICK_PANEL) { it.speeches.isNotEmpty() }, share(AppScreen.PAUSE) { it.bells.isNotEmpty() }))
            }
            val reading = List(257) { listOf(Look(-0.4, 10_000), Look(0.4, 4_000)) }.flatten()
            val speeches = each(hours) { runScript(first + it, noise, reading, AppScreen.QUICK_PANEL, config).speeches.size }.sum()
            val bells = each(hours) { runScript(first + it, noise, reading, AppScreen.PAUSE, config).bells.size }.sum()
            println("|$name|$sigma|lê 10 s de um lado e 4 s do outro, 1 h|%.1f/h|%.1f/h|".format(speeches / hours.toFloat(), bells / hours.toFloat()))
        }
        println("|centro|ruído|descanso em|fala/h no painel|campainha/h|")
        for ((name, config) in CENTERS) for (sigma in listOf(0.08, 0.16, 0.26)) for (bias in listOf(0.5, 0.6, 0.7, 0.8)) {
            val counts = each(hours) { hour ->
                val track = directions(first + hour, bothSides(RestNoise(bias, sigma))(hour), 60, config)
                countFalse(track, AppScreen.QUICK_PANEL, AppSettings()).speeches to countFalse(track, AppScreen.PAUSE, AppSettings()).bells
            }
            println("|$name|$sigma|$bias|%.1f|%.1f|".format(counts.sumOf { it.first } / hours.toFloat(), counts.sumOf { it.second } / hours.toFloat()))
        }
        println("|centro|descanso|alcance|permanência/descanso ms|sim repetido: 1º a 5º|6º a 10º|11º a 15º|16º a 20º|")
        for ((name, config) in CENTERS) for ((label, noise, reach) in REPEATERS) for ((dwell, pause) in REPEATS) {
            val runs = each(200) { repeatedYes(first + it, noise, dwell, pause, config, reach = reach) }
            println("|$name|$label|$reach|$dwell/$pause|" + (0 until 20).chunked(5).joinToString("|") { g -> "%.0f%%".format(runs.sumOf { r -> g.count { r[it] } } / 10f) } + "|")
        }
        println("|centro|ruído|lê em|alcance|sim ou não: 1º terço|2º|3º|campainha: 1º terço|2º|3º|")
        for ((sigma, reading, reach) in READINGS) for ((name, config) in CENTERS) {
            val cells = listOf(false, true).flatMap { bell ->
                val runs = each(300) { readThenAnswer(first + it, sigma, reading, reach, bell, config) }
                (0 until 12).chunked(4).map { g -> "%.0f%%".format(runs.sumOf { r -> g.count { r[it] } } / 12f) }
            }
            println("|$name|$sigma|$reading|$reach|${cells.joinToString("|")}|")
        }
        println("|centro|descanso 0,2, σ 0,2, a 80%|lado|sim ou não em 3 s|campainha em 3 s|em 6 s|")
        for ((name, config) in CENTERS) for (skewed in listOf(true, false)) {
            fun runs(bell: Boolean) = each(600) { answerOnSide(first + it, RestNoise(0.2, 0.2), skewed, 0.8, false, config, bell) }.filterNotNull()
            fun share(ok: List<Long>, limit: Long) = 100f * ok.count { it <= limit } / 600
            val (yes, bell) = runs(false) to runs(true)
            println("|$name|0,2|${if (skewed) "do desvio" else "oposto"}|%.0f%%|%.0f%%|%.0f%%|".format(share(yes, 3_000), share(bell, 3_000), share(bell, 6_000)))
        }
        println("|centro|voltou há|lado do descanso antigo|do novo| rosto ausente 60 s")
        for ((name, config) in CENTERS) for (back in listOf(4_000L, 8_000L, 20_000L)) {
            fun share(old: Boolean) = each(400) { afterAbsence(first + it, back, old, config) }.count { it } / 4f
            println("|$name|${back / 1000} s|%.0f%%|%.0f%%|".format(share(true), share(false)))
        }
    }

    private companion object {
        val CENTERS = listOf("antes" to FIXED_CONFIG, "depois" to CORRECTED_CONFIG)
        val REPEATS = listOf(1_000L to 1_500L, 2_500L to 1_500L, 2_500L to 2_000L, 4_000L to 1_500L, 4_000L to 3_000L)
        val REPEATERS = listOf(
            Triple("no centro, σ 0,08", RestNoise(0.0, 0.08), 1.0), Triple("no centro, σ 0,08", RestNoise(0.0, 0.08), 0.8),
            Triple("A", A56_PROFILES[0], 1.0), Triple("B", A56_PROFILES[1], 1.0), Triple("C", A56_PROFILES[2], 1.0),
            Triple("no centro, σ 0,16", RestNoise(0.0, 0.16), 0.8), Triple("no centro, σ 0,20", RestNoise(0.0, 0.20), 0.8),
        )
    }
}
