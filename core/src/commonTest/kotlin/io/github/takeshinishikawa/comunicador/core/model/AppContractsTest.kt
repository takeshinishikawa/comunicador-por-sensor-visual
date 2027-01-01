package io.github.takeshinishikawa.comunicador.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppContractsTest {
    private fun leaf(id: String) = PhraseNode(id, label = "Rótulo", spoken = "Falado")
    private fun fails(block: () -> Unit): String = assertFailsWith<IllegalArgumentException> { block() }.message.orEmpty()

    @Test
    fun leafNeedsSpokenTextAndGroupDoesNot() {
        fails { PhraseNode("a", "A") }
        fails { PhraseNode("a", "A", spoken = " ") }
        fails { PhraseNode(" ", "A", spoken = "x") }
        fails { PhraseNode("a", "", spoken = "x") }
        assertFalse(PhraseNode("g", "Grupo", children = listOf(leaf("a"))).isLeaf)
        assertTrue(leaf("a").isLeaf)
    }

    @Test
    fun keyboardLeafNeitherSpeaksNorGroups() {
        assertTrue(PhraseNode("escrever", "Escrever", opensKeyboard = true).isLeaf)
        fails { PhraseNode("e", "Escrever", spoken = "x", opensKeyboard = true) }
        fails { PhraseNode("e", "Escrever", children = listOf(leaf("a")), opensKeyboard = true) }
    }

    @Test
    fun learnedWordsHaveLimitsAndNeverShowTheirContent() {
        val full = LearnedWords(
            (1..LearnedWords.MAX_WORDS).associate { "segredo$it" to 1 },
            mapOf(LearnedWords.START to (1..LearnedWords.MAX_PAIRS).associate { "segredo$it" to 1 }),
        )
        val texts = listOf(
            full.toString(),
            fails { full.copy(words = full.words + ("segredo" to 1)) },
            fails { full.copy(pairs = full.pairs + ("segredo" to mapOf("segredo" to 1))) },
            fails { LearnedWords(mapOf("segredo" to 0)) },
            fails { LearnedWords(mapOf(" " to 1)) },
            fails { LearnedWords(pairs = mapOf("segredo" to emptyMap())) },
            fails { LearnedWords(pairs = mapOf("segredo" to mapOf("segredo" to -1))) },
        )
        texts.forEach { assertFalse("segredo" in it, "vazou conteúdo") }
        assertTrue(LearnedWords().isEmpty)
    }

    @Test
    fun levelHoldsAtMostTwelveItems() {
        PhraseNode("g", "Grupo", children = List(12) { leaf("f$it") })
        fails { PhraseNode("g", "Grupo", children = List(13) { leaf("f$it") }) }
    }

    @Test
    fun treeRejectsRepeatedIdsAcrossLevelsAndFindsAnyLevel() {
        val deep = PhraseNode("g", "Grupo", children = listOf(leaf("a"), leaf("b")))
        fails { PhraseTree(PhraseNode("r", "Raiz", children = listOf(leaf("a"), deep))) }
        fails { PhraseTree(PhraseNode("a", "Raiz", children = listOf(leaf("a")))) }
        fails { PhraseTree(leaf("r")) }
        val tree = PhraseTree(PhraseNode("r", "Raiz", children = listOf(leaf("c"), deep)))
        assertEquals("b", tree.find("b")?.id)
        assertNull(tree.find("x"))
    }

    @Test
    fun aGroupAlwaysHasSomethingToShowAndAFixedItemIsNeverHidden() {
        PhraseNode("g", "Grupo", children = listOf(leaf("a").copy(hidden = true), leaf("b")))
        fails { PhraseNode("g", "Grupo", children = listOf(leaf("a").copy(hidden = true))) }
        fails { leaf("a").copy(hidden = true, fixed = true) }
    }

    @Test
    fun phraseTextFitsTheScreenAndGivesTheVoiceSomethingToSay() {
        assertEquals("Quero banho", PhraseText.clean("  Quero \n\t banho "))
        assertEquals("Banho", PhraseText.spoken(" Banho ", "  "))
        listOf("Banho" to "", "Banho" to "Quero banho", "❤" to "Te amo", "a".repeat(22) to "b".repeat(120), "7" to "").forEach { (label, spoken) ->
            assertTrue(PhraseText.isValid(label, spoken), "$label/$spoken")
        }
        listOf("" to "x", " \n" to "x", "a".repeat(23) to "", "a" to "b".repeat(121), "❤" to "", "?!" to "", "a" to "...").forEach { (label, spoken) ->
            assertFalse(PhraseText.isValid(label, spoken), "$label/$spoken")
        }
    }

    @Test
    fun phraseErrorsNeverCarryThePhrase() {
        val message = fails { PhraseNode("a", "segredo", spoken = "") } +
            fails { PhraseTree(PhraseNode("r", "segredo", children = listOf(leaf("a"), PhraseNode("a", "segredo", "segredo")))) }
        assertFalse("segredo" in message)
    }

    @Test
    fun settingsDefaultsAndRanges() {
        val d = AppSettings()
        assertEquals(1_000L, d.dwellMillis)
        assertEquals(DirectionMode.THREE, d.directionMode)
        assertEquals(AccessMode.GAZE, d.accessMode)
        assertEquals(YesNoMapping.UP_YES, d.yesNo)
        assertEquals(1f to 1f, d.speechRate to d.speechPitch)
        assertEquals(1_000L, d.bellHoldMillis)
        assertEquals(10, d.bellCapMinutes)
        AppSettings(dwellMillis = 400, speechRate = 0.5f, speechPitch = 0.7f, bellHoldMillis = 1_000, bellCapMinutes = 1)
        AppSettings(dwellMillis = 4_000, speechRate = 1.5f, speechPitch = 1.3f, bellHoldMillis = 4_000, bellCapMinutes = 30)
        listOf(399L, 4_001L).forEach { fails { AppSettings(dwellMillis = it) } }
        listOf(0.49f, 1.51f, Float.NaN).forEach { fails { AppSettings(speechRate = it) } }
        listOf(0.69f, 1.31f, Float.NaN).forEach { fails { AppSettings(speechPitch = it) } }
        listOf(999L, 4_001L).forEach { fails { AppSettings(bellHoldMillis = it) } }
        listOf(0, 31).forEach { fails { AppSettings(bellCapMinutes = it) } }
    }

    @Test
    fun storedCalibrationHoldsOnlyAFewNumbers() {
        StoredCalibration(1, List(64) { 0f })
        fails { StoredCalibration(1, List(65) { 0f }) }
        fails { StoredCalibration(1, emptyList()) }
        fails { StoredCalibration(0, listOf(0f)) }
        fails { StoredCalibration(1, listOf(Float.POSITIVE_INFINITY)) }
        assertEquals(StoredCalibration(1, listOf(Float.NaN)), StoredCalibration(1, listOf(Float.NaN)))
    }

    @Test
    fun calibrationKeyAcceptsOnlyScreenRotations() {
        listOf(0, 90, 180, 270).forEach { CalibrationKey(it, 640, 480) }
        fails { CalibrationKey(45, 640, 480) }
        fails { CalibrationKey(0, 0, 480) }
        fails { CalibrationKey(0, 640, -1) }
    }

    @Test
    fun bellIsActiveWhileTheCallGoesOn() {
        assertEquals(
            setOf(BellPhase.RINGING, BellPhase.SILENT_WAIT),
            BellPhase.entries.filter { BellState(it, if (it == BellPhase.IDLE) null else 5L).isActive }.toSet(),
        )
        fails { BellState(BellPhase.RINGING) }
        fails { BellState(BellPhase.IDLE, 5L) }
    }
}
