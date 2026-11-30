package com.charles.jurysim.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CaseFactoryTest {

    private val charges = PromptTemplates.ALLOWED_CHARGES

    @Test
    fun `deck draws every charge before repeating any`() {
        val deck = CaseFactory.ChargeDeck(charges, Random(7))
        val drawn = (1..charges.size).map { deck.next() }
        assertEquals(charges.toSet(), drawn.toSet())
        assertEquals(charges.size, drawn.distinct().size)
    }

    @Test
    fun `deck never draws the same charge twice in a row, even across reshuffles`() {
        val deck = CaseFactory.ChargeDeck(charges, Random(1234))
        var previous: String? = null
        repeat(charges.size * 6) {
            val next = deck.next()
            assertTrue("charge repeated back-to-back: $next", next != previous)
            previous = next
        }
    }

    @Test
    fun `deck varies charges across consecutive cases`() {
        // Regression guard for the "same fraud case six times in a row"
        // defect: the first four draws of a fresh deck are all distinct.
        val deck = CaseFactory.ChargeDeck(charges, Random(99))
        val firstFour = (1..4).map { deck.next() }
        assertEquals(4, firstFour.distinct().size)
    }

    @Test
    fun `matchesCharge recognises each allowlist charge in generated text`() {
        assertTrue(CaseFactory.matchesCharge("Theft", "theft"))
        assertTrue(CaseFactory.matchesCharge("Fraud", "fraud"))
        assertTrue(CaseFactory.matchesCharge("Assault", "assault"))
        assertTrue(CaseFactory.matchesCharge("DUI (driving under the influence)", "DUI (driving under the influence)"))
        assertTrue(CaseFactory.matchesCharge("Driving under the influence", "DUI (driving under the influence)"))
        assertTrue(CaseFactory.matchesCharge("Drug Possession", "drug possession"))
        assertTrue(CaseFactory.matchesCharge("Burglary", "burglary"))
        assertTrue(CaseFactory.matchesCharge("Vandalism", "vandalism"))
        assertFalse(CaseFactory.matchesCharge("Fraud", "theft"))
        assertFalse(CaseFactory.matchesCharge("Theft and Burglary", "fraud"))
    }
}
