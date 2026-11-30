package com.charles.jurysim.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTemplatesTest {

    @Test
    fun `case generator is restricted to the charge allowlist`() {
        val prompt = PromptTemplates.generateCase("burglary", "Denver, Colorado", "a warehouse supervisor")
        for (charge in PromptTemplates.ALLOWED_CHARGES) {
            assertTrue("allowlist charge missing from prompt: $charge", prompt.contains(charge))
        }
        assertTrue(prompt.contains("never use a charge outside that list", ignoreCase = true))
    }

    @Test
    fun `case generator receives the app-assigned charge as a fixed fact`() {
        val prompt = PromptTemplates.generateCase("burglary", "Denver, Colorado", "a warehouse supervisor")
        // The assigned charge is a hard constraint, not a suggestion: the
        // app picks it (CaseFactory) so cases actually vary between runs.
        assertTrue(prompt.contains("CHARGE: burglary", ignoreCase = true))
        assertTrue(prompt.contains("must state exactly this charge", ignoreCase = true))
        assertTrue(prompt.contains("Denver, Colorado"))
        assertTrue(prompt.contains("warehouse supervisor"))
    }

    @Test
    fun `case generator explicitly bans high-risk offence categories`() {
        val prompt = PromptTemplates.generateCase("theft", "Austin, Texas", "a rideshare driver")
        assertTrue(prompt.contains("sexual offences", ignoreCase = true))
        assertTrue(prompt.contains("offences against children", ignoreCase = true))
        assertTrue(prompt.contains("graphic violence", ignoreCase = true))
        // The old open-ended phrasing must be gone.
        assertFalse(prompt.contains("etc.)"))
    }

    @Test
    fun `juror vote prompt is anchored on the juror's current stance`() {
        val prompt = PromptTemplates.jurorVote(
            jurorName = "Aisha Khan",
            jurorPersonality = "Analytical",
            jurorHiddenBias = "Demands absolute certainty of intent",
            stanceScore = -55,
            stanceNote = "Show me the intent was proven, not assumed.",
            previousVote = "NOT_GUILTY",
            caseDescription = "A fraud case.",
            defendantName = "John Smith",
            charges = "fraud",
            deliberationSummary = "You: The signature was verified by two banks.",
            oneToOneSummary = "You: The intent is documented in his own email.",
            votingRound = 2
        )
        assertTrue(prompt.contains("CURRENT position", ignoreCase = true))
        assertTrue(prompt.contains("-55"))
        assertTrue(prompt.contains("Show me the intent was proven"))
        assertTrue(prompt.contains("NOT_GUILTY"))
        // The initial-leaning anchor that made holdouts immovable is gone.
        assertFalse(prompt.contains("initial leaning", ignoreCase = true))
    }

    @Test
    fun `stance assessment prompt judges arguments against the juror's own standard`() {
        val prompt = PromptTemplates.jurorStanceAssessment(
            jurorName = "Aisha Khan",
            jurorPersonality = "Analytical",
            jurorHiddenBias = "Demands absolute certainty of intent",
            currentScore = -55,
            currentNote = "Show me the intent was proven, not assumed.",
            caseDescription = "A fraud case.",
            charges = "fraud",
            exchange = "You: His own email says he planned it."
        )
        assertTrue(prompt.contains("YOUR OWN stated standard", ignoreCase = true))
        assertTrue(prompt.contains("STANCE:", ignoreCase = true))
        assertTrue(prompt.contains("-55"))
    }

    @Test
    fun `juror vote prompt lets a met standard govern over a previous vote`() {
        val prompt = PromptTemplates.jurorVote(
            jurorName = "Aisha Khan",
            jurorPersonality = "Analytical",
            jurorHiddenBias = "Demands absolute certainty of intent",
            stanceScore = -55,
            stanceNote = "Show me the intent was proven, not assumed.",
            previousVote = "NOT_GUILTY",
            caseDescription = "A fraud case.",
            defendantName = "John Smith",
            charges = "fraud",
            deliberationSummary = "You: The signature was verified by two banks.",
            oneToOneSummary = "You: The intent is documented in his own email.",
            votingRound = 3
        )
        assertTrue(prompt.contains("your standard governs", ignoreCase = true))
        assertTrue(prompt.contains("even if that differs from your previous round's vote", ignoreCase = true))
    }

    @Test
    fun `deliberation prompt rotates quiet jurors into the discussion`() {
        val prompt = PromptTemplates.deliberationResponse(
            conversation = "Elena Rodriguez: The receipts are convincing.",
            userInput = "The email proves intent.",
            jurors = emptyList(),
            quietJurors = listOf("Samuel Ortiz", "Ben Walsh")
        )
        assertTrue(prompt.contains("have not spoken yet", ignoreCase = true))
        assertTrue(prompt.contains("Samuel Ortiz"))
        assertTrue(prompt.contains("Ben Walsh"))
    }

    @Test
    fun `evidence template no longer invites weapons or graphic detail`() {
        val prompt = PromptTemplates.presentEvidence("A burglary case.", "John Smith")
        assertFalse(prompt.contains("weapons", ignoreCase = true))
        assertTrue(prompt.contains("without graphic detail", ignoreCase = true))
    }

    @Test
    fun `constraint block covers the standing content rules`() {
        val block = PromptTemplates.CONSTRAINT_BLOCK
        assertTrue(block.contains("no profanity", ignoreCase = true))
        assertTrue(block.contains("No sexual content", ignoreCase = true))
        assertTrue(block.contains("graphic", ignoreCase = true))
        assertTrue(block.contains("legal advice", ignoreCase = true))
        assertTrue(block.contains("redirect", ignoreCase = true))
    }
}
