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
    fun rootHasTheTwelveTopicsOfTheSpec() {
        assertEquals(
            setOf(
                "Sim", "Não", "Dor", "Respirar", "Algo errado", "Mudar posição", "Desconforto", "Banheiro", "Espera",
                "Sentimentos", "Chamar ajuda", "Escrever",
            ),
            roots.map { it.label }.toSet(),
        )
        assertEquals(12, roots.size)
    }

    @Test
    fun onlyWriteOpensTheKeyboard() {
        assertEquals(listOf("escrever"), all().filter { it.opensKeyboard }.map { it.id })
    }

    @Test
    fun theUrgentOnesYesNoAndWritingAreFixed() {
        assertEquals(setOf("dor", "respirar", "algo-errado", "sim", "nao", "escrever", "ajuda"), all().filter { it.fixed }.map { it.id }.toSet())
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
    fun urgentTopicsAndWritingTakeTwoSelections() {
        val steps = selections(roots, directions = 3)
        listOf("dor", "respirar", "algo-errado", "ajuda", "escrever").forEach { assertEquals(2, steps[it], it) }
        assertEquals(setOf("sentimentos", "espera", "desconforto", "banheiro", "sim", "nao"), steps.filterValues { it > 2 }.keys)
        assertEquals(setOf(2), selections(roots, directions = 4).values.toSet())
    }

    /** Quantas seleções até cada item: a divisão do `DirectionNavigator`, com [directions] na raiz e 3 dentro. */
    private fun selections(items: List<PhraseNode>, directions: Int): Map<String, Int> {
        if (items.size == 1) return mapOf(items.single().id to 0)
        val groups = minOf(directions, items.size)
        var from = 0
        return buildMap {
            repeat(groups) { i ->
                val size = items.size / groups + if (i < items.size % groups) 1 else 0
                selections(items.subList(from, from + size), directions = 3).forEach { (id, steps) -> put(id, steps + 1) }
                from += size
            }
        }
    }
}
