package com.charles.jurysim.data.local

import com.charles.jurysim.data.model.AIJuror
import com.charles.jurysim.data.model.Evidence
import com.charles.jurysim.data.model.Fact
import com.charles.jurysim.data.model.FactType
import com.charles.jurysim.data.model.JurorLeaning
import com.charles.jurysim.data.model.Message
import com.charles.jurysim.data.model.SimulationState
import com.charles.jurysim.data.model.TrialPhase
import com.charles.jurysim.data.model.VoteChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrialSnapshotTest {

    private fun sampleSnapshot(): TrialSnapshot {
        val jurors = listOf(
            AIJuror(
                id = 1, name = "Samuel Ortiz", occupation = "Teacher",
                personality = "analytical", initialLeaning = JurorLeaning.LEANING_NOT_GUILTY,
                age = 44, hiddenBias = "Distrusts police testimony", avatarId = 0,
                currentVote = VoteChoice.NOT_GUILTY, stanceScore = -12,
                stanceNote = "Show me a chain of custody with no gaps."
            ),
            AIJuror(
                id = 2, name = "Maria Chen", occupation = "Engineer",
                personality = "pragmatic", initialLeaning = JurorLeaning.UNDECIDED,
                age = 37, hiddenBias = "None", avatarId = 0,
                currentVote = null, stanceScore = 31,
                stanceNote = "The fingerprint evidence convinced me."
            )
        )
        val state = SimulationState(
            currentPhase = TrialPhase.DELIBERATION,
            messages = listOf(
                Message(content = "I still require a more direct link.", isUser = false, timestamp = 1000L, speaker = "Jury Room"),
                Message(content = "The custody log closes that gap.", isUser = true, timestamp = 2000L, speaker = "You")
            ),
            caseTitle = "The People vs. Marcus Thorne",
            caseDescription = "Thorne is accused of taking tools from a worksite.",
            judgeName = "Judge Victor Cole",
            judgeGender = "MALE",
            judgeVoiceSeed = 42,
            defendantName = "Marcus Thorne",
            charges = "theft",
            isJurySelected = true,
            currentWitnessIndex = 4,
            totalWitnesses = 4,
            notes = "Watch the custody timeline.",
            aiJurors = jurors,
            evidenceItems = listOf(
                Evidence(1, "Custody log", "Signed at every handoff", "Closes the chain", "Prosecution")
            ),
            currentVotingRound = 2,
            maxVotingRounds = 5,
            lastVoteResults = mapOf(1 to VoteChoice.NOT_GUILTY, 2 to VoteChoice.GUILTY),
            jurorConversations = mapOf(
                1 to listOf(
                    Message(content = "What about the gap on Tuesday?", isUser = true, timestamp = 3000L, speaker = "You"),
                    Message(content = "That gap troubles me.", isUser = false, timestamp = 4000L, speaker = "Samuel Ortiz")
                )
            ),
            currentJurorChatId = 1,
            facts = listOf(
                Fact("EV_1", FactType.EVIDENCE, "Custody log", "Signed at every handoff", "Evidence Presentation", "checked")
            )
        )
        return TrialSnapshot(
            state = state,
            spokenJurorIds = listOf(1, 2),
            assessedJurorIds = listOf(1),
            quietAssessmentCursor = 1,
            voirDireQuestionCount = 3,
            trialMessages = listOf(
                Message(content = "Witness testimony.", isUser = false, timestamp = 500L, speaker = "Prosecution Witness")
            )
        )
    }

    @Test
    fun `a mid-deliberation snapshot round-trips exactly`() {
        val snapshot = sampleSnapshot()
        val decoded = TrialSnapshot.decode(TrialSnapshot.encode(snapshot))
        assertEquals(snapshot, decoded)
    }

    @Test
    fun `transient fields are not restored`() {
        val snapshot = sampleSnapshot()
        val decoded = TrialSnapshot.decode(TrialSnapshot.encode(snapshot))!!
        assertEquals(false, decoded.state.isLoading)
        assertEquals(false, decoded.state.isVotingPhase)
        assertEquals(false, decoded.state.awaitingUserVote)
        assertNull(decoded.state.error)
    }

    @Test
    fun `garbage snapshots decode to null instead of crashing`() {
        assertNull(TrialSnapshot.decode("not json"))
        assertNull(TrialSnapshot.decode("{}"))
        assertNull(TrialSnapshot.decode(""))
    }
}
