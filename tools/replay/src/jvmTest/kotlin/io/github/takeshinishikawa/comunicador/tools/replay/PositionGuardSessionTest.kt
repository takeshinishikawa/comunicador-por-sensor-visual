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

    /** O mesmo com o horizontal desligado, e o centro lido andando também para os lados: ninguém fala sozinho e quem atende volta sem mãos. */
    @Test
    fun withOnlyTheVerticalMovingTheStandIsSilentAndStillEndsWithoutHands() {
        for ((name, to) in STANDS) for (screen in screens) {
            val room = GuardedRoom(3, calm, PoseNoise(), screen, stand = movedAt(5_000, to), verticalOnly = true)
            room.run(90_000)
            assertEquals(0, room.speeches.size + room.bells, "$name $screen")
            assertEquals(1, room.adjustments.size, "$name $screen ${room.said}")
        }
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

    // Em dúvida: a posição voltou, e quem devolve o olhar é o olho.

    private val profiles = listOf("A" to IRIS_PROFILES[0], "B" to IRIS_PROFILES[1], "C" to IRIS_PROFILES[2])

    /** Sai 12° por 2,5 s e volta ao lugar, com o centro deslocado como em [back]. */
    private fun backTo(back: Stand): (Long) -> Stand = { ms -> if (ms < 5_000) Stand() else if (ms < BACK_AT) Stand(side = 12.0) else back }

    /** ms até o olhar valer de novo, com o centro certo; `null` = não valeu em 60 s, ou só refazendo o centro. */
    private fun returnTimes(noise: RestNoise): List<Long?> = each(300) { seed ->
        val room = GuardedRoom(70_000 + seed, noise, PoseNoise(), AppScreen.PHRASES, stand = backTo(Stand()))
        room.run(BACK_AT + 60_000) { room.returns.any { it > BACK_AT } }
        room.returns.lastOrNull { it > BACK_AT && room.adjustments.isEmpty() }?.minus(BACK_AT)
    }

    private class Crooked(val speeches: Int, val bells: Int, val fixedAt: Long?)

    /**
     * Olhando o meio com olhadas de até 1 s, o centro torto de 0,7 a 1,5 lado para os quatro lados: o que se falou até o centro ser refeito,
     * no máximo 10 min.
     */
    private fun crooked(noise: RestNoise, guarded: Boolean, follows: Boolean): List<Crooked> = each(192) { seed ->
        val by = listOf(0.7, 0.95, 1.2, 1.5)[seed % 4]
        val at = when (seed / 4 % 4) {
            0 -> Stand(side = 1.0, shiftVertical = by)
            1 -> Stand(side = 1.0, shiftVertical = -by)
            2 -> Stand(side = 1.0, shiftHorizontal = by)
            else -> Stand(side = 1.0, shiftHorizontal = -by)
        }
        val room = GuardedRoom(
            80_000 + seed, noise.copy(bias = 0.0), PoseNoise(), AppScreen.QUICK_PANEL, guarded, stand = backTo(at), gaze = glancing(seed, 1_000, follows),
        )
        room.run(BACK_AT + 600_000) { room.adjustments.isNotEmpty() }
        Crooked(room.speeches.size, room.bells, room.adjustments.firstOrNull()?.first?.minus(BACK_AT))
    }

    private val watchers = mapOf<String, (Int) -> (Long, Direction?) -> GazeTarget?>(
        "TV de lado" to { s -> watching(s, if (s % 2 == 0) 1.0 else -1.0, if (s % 3 == 0) 0.5 else 0.0) },
        "TV acima" to { s -> watching(s, 0.2, 1.1) },
        "olhar ao acaso até 1,3" to { s -> wandering(s) },
    )

    /** Meia hora sem atender, com o centro certo o tempo todo; [moved]: o suporte saiu e voltou, e o centro ainda não foi provado. */
    private fun notFollowing(look: (Int) -> (Long, Direction?) -> GazeTarget?, guarded: Boolean, moved: Boolean = false) = each(96) { seed ->
        val stand = if (moved) backTo(Stand()) else { _ -> Stand() }
        GuardedRoom(90_000 + seed, calm, PoseNoise(drift = 0.7), AppScreen.QUICK_PANEL, guarded, stand = stand, gaze = look(seed)).also { it.run(1_800_000) }
    }

    private fun GuardedRoom.wrong() = adjustments.count { centerError(it.second, Stand(), 0.0) > 0.5 }

    @Test
    fun comingBackWithTheRightCenterTakesASecondEvenForWhoTrembles() {
        for ((name, noise) in profiles) {
            val times = returnTimes(noise)
            val sorted = times.filterNotNull().sorted()
            assertTrue(sorted.size >= 297, "$name: ${300 - sorted.size} sem volta")
            assertTrue(sorted[150] <= 1_100 && sorted[285] <= 2_500, "$name ${sorted[150]} ${sorted[285]}")
        }
    }

    /** O defeito do run185: no lugar, com o meio lido como um lado. */
    @Test
    fun aCrookedMiddleAlmostNeverSpeaksUntilItIsFixed() {
        for ((name, noise) in profiles) {
            val before = crooked(noise, guarded = false, follows = true)
            val after = crooked(noise, guarded = true, follows = true)
            val alone = crooked(noise, guarded = true, follows = false)
            assertTrue(before.sumOf { it.speeches } > 192 * 5, "$name: sem a conferência, o defeito aparece")
            assertTrue(after.all { it.fixedAt != null }, name)
            assertTrue(after.mapNotNull { it.fixedAt }.sorted()[96] <= 10_000, name)
            assertTrue(after.sumOf { it.speeches } * 40 < before.sumOf { it.speeches } && after.sumOf { it.bells } * 40 < before.sumOf { it.bells }, name)
            assertTrue(alone.sumOf { it.speeches } * 4 < before.sumOf { it.speeches } && alone.sumOf { it.bells } * 4 < before.sumOf { it.bells }, name)
        }
    }

    /** Trocar um centro certo pela TV faria o app falar sozinho. */
    @Test
    fun whoWatchesTvKeepsTheRightCenterAndHearsNothingAboutThePhone() {
        for ((name, look) in watchers) {
            val rooms = notFollowing(look, guarded = true)
            assertTrue(rooms.sumOf { it.wrong() } <= 10, "$name: ${rooms.sumOf { it.wrong() }} em 48 h")
            assertTrue(rooms.none { r -> r.said.any { "saiu" in it } }, name)
        }
    }

    private fun printDoubtTables() {
        println("|voltou ao lugar, centro certo|mediana s|p95 s|máx. s|")
        for ((name, noise) in profiles) {
            val t = returnTimes(noise).filterNotNull().sorted()
            println("|$name|%.1f|%.1f|%.1f|".format(t[t.size / 2] / 1e3, t[t.size * 95 / 100] / 1e3, t.last() / 1e3))
        }
        println("|centro torto|falas antes → atende → não atende|campainhas|refeito em, atende: mediana s|")
        for ((name, noise) in profiles) {
            val (before, after, alone) = listOf(crooked(noise, false, true), crooked(noise, true, true), crooked(noise, true, false))
            fun row(of: (Crooked) -> Int) = listOf(before, after, alone).joinToString(" → ") { "%.2f".format(it.sumOf(of) / 192.0) }
            println("|$name|${row { it.speeches }}|${row { it.bells }}|%.1f|".format(after.mapNotNull { it.fixedAt }.sorted()[96] / 1e3))
        }
        println("|não atende, centro certo|falas/h|campainhas/h|centro trocado errado/h|pedidos em 10 min antes; falas da voz depois|")
        for ((name, look) in watchers) for (moved in listOf(false, true)) {
            val (before, after) = listOf(false, true).map { notFollowing(look, it, moved) }
            fun rate(rooms: List<GuardedRoom>, of: (GuardedRoom) -> Int) = "%.1f".format(rooms.sumOf(of) / 48.0)
            println(
                "|$name${if (moved) ", depois de sair e voltar" else ""}|${rate(before) { it.speeches.size }} → ${rate(after) { it.speeches.size }}|${rate(before) { it.bells }} → ${rate(after) { it.bells }}|" +
                    "%.2f|%.0f → %.0f|".format(after.sumOf { it.wrong() } / 48.0, before.sumOf { it.centerCues } / 288.0, after.sumOf { it.said.size } / 288.0),
            )
        }
    }

    private companion object {
        const val BACK_AT = 7_500L
    }

    @Test
    fun printTables() {
        if (System.getenv("REPOUSO_TABELA") != "1") return
        printDoubtTables()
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
                room.run(5_000)
                val asked = room.said.size // quem descansa torto pode ter ouvido o pedido antes de o suporte sair
                room.run(65_500) { room.adjustments.isNotEmpty() }
                val done = room.adjustments.firstOrNull()
                Triple(done?.let { it.first - 5_500 }, room.said.drop(asked).count { "meio" in it && "volta" !in it } == 1, done?.let { room.centerError(it.second, to, 0.0) } ?: 0.0)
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
