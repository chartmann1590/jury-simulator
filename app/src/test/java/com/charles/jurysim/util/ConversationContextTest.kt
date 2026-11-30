package com.charles.jurysim.util

import com.charles.jurysim.data.model.AIJuror
import com.charles.jurysim.data.model.JurorLeaning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The deliberation overflow regression tests: before ConversationContext,
 * ~4,300 tokens of accumulated jury-room history made the native engine
 * reject generation outright ("Input token ids are too long") and the
 * trial was lost. These tests prove every history surface stays inside
 * its budget no matter how long the discussion runs, and that a fully
 * assembled deliberation prompt — plus the constraint block the engine
 * counts twice (system instruction + appended copy) — stays under the
 * model's 4,096-token hard limit.
 */
class ConversationContextTest {

    private fun longLines(count: Int, charsEach: Int = 400): List<String> =
        (1..count).map { i ->
            "Juror $i: " + "This is a detailed deliberation remark about the evidence. ".repeat(charsEach / 60 + 1).take(charsEach)
        }

    @Test
    fun `estimateTokens is zero for empty and grows with length`() {
        assertEquals(0, ConversationContext.estimateTokens(""))
        assertTrue(ConversationContext.estimateTokens("a".repeat(350)) in 99..101)
        assertTrue(
            ConversationContext.estimateTokens("a".repeat(3500)) >
                ConversationContext.estimateTokens("a".repeat(350))
        )
    }

    @Test
    fun `short history is returned verbatim`() {
        val lines = listOf("You: I think the timeline matters.", "Elena Rodriguez: Agreed, the receipts prove it.")
        assertEquals(lines.joinToString("\n"), ConversationContext.buildHistory(lines, 1500))
    }

    @Test
    fun `very long deliberation history stays within budget`() {
        val lines = longLines(300) // ~34k tokens unbudgeted
        val history = ConversationContext.buildHistory(lines, 1500)
        assertTrue(
            "history estimate ${ConversationContext.estimateTokens(history)} exceeds budget",
            ConversationContext.estimateTokens(history) <= 1500
        )
    }

    @Test
    fun `budgeted history keeps the newest turn verbatim and digests older turns`() {
        val lines = longLines(300)
        val history = ConversationContext.buildHistory(lines, 1500)
        // The most recent line survives in full...
        assertTrue(history.contains(lines.last()))
        // ...older turns are present only as a marked condensed digest...
        assertTrue(history.contains(ConversationContext.DIGEST_HEADER))
        assertTrue(history.contains(ConversationContext.RECENT_HEADER))
        // ...and the oldest lines are gone entirely.
        assertFalse(history.contains(lines.first().take(120)))
    }

    @Test
    fun `a single gigantic line is truncated to budget`() {
        val huge = "You: " + "word ".repeat(20_000)
        val history = ConversationContext.buildHistory(listOf(huge), 800)
        assertTrue(ConversationContext.estimateTokens(history) <= 800)
    }

    @Test
    fun `fitPrompt leaves an in-budget prompt untouched`() {
        val prompt = "Generate a case about a theft in Denver."
        assertEquals(prompt, ConversationContext.fitPrompt(prompt))
    }

    @Test
    fun `fitPrompt elides the middle of an oversized prompt and keeps head and tail`() {
        val head = "INSTRUCTIONS: simulate a jury deliberation. "
        val tail = "User's latest input: the final decisive argument."
        val prompt = head + "filler discussion line. ".repeat(5_000) + tail
        val fitted = ConversationContext.fitPrompt(prompt)
        assertTrue(
            "fitted estimate ${ConversationContext.estimateTokens(fitted)} exceeds body budget",
            ConversationContext.estimateTokens(fitted) <= ConversationContext.MAX_PROMPT_BODY_TOKENS
        )
        assertTrue(fitted.contains(ConversationContext.ELISION_MARKER))
        assertTrue(fitted.startsWith("INSTRUCTIONS"))
        assertTrue(fitted.endsWith("the final decisive argument."))
    }

    @Test
    fun `assembled deliberation prompt with a huge history stays under the model limit`() {
        val jurors = (1..11).map { i ->
            AIJuror(
                id = i,
                name = "Juror Number $i",
                occupation = "Occupation $i",
                personality = "Analytical",
                initialLeaning = JurorLeaning.UNDECIDED,
                hiddenBias = "Trusts documentary evidence over testimony",
                stanceScore = if (i % 2 == 0) 40 else -40,
                stanceNote = "Show me concrete proof that closes the gaps and I will reconsider."
            )
        }
        val history = ConversationContext.buildHistory(longLines(300), 1500)
        val prompt = PromptTemplates.deliberationResponse(
            conversation = history,
            userInput = "The defendant's own email proves he planned it — that answers the intent question directly.",
            jurors = jurors,
            quietJurors = listOf("Juror Number 11")
        )
        // Total input = prompt body + constraint block appended by
        // generateChecked + the same block as the engine system instruction.
        val total = ConversationContext.estimateTokens(prompt) +
            2 * ConversationContext.estimateTokens(PromptTemplates.CONSTRAINT_BLOCK)
        assertTrue("total input estimate $total exceeds the 3,400-token ceiling", total <= 3400)
        assertTrue("total input estimate $total exceeds the model limit", total < ConversationContext.MODEL_INPUT_LIMIT_TOKENS)
    }

    @Test
    fun `even an unbudgeted history cannot push a fitted prompt over the limit`() {
        // Defense in depth: if a call site ever forgot to budget its
        // history, generateChecked's fitPrompt net still keeps the call
        // under the model's hard limit.
        val rawHistory = longLines(500).joinToString("\n")
        val prompt = PromptTemplates.deliberationResponse(
            conversation = rawHistory,
            userInput = "One more argument.",
            jurors = emptyList()
        )
        val fitted = ConversationContext.fitPrompt(prompt)
        val total = ConversationContext.estimateTokens(fitted) +
            2 * ConversationContext.estimateTokens(PromptTemplates.CONSTRAINT_BLOCK)
        assertTrue("fitted total $total exceeds the model limit", total < ConversationContext.MODEL_INPUT_LIMIT_TOKENS)
    }
}
