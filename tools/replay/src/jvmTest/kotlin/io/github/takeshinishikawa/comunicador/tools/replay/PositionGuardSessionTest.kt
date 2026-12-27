package io.github.takeshinishikawa.comunicador.tools.replay

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.ui.AppScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Câmera simulada → trava → estimador → sessão, as peças reais menos a tela e a voz. As tabelas saem com `REPOUSO_TABELA=1`. */
class PositionGuardSessionTest {
    private val calm = RestNoise(bias = 0.0, sigma = 0.08)
    private val screens = listOf(AppScreen.QUICK_PANEL, AppScreen.PAUSE)

    /** O defeito do run164: celular movido, olhar no meio, e o app falava "Sim" e tocava a campainha. */
    @Test
    fun movingTheStandNeverSpeaksNorRings() {
        var without = 0
        for ((name, to) in STANDS) for (screen in screens) for (follows in listOf(true, false)) {
            val look: (Long, Direction?) -> GazeTarget? = { _, asked -> if (follows) GuardedRoom.obey(asked) ?: GazeTarget(0.0, 0.0) else GazeTarget(0.0, 0.0) }
            val room = GuardedRoom(3, calm, PoseNoise(), screen, stand = movedAt(5_000, to), gaze = look)
            room.run(90_000)
            assertEquals(emptyList<String>(), room.speeches, "$name $screen")
            assertEquals(0, room.bells, "$name $screen")
            assertEquals(if (follows) 1 else 0, room.adjustments.size, "$name $screen ${room.said}")
            val before = GuardedRoom(3, calm, PoseNoise(), screen, guarded = false, stand = movedAt(5_000, to), gaze = look)
            before.run(90_000)
            without += before.speeches.size + before.bells
        }
        assertTrue(without > 0, "sem a trava, o defeito aparece nesta simulação: $without")
    }

    @Test
    fun aStillStandAlmostNeverLocks() {
        val rooms = each(12) { seed -> GuardedRoom(seed, calm, PoseNoise(), AppScreen.PHRASES, stand = { Stand() }).also { it.run(3_600_000) } }
        assertTrue(rooms.sumOf { it.locks } <= 12 * 2, "${rooms.map { it.locks }}")
    }

    @Test
    fun whoFollowsIsBackInTenSecondsAndWhoDoesNotStaysLocked() {
        val to = STANDS.getValue("virou CIMA de lado")
        val back = each(200) { seed ->
            val room = GuardedRoom(60_000 + seed, calm, PoseNoise(), AppScreen.PHRASES, stand = movedAt(5_000, to))
            if (room.run(65_000) { room.adjustments.isNotEmpty() }) room.adjustments[0].first - 5_500 else null
        }
        assertTrue(back.count { it != null } >= 196, "${back.count { it == null }} sem volta")
        assertTrue(back.filterNotNull().sorted()[100] < 10_000, "${back.filterNotNull().sorted()[100]}")
    }

    @Test
    fun printTables() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        println("|deriva σ|paradas do olhar/h|travas/h|tempo parado|")
        for (drift in listOf(0.7, 1.3, 2.0, 3.0)) {
            val rooms = each(48) { GuardedRoom(50_000 + it, calm, PoseNoise(drift = drift), AppScreen.PHRASES, stand = { Stand() }).also { r -> r.run(3_600_000) } }
            println("|$drift|%.1f|%.1f|%.2f%%|".format(rooms.sumOf { it.suspensions } / 48.0, rooms.sumOf { it.locks } / 48.0, rooms.sumOf { it.suspendedMillis } / 48.0 / 36_000))
        }
        println("|ruído|reação|de primeira|voltou em 60 s|mediana s|p95 s|centro errado > 0,5|")
        for ((name, noise) in listOf("σ 0,08" to calm, "A" to IRIS_PROFILES[0], "C" to IRIS_PROFILES[2], "B" to IRIS_PROFILES[1])) for (reaction in listOf(560L, 860L)) {
            val stands = STANDS.values.toList()
            val runs = each(900) { seed ->
                val to = stands[seed % stands.size]
                val room = GuardedRoom(50_000 + seed, noise, PoseNoise(), AppScreen.PHRASES, reactionMillis = reaction, stand = movedAt(5_000, to))
                room.run(65_500) { room.adjustments.isNotEmpty() }
                val done = room.adjustments.firstOrNull()
                Triple(done?.let { it.first - 5_500 }, room.said.count { "meio" in it && "volta" !in it } == 1, done?.let { room.centerError(it.second, to, 0.0) } ?: 0.0)
            }
            val times = runs.mapNotNull { it.first }.sorted()
            println("|$name|$reaction|%.0f%%|%.1f%%|%.1f|%.1f|%.1f%%|".format(
                100.0 * runs.count { it.first != null && it.second } / runs.size, 100.0 * times.size / runs.size,
                times[times.size / 2] / 1e3, times[times.size * 95 / 100] / 1e3, 100.0 * runs.count { it.third > 0.5 } / runs.size,
            ))
        }
        println("|não atende|acertos por hora travado|com centro errado > 0,5|")
        for (reach in listOf(1.0, 1.3, 2.0)) {
            val to = STANDS.getValue("virou CIMA de lado")
            // Travado, até o primeiro acerto: quantos, por hora de trava.
            val runs = each(400) { seed ->
                val room = GuardedRoom(50_000 + seed, calm, PoseNoise(), AppScreen.PHRASES, stand = movedAt(5_000, to), gaze = wandering(seed, reach))
                room.run(1_800_000) { room.adjustments.isNotEmpty() }
                room.suspendedMillis to room.adjustments.firstOrNull()?.let { room.centerError(it.second, to, 0.0) }
            }
            val hours = runs.sumOf { it.first } / 3.6e6
            println("|$reach|%.2f|%.2f|".format(runs.count { it.second != null } / hours, runs.count { (it.second ?: 0.0) > 0.5 } / hours))
        }
    }
}
