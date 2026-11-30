package com.charles.jurysim.util

import kotlin.math.ceil

/**
 * Token-budget management for model prompts.
 *
 * Why this exists: the LiteRT-LM engine starts a FRESH conversation for
 * every generate() call, so the "history" of a chat surface lives entirely
 * inside the prompt string the app builds. The deliberation room and the
 * 1-to-1 juror chats appended that history without any limit, and after
 * ~4,300 tokens of accumulated discussion the native layer rejected the
 * call outright ("Input token ids are too long: 4303 >= 4096") — the
 * jurors stopped replying and the trial in progress was lost.
 *
 * The model's hard input limit is 4,096 tokens INCLUDING the system
 * instruction. This object keeps every assembled prompt far below it:
 *
 *  - [buildHistory] renders a conversation history to a token budget:
 *    the most recent turns are kept in full, older turns are folded into
 *    a compact condensed digest (each older line shortened), and anything
 *    beyond that is dropped, oldest first. The persuasion state that
 *    matters (each juror's stance score + "what would change my mind"
 *    note) is carried separately in the prompt templates, so condensing
 *    old chat lines does not erase it.
 *  - [fitPrompt] is the final safety net applied to EVERY prompt in
 *    SimulationViewModel.generateChecked: if a prompt still exceeds the
 *    body budget, its middle is elided (head and tail preserved) so no
 *    call can ever reach the native token limit again.
 *
 * Token counts are ESTIMATES ([estimateTokens]) using a conservative
 * 3.5 chars/token (real English text tokenizes at ~4 chars/token with
 * this model's SentencePiece tokenizer, so estimates run slightly high —
 * the safe direction).
 */
object ConversationContext {

    /** Conservative chars-per-token used by [estimateTokens]. */
    const val CHARS_PER_TOKEN: Double = 3.5

    /** The model's hard input ceiling, system instruction included. */
    const val MODEL_INPUT_LIMIT_TOKENS: Int = 4096

    /**
     * Ceiling for the TOTAL input (system instruction + prompt body) of
     * any single generate() call. Leaves ~700 tokens of headroom under
     * the hard limit for tokenizer-estimate error.
     */
    const val MAX_TOTAL_INPUT_TOKENS: Int = 3400

    /**
     * Budget for the prompt body passed to the engine. The constraint
     * block is counted twice against the total: once as the engine's
     * system instruction and once appended to the prompt by
     * generateChecked.
     */
    val MAX_PROMPT_BODY_TOKENS: Int =
        MAX_TOTAL_INPUT_TOKENS - 2 * estimateTokens(PromptTemplates.CONSTRAINT_BLOCK) - 64

    /** Per-line character cap for lines folded into the condensed digest. */
    const val CONDENSED_LINE_CHARS: Int = 220

    const val DIGEST_HEADER: String = "[Earlier discussion — condensed digest of older turns, each line shortened]"
    const val RECENT_HEADER: String = "[Most recent discussion, in full]"
    const val ELISION_MARKER: String =
        "[... earlier content condensed to fit the model's context limit ...]"

    fun estimateTokens(text: String): Int =
        if (text.isEmpty()) 0 else ceil(text.length / CHARS_PER_TOKEN).toInt()

    /**
     * Renders [lines] (oldest first, already formatted as
     * "Speaker: content") into at most [maxTokens] estimated tokens.
     *
     * If everything fits, the lines are returned verbatim. Otherwise the
     * newest lines are kept in full and the older ones are condensed
     * (see class doc). The newest line is always present, truncated if
     * it alone exceeds the budget.
     */
    fun buildHistory(lines: List<String>, maxTokens: Int): String {
        if (lines.isEmpty() || maxTokens <= 0) return ""
        val full = lines.joinToString("\n")
        if (estimateTokens(full) <= maxTokens) return full

        val overhead = estimateTokens(DIGEST_HEADER) + estimateTokens(RECENT_HEADER) + 8
        val summaryBudget = (maxTokens * 0.35).toInt()
        val recentBudget = (maxTokens - summaryBudget - overhead).coerceAtLeast(64)

        // Newest lines, in full, walking backwards.
        val recent = ArrayDeque<String>()
        var recentUsed = 0
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            val cost = estimateTokens(line) + 1
            if (recent.isEmpty()) {
                // Always keep the newest line, truncated if it alone
                // exceeds the whole recent budget.
                val kept = if (cost <= recentBudget) line else truncateToTokens(line, recentBudget)
                recent.addFirst(kept)
                recentUsed += estimateTokens(kept) + 1
            } else if (recentUsed + cost <= recentBudget) {
                recent.addFirst(line)
                recentUsed += cost
            } else {
                break
            }
        }
        val recentCount = recent.size
        val older = lines.subList(0, lines.size - recentCount)

        // Older lines, condensed, keeping as many of the most recent
        // older lines as the summary budget allows.
        val digest = ArrayDeque<String>()
        var digestUsed = 0
        for (i in older.indices.reversed()) {
            val condensed = condenseLine(older[i])
            val cost = estimateTokens(condensed) + 1
            if (digestUsed + cost > summaryBudget) break
            digest.addFirst(condensed)
            digestUsed += cost
        }

        return buildString {
            if (digest.isNotEmpty()) {
                append(DIGEST_HEADER).append('\n')
                append(digest.joinToString("\n"))
                append("\n\n")
            }
            append(RECENT_HEADER).append('\n')
            append(recent.joinToString("\n"))
        }
    }

    /** Shortens one history line for the digest, keeping its speaker prefix. */
    fun condenseLine(line: String): String =
        if (line.length <= CONDENSED_LINE_CHARS) line
        else line.take(CONDENSED_LINE_CHARS).trimEnd() + "…"

    /**
     * Truncates [text] to at most [maxTokens] estimated tokens, keeping
     * the head (or the tail when [keepTail] is true) and marking the cut.
     */
    fun truncateToTokens(text: String, maxTokens: Int, keepTail: Boolean = false): String {
        if (maxTokens <= 0) return ""
        if (estimateTokens(text) <= maxTokens) return text
        val maxChars = (maxTokens * CHARS_PER_TOKEN).toInt()
        val marker = " […]"
        val keep = (maxChars - marker.length).coerceAtLeast(0)
        return if (keepTail) marker.trimStart() + text.takeLast(keep)
        else text.take(keep) + marker
    }

    /**
     * Final safety net for a fully assembled prompt: if it exceeds
     * [maxTokens] (default: the prompt-body budget), the middle is
     * elided — instructions/format live at the head and the latest user
     * input at the tail, so both survive. Prompts within budget are
     * returned unchanged.
     */
    fun fitPrompt(prompt: String, maxTokens: Int = MAX_PROMPT_BODY_TOKENS): String {
        if (estimateTokens(prompt) <= maxTokens) return prompt
        val maxChars = (maxTokens * CHARS_PER_TOKEN).toInt()
        val marker = "\n\n$ELISION_MARKER\n\n"
        val keep = (maxChars - marker.length).coerceAtLeast(0)
        val headChars = (keep * 0.45).toInt()
        val tailChars = keep - headChars
        return prompt.take(headChars) + marker + prompt.takeLast(tailChars)
    }
}
