package com.charles.jurysim.util

import com.charles.jurysim.data.model.JurorLeaning
import com.charles.jurysim.data.model.VoteChoice
import kotlin.random.Random

/**
 * Tracks each AI juror's *current* position on the case as a score from
 * -100 (certain the defendant is NOT guilty) to +100 (certain the defendant
 * IS guilty), plus a one-sentence note in the juror's own words stating
 * what would change their mind.
 *
 * Why this exists: previously a juror's vote was re-derived from scratch
 * on every voting round from their *initial* leaning, personality and
 * hidden bias, and the 1-to-1 persuasion chats were never fed into the
 * vote prompt at all. Persona-anchored jurors therefore re-voted the same
 * way in all 5 rounds no matter what the player said, and unanimous
 * verdicts were unreachable (5/5 observed trials mistried).
 *
 * Now persuasion is stateful: after each exchange with a juror, the model
 * re-assesses that juror's stance *against the standard the juror
 * themselves stated* (see PromptTemplates.jurorStanceAssessment), this
 * engine clamps and stores the result, and the vote prompt is built from
 * the juror's current stance — so sustained, on-point argument genuinely
 * moves holdouts, while a passive player still usually gets a hung jury.
 */
object StanceEngine {

    const val MIN_SCORE = -100
    const val MAX_SCORE = 100

    /** Largest stance change a single assessed exchange may produce. */
    const val MAX_ASSESSMENT_SHIFT = 50

    fun initialScore(leaning: JurorLeaning, random: Random = Random.Default): Int = when (leaning) {
        JurorLeaning.LEANING_GUILTY -> random.nextInt(45, 66)
        JurorLeaning.LEANING_NOT_GUILTY -> -random.nextInt(45, 66)
        JurorLeaning.UNDECIDED -> random.nextInt(-15, 16)
    }

    /** The juror's starting "what would change my mind" note, by leaning. */
    fun defaultNote(leaning: JurorLeaning): String = when (leaning) {
        JurorLeaning.LEANING_GUILTY ->
            "The evidence so far points to guilt. Show me a concrete hole in the evidence and I will reconsider."
        JurorLeaning.LEANING_NOT_GUILTY ->
            "I have reasonable doubt. Show me concrete proof that closes the gaps and I will reconsider."
        JurorLeaning.UNDECIDED ->
            "I am undecided. Walk me through the strongest evidence on either side."
    }

    fun description(score: Int): String = when {
        score >= 60 -> "firmly convinced the defendant is guilty"
        score >= 25 -> "leaning toward guilty"
        score > -25 -> "genuinely undecided"
        score > -60 -> "leaning toward not guilty"
        else -> "firmly convinced the defendant is not guilty"
    }

    fun leaningFor(score: Int): JurorLeaning = when {
        score >= 25 -> JurorLeaning.LEANING_GUILTY
        score <= -25 -> JurorLeaning.LEANING_NOT_GUILTY
        else -> JurorLeaning.UNDECIDED
    }

    /** Score at or beyond which a juror's tracked stance decides their vote. */
    const val VOTE_THRESHOLD = 25

    /**
     * The vote a juror's CURRENT tracked stance dictates, or null when
     * the juror is genuinely undecided (|score| < [VOTE_THRESHOLD]) and
     * the vote must be role-played by the model instead. This makes
     * persuasion binding: before it existed, every vote was generated
     * from personality, bias and initial leaning, so a juror who had
     * conceded in 1-to-1 chat still voted their first impression and
     * unanimous verdicts were unreachable. Once the stance tracker
     * (fed by those chats) moves a juror past the threshold, their
     * vote follows the stance they actually hold.
     */
    fun voteForScore(score: Int): VoteChoice? = when {
        score >= VOTE_THRESHOLD -> VoteChoice.GUILTY
        score <= -VOTE_THRESHOLD -> VoteChoice.NOT_GUILTY
        else -> null
    }

    private val stanceLine = Regex("""STANCE:\s*(-?\d+)""")

    /**
     * Parses a stance-assessment response of the form:
     *   STANCE: <int>
     *   NOTE: <one sentence>
     * Returns (score clamped to range, note) or null if unparseable.
     */
    fun parseAssessment(response: String): Pair<Int, String>? {
        val score = stanceLine.find(response)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val note = response.substringAfter("NOTE:", "")
            .trim()
            .lineSequence()
            .firstOrNull()
            ?.trim()
            .orEmpty()
        return score.coerceIn(MIN_SCORE, MAX_SCORE) to note
    }

    /**
     * Applies an assessed score to the current score, limiting how far one
     * exchange can move a juror so flips require sustained persuasion.
     */
    fun applyAssessment(current: Int, assessed: Int): Int {
        val delta = (assessed - current).coerceIn(-MAX_ASSESSMENT_SHIFT, MAX_ASSESSMENT_SHIFT)
        return (current + delta).coerceIn(MIN_SCORE, MAX_SCORE)
    }

    /**
     * After a juror casts a vote, their stance must at least be consistent
     * with it (a juror who voted guilty is at least moderately convinced).
     */
    fun anchorAfterVote(score: Int, vote: VoteChoice): Int = when (vote) {
        VoteChoice.GUILTY -> maxOf(score, 30)
        VoteChoice.NOT_GUILTY -> minOf(score, -30)
    }
}
