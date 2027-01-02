package io.github.takeshinishikawa.comunicador.safety

import io.github.takeshinishikawa.comunicador.safety.BellTestRules.Companion.ANSWER_MILLIS
import io.github.takeshinishikawa.comunicador.safety.BellTestRules.Companion.OFFER_MILLIS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BellTestRulesTest {
    private val rules = BellTestRules()
    private var now = 5_000L

    private fun pass(millis: Long, onScreen: Boolean = true, unplugged: Boolean = false) {
        repeat((millis / 200).toInt()) {
            now += 200
            rules.tick(now, onScreen, unplugged)
        }
    }

    @Test
    fun withoutAnOpeningThereIsNothing() {
        pass(10_000)
        assertNull(rules.shown)
    }

    @Test
    fun theOfferLastsTwoMinutesOnTheScreenHoweverLateItAppears() {
        rules.opened()
        pass(10 * OFFER_MILLIS, onScreen = false)
        pass(OFFER_MILLIS)
        assertEquals(BellTestStep.OFFERED, rules.shown?.step)
        pass(200)
        assertNull(rules.shown)
    }

    @Test
    fun timeAwayFromTheScreenDoesNotCount() {
        rules.opened()
        pass(OFFER_MILLIS / 2)
        pass(200, onScreen = false)
        now += 3_600_000
        pass(OFFER_MILLIS / 2 - 400)
        assertEquals(BellTestStep.OFFERED, rules.shown?.step)
        pass(600)
        assertNull(rules.shown)
        pass(OFFER_MILLIS)
        assertNull(rules.shown, "uma vez por abertura")
        rules.opened()
        assertEquals(BellTestStep.OFFERED, rules.shown?.step)
    }

    @Test
    fun theOfferAlsoAsksForTheCharger() {
        rules.opened()
        assertEquals("Toque aqui para testar a campainha.", rules.shown?.text)
        pass(200, unplugged = true)
        assertEquals("Fora da tomada. Toque aqui para testar a campainha.", rules.shown?.text)
        rules.started()
        assertEquals("Testando a campainha…", rules.shown?.text)
    }

    @Test
    fun theAnswerStaysTwentySecondsAndTheSoundAsLongAsItLasts() {
        rules.started()
        pass(60_000)
        rules.opened() // abriram de novo no meio do som
        assertEquals(BellTestStep.SOUNDING, rules.shown?.step)
        rules.ended(BellTestStep.TOO_LOW, now)
        pass(ANSWER_MILLIS - 200)
        assertEquals("Não ouviu? Toque aqui para tocar mais alto.", rules.shown?.text)
        pass(200)
        assertNull(rules.shown)
    }
}
