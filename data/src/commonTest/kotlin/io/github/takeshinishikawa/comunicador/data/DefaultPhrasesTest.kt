package io.github.takeshinishikawa.comunicador.data

import io.github.takeshinishikawa.comunicador.core.model.PhraseNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DefaultPhrasesTest {
    private val tree = DefaultPhrases.TREE
    private val roots = tree.root.children

    private fun all(node: PhraseNode = tree.root): List<PhraseNode> = listOf(node) + node.children.flatMap { all(it) }

    @Test
    fun rootHasTheElevenTopicsOfTheSpecWithoutTheKeyboard() {
        assertEquals(
            setOf(
                "Sim", "Não", "Dor", "Respirar", "Algo errado", "Mudar posição", "Desconforto", "Banheiro", "Espera",
                "Sentimentos", "Chamar ajuda",
            ),
            roots.map { it.label }.toSet(),
        )
        assertEquals(11, roots.size)
    }

    @Test
    fun repositoryServesTheDefaultTreeWithoutWaiting() {
        assertEquals(tree, DefaultPhraseRepository().tree.value)
    }

    @Test
    fun painAsksWhereThenHowMuchAndSpeaksOnePhrase() {
        val pain = assertNotNull(tree.find("dor"))
        assertEquals(listOf("Cabeça", "Peito", "Barriga", "Costas", "Braço", "Perna"), pain.children.map { it.label })
        pain.children.forEach { place ->
            assertEquals(listOf("Fraca", "Média", "Forte", "Muito forte"), place.children.map { it.label })
            assertTrue(place.children.all { it.isLeaf })
        }
        assertEquals("Dor forte na barriga.", tree.find("dor-barriga-forte")?.spoken)
        assertEquals("Dor muito forte nas costas.", tree.find("dor-costas-muito-forte")?.spoken)
        assertEquals("Dor média no peito.", tree.find("dor-peito-media")?.spoken)
    }

    @Test
    fun onlyTheTwoCallsForHelpAlertTheCaregiver() {
        assertEquals(setOf("algo-errado", "ajuda"), all().filter { it.alertCaregiver }.map { it.id }.toSet())
    }

    @Test
    fun onlyCallForHelpRingsTheBell() {
        assertEquals(listOf("ajuda"), all().filter { it.ringsBell }.map { it.id })
    }

    @Test
    fun waterExistsOnlyInsideDiscomfort() {
        assertNull(roots.firstOrNull { it.label == "Água" })
        assertEquals("Água", assertNotNull(tree.find("desconforto")).children.last().label)
    }

    @Test
    fun wordingIsGenderNeutral() {
        val gendered = Regex("(?i)\\b(obrigad|cansad|sozinh|preocupad|incomodad|molhad)[oa]\\b|\\([oa]\\)")
        assertTrue(gendered.containsMatchIn("Obrigado"))
        all().flatMap { listOfNotNull(it.label, it.spoken) }.forEach { assertTrue(!gendered.containsMatchIn(it), it) }
    }

    @Test
    fun urgentTopicsTakeTwoSelectionsWhereverTheLargerGroupsGo() {
        listOf(true, false).forEach { largerFirst ->
            val steps = selections(roots, largerFirst)
            listOf("dor", "respirar", "algo-errado", "ajuda").forEach { assertEquals(2, steps[it], "$it, $largerFirst") }
        }
        val steps = selections(roots, largerFirst = true)
        assertEquals(setOf("sentimentos", "espera", "desconforto", "banheiro"), steps.filterValues { it > 2 }.keys)
    }

    /** Quantas seleções até cada item, dividindo a lista em até 3 grupos seguidos de tamanho quase igual. */
    private fun selections(items: List<PhraseNode>, largerFirst: Boolean): Map<String, Int> {
        if (items.size == 1) return mapOf(items.single().id to 0)
        val groups = minOf(3, items.size)
        val extra = items.size % groups
        val sizes = List(groups) { items.size / groups + if (it < extra) 1 else 0 }.let { if (largerFirst) it else it.reversed() }
        var from = 0
        return buildMap {
            sizes.forEach { size ->
                selections(items.subList(from, from + size), largerFirst).forEach { (id, steps) -> put(id, steps + 1) }
                from += size
            }
        }
    }
}
