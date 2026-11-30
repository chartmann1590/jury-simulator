package com.charles.jurysim.util

import com.charles.jurysim.data.model.JurorLeaning
import com.charles.jurysim.data.model.VoteChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StanceEngineTest {

    @Test
    fun `initial scores match the juror's leaning`() {
        val random = Random(42)
        repeat(50) {
            assertTrue(StanceEngine.initialScore(JurorLeaning.LEANING_GUILTY, random) in 45..65)
            assertTrue(StanceEngine.initialScore(JurorLeaning.LEANING_NOT_GUILTY, random) in -65..-45)
            assertTrue(StanceEngine.initialScore(JurorLeaning.UNDECIDED, random) in -15..15)
        }
    }

    @Test
    fun `description bands cover the full range`() {
        assertEquals("firmly convinced the defendant is guilty", StanceEngine.description(80))
        assertEquals("leaning toward guilty", StanceEngine.description(40))
        assertEquals("genuinely undecided", StanceEngine.description(0))
        assertEquals("leaning toward not guilty", StanceEngine.description(-40))
        assertEquals("firmly convinced the defendant is not guilty", StanceEngine.description(-80))
    }

    @Test
    fun `parseAssessment reads score and note`() {
        val parsed = StanceEngine.parseAssessment("STANCE: -20\nNOTE: I am softening; the email proves intent.")
        assertEquals(-20, parsed?.first)
        assertEquals("I am softening; the email proves intent.", parsed?.second)
    }

    @Test
    fun `parseAssessment clamps out-of-range scores and rejects garbage`() {
        assertEquals(100, StanceEngine.parseAssessment("STANCE: 450\nNOTE: x")?.first)
        assertEquals(-100, StanceEngine.parseAssessment("STANCE: -450\nNOTE: x")?.first)
        assertNull(StanceEngine.parseAssessment("I feel unsure about this case."))
    }

    @Test
    fun `a single assessment cannot flip a juror outright`() {
        // A firm holdout at -80 assessed at +90 moves at most +50.
        assertEquals(-30, StanceEngine.applyAssessment(-80, 90))
        // And the other direction.
        assertEquals(30, StanceEngine.applyAssessment(80, -90))
    }

    @Test
    fun `sustained persuasion can cross zero and reach a verdict`() {
        // Simulates repeated on-point exchanges moving a holdout across
        // the line — the path that was impossible before stance tracking.
        var score = -60
        repeat(3) { score = StanceEngine.applyAssessment(score, 90) }
        assertTrue("expected stance to cross into guilty territory, was $score", score >= 25)
        assertEquals(JurorLeaning.LEANING_GUILTY, StanceEngine.leaningFor(score))
    }

    @Test
    fun `small assessments move the score by the assessed amount`() {
        assertEquals(-35, StanceEngine.applyAssessment(-55, -35))
        assertEquals(10, StanceEngine.applyAssessment(0, 10))
    }

    @Test
    fun `anchorAfterVote makes stance consistent with the cast vote`() {
        assertTrue(StanceEngine.anchorAfterVote(-80, VoteChoice.GUILTY) >= 30)
        assertTrue(StanceEngine.anchorAfterVote(80, VoteChoice.NOT_GUILTY) <= -30)
        assertEquals(70, StanceEngine.anchorAfterVote(70, VoteChoice.GUILTY))
        assertEquals(-70, StanceEngine.anchorAfterVote(-70, VoteChoice.NOT_GUILTY))
    }
}
