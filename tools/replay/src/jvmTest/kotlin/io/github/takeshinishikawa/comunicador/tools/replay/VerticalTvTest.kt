package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.AppSettings
import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import kotlin.test.Test
import kotlin.test.assertTrue

/** Quem vê TV e não está atendendo, com o Painel rápido aberto: três lados, e só cima e baixo com e sem o prazo de 15 s. */
class VerticalTvTest {
    private val calm = RestNoise(bias = 0.0, sigma = 0.08)

    /** As mesmas TVs de `PositionGuardSessionTest` ("não atende, com o centro certo"). */
    private val tvs = mapOf<String, (Int) -> (Long, Direction?) -> GazeTarget?>(
        "TV de lado" to { s -> watching(s, if (s % 2 == 0) 1.0 else -1.0, if (s % 3 == 0) 0.5 else 0.0) },
        "TV acima" to { s -> watching(s, 0.2, 1.1) },
    )

    private enum class Mode(val label: String) {
        THREE_SIDES("três lados"),

        /** O painel sem prazo: a leitura sem os lados, com a sessão de três lados. */
        NEVER_CLOSES("só cima e baixo, se o painel não fechasse"),
        CLOSES("**só cima e baixo, como o app faz**"),
    }

    /** Meia hora cada; só em [Mode.CLOSES] quem sai do painel segue aonde a sessão o levar. */
    private fun rooms(look: (Int) -> (Long, Direction?) -> GazeTarget?, mode: Mode) = each(96) { seed ->
        GuardedRoom(
            90_000 + seed, calm, PoseNoise(drift = 0.7), AppScreen.QUICK_PANEL, stand = { Stand() }, gaze = look(seed), verticalOnly = mode != Mode.THREE_SIDES,
            stays = mode != Mode.CLOSES, settings = AppSettings(directionMode = if (mode == Mode.CLOSES) DirectionMode.TWO_VERTICAL else DirectionMode.THREE),
        ).also { it.run(1_800_000) }
    }

    private fun List<GuardedRoom>.speeches() = sumOf { it.speeches.size }

    /** A TV de lado deixa o olhar lido como meio, e aí o prazo corta quase tudo. Com a TV acima, só porque a conferência do centro também conta. */
    @Test
    fun theDeadlineCutsMostOfTheFalseAnswers() {
        for ((name, look) in tvs) {
            assertTrue(rooms(look, Mode.CLOSES).speeches() * 4 < rooms(look, Mode.NEVER_CLOSES).speeches(), name)
        }
    }

    /** `REPOUSO_TABELA=1`: 48 h por linha. */
    @Test
    fun printTable() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        println("|Olha|Modo|Falas falsas/h|delas, no painel|Campainhas falsas/h|Tempo com o painel aberto|Acaba na Pausa|")
        for ((name, look) in tvs) for (mode in Mode.entries) {
            val all = rooms(look, mode)
            fun rate(of: (GuardedRoom) -> Int) = "%.1f".format(all.sumOf(of) / 48.0)
            println(
                "|$name|${mode.label}|${rate { it.speeches.size }}|${rate { it.inPanel }}|${rate { it.bells }}|" +
                    "%.0f%%|%.0f%%|".format(all.sumOf { it.panelMillis } / 48.0 / 36_000, 100.0 * all.count { it.at == AppScreen.PAUSE } / all.size),
            )
        }
    }
}
