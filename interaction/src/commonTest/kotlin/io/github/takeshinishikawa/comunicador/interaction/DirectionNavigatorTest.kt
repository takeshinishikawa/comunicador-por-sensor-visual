package io.github.takeshinishikawa.comunicador.interaction

import io.github.takeshinishikawa.comunicador.core.model.Direction
import io.github.takeshinishikawa.comunicador.core.model.Direction.DOWN
import io.github.takeshinishikawa.comunicador.core.model.Direction.LEFT
import io.github.takeshinishikawa.comunicador.core.model.Direction.RIGHT
import io.github.takeshinishikawa.comunicador.core.model.Direction.UP
import io.github.takeshinishikawa.comunicador.core.model.DirectionMode
import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import io.github.takeshinishikawa.comunicador.core.model.PhraseTree
import io.github.takeshinishikawa.comunicador.interaction.DirectionNavigator.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DirectionNavigatorTest {
    private fun listOfSize(n: Int) = PhraseTree(PhraseNode("raiz", "Raiz", children = List(n) { leaf("i$it") }))

    private fun DirectionNavigator.moved(d: Direction): DirectionNavigator = assertIs<Outcome.Moved>(choose(d)).navigator

    /** Menor número de escolhas até cada frase. */
    private fun steps(start: DirectionNavigator): Map<String, Int> {
        val found = HashMap<String, Int>()
        var frontier = listOf(start)
        for (step in 1..8) {
            val next = ArrayList<DirectionNavigator>()
            for (nav in frontier) for (region in nav.regions) {
                when (val o = checkNotNull(nav.choose(region.direction))) {
                    is Outcome.Chosen -> if (o.phrase.id !in found) found[o.phrase.id] = step
                    is Outcome.Moved -> next += o.navigator
                }
            }
            if (next.size > 5_000) break
            frontier = next
        }
        return found
    }

    private fun ceilLog(n: Int, base: Int): Int {
        var steps = 1
        var reach = base
        while (reach < n) {
            reach *= base
            steps++
        }
        return steps
    }

    @Test
    fun everyItemIsReachedInCeilLogSteps() {
        // Duas direções: sem direção livre para voltar, "Voltar" entra na lista e custa no máximo 1 escolha a mais.
        val modes = mapOf(
            DirectionMode.THREE to (3 to 0), DirectionMode.FOUR to (4 to 0),
            DirectionMode.TWO_VERTICAL to (2 to 1), DirectionMode.TWO_HORIZONTAL to (2 to 1),
        )
        for ((mode, rule) in modes) for (n in 1..12) {
            val found = steps(DirectionNavigator(listOfSize(n), mode))
            assertEquals(n, found.size, "$mode com $n itens")
            val bound = ceilLog(n, rule.first) + if (ceilLog(n, rule.first) > 1) rule.second else 0
            assertTrue(found.values.max() <= bound, "$mode com $n itens: ${found.values.max()} passos (máximo $bound)")
        }
    }

    /** Com qualquer conjunto de ocultas, cada item à vista fica no caminho de antes ou no começo dele, e nenhum lado fica vazio. */
    @Test
    fun hidingNeverMovesAnyoneToAnotherSide() {
        for (mode in DirectionMode.entries) for (n in 1..9) {
            val whole = listOfSize(n)
            val inGroup = PhraseTree(PhraseNode("raiz", "Raiz", children = listOf(PhraseNode("g", "G", children = whole.root.children), leaf("z"))))
            val before = DirectionNavigator(whole, mode).paths()
            assertEquals(n, before.size)
            for (mask in 0 until (1 shl n) - 1) {
                val some = whole.root.children.mapIndexed { i, item -> item.copy(hidden = mask shr i and 1 == 1) }
                val seen = some.filter { !it.hidden }.map { it.id }.toSet()
                val nav = DirectionNavigator(PhraseTree(whole.root.copy(children = some)), mode)
                val after = nav.paths()
                assertEquals(seen, after.keys)
                assertEquals(seen.size, after.values.toSet().size)
                for ((id, path) in after) {
                    assertEquals(before.getValue(id).take(path.size), path, "$mode $n $mask $id")
                    assertEquals(id, follow(nav, path))
                }
                val group = PhraseNode("g", "G", children = some)
                val inside = assertIs<Outcome.Moved>(DirectionNavigator(inGroup, mode).open(group)).navigator
                assertTrue(inside.regions.all { it.items.isNotEmpty() }, "$mode $n $mask: lado vazio")
                assertEquals(1, inside.regions.count { r -> r.items.any { it.id == DirectionNavigator.ITEM_BACK } }, "$mode $n $mask: volta")
                assertTrue(inside.regions.flatMap { it.items }.all { it.id in seen || it.id == DirectionNavigator.ITEM_BACK })
            }
        }
    }

    private fun follow(start: DirectionNavigator, path: List<Direction>): String {
        val last = path.dropLast(1).fold(start) { nav, side -> nav.moved(side) }
        return assertIs<Outcome.Chosen>(last.choose(path.last())).phrase.id
    }

    @Test
    fun usesOnlyTheDirectionsOfTheMode() {
        val allowed = mapOf(
            DirectionMode.TWO_VERTICAL to setOf(UP, DOWN), DirectionMode.TWO_HORIZONTAL to setOf(LEFT, RIGHT),
            DirectionMode.THREE to setOf(LEFT, RIGHT, UP), DirectionMode.FOUR to setOf(LEFT, RIGHT, UP, DOWN),
        )
        for ((mode, directions) in allowed) {
            assertEquals(directions, DirectionNavigator(listOfSize(12), mode).regions.map { it.direction }.toSet())
        }
    }

    @Test
    fun downGoesBackOneLevelExceptAtTheRoot() {
        val root = DirectionNavigator(listOfSize(12), DirectionMode.THREE)
        assertNull(root.choose(DOWN))
        val inner = root.moved(LEFT)
        val deeper = inner.moved(RIGHT.takeIf { inner.regions.first { r -> r.direction == it }.items.size > 1 } ?: LEFT)
        assertEquals(inner.regions, deeper.moved(DOWN).regions)
        assertEquals(root.regions, inner.moved(DOWN).regions)
        assertEquals(DirectionNavigator.ITEM_BACK, inner.regions.single { it.direction == DOWN }.items.single().id)
    }

    @Test
    fun everyInnerLevelHasAWayBackInEveryMode() {
        for (mode in DirectionMode.entries) for (n in 2..12) {
            var frontier = listOf(DirectionNavigator(listOfSize(n), mode))
            repeat(4) {
                frontier = frontier.flatMap { nav ->
                    nav.regions.mapNotNull { (nav.choose(it.direction) as? Outcome.Moved)?.navigator }
                }.filter { !it.isRoot }.distinctBy { it.regions }
                for (nav in frontier) {
                    assertTrue(nav.regions.any { r -> r.items.any { it.id == DirectionNavigator.ITEM_BACK } }, "$mode $n ${nav.regions}")
                }
            }
        }
    }

    /** Um pedaço da lista não tem nome: repetir os itens no título encheria a tela e o caminho. */
    @Test
    fun aSliceOfTheListHasNoNameAndThePathHasOnlyOpenedItems() {
        val many = PhraseTree(PhraseNode("raiz", "Raiz", children = List(5) { leaf("i$it") } + testTree.root.children))
        for (mode in DirectionMode.entries) for (region in DirectionNavigator(many, mode).regions) {
            assertEquals(region.items.singleOrNull()?.label.orEmpty(), region.title, "$mode ${region.direction}")
        }
        val slice = DirectionNavigator(many, DirectionMode.THREE).moved(UP) // b, c, d
        assertEquals(emptyList(), slice.breadcrumb)
        assertEquals(listOf("rótulo b", "C", "D", "Voltar"), slice.regions.map { it.title })
        assertEquals(listOf("C"), slice.moved(RIGHT).breadcrumb)
    }

    @Test
    fun groupOpensAndLeafIsChosen() {
        val nav = DirectionNavigator(testTree, DirectionMode.THREE)
        assertEquals(listOf("a", "b"), nav.regions.single { it.direction == LEFT }.items.map { it.id })
        val inC = nav.moved(RIGHT)
        assertEquals(listOf("C"), inC.breadcrumb)
        assertEquals("c3", assertIs<Outcome.Chosen>(inC.choose(UP)).phrase.id)
        assertEquals(nav.regions, inC.root().regions)
    }
}
