package com.charles.jurysim.data.model

data class SimulationState(
    val currentPhase: TrialPhase = TrialPhase.SETUP,
    val messages: List<Message> = emptyList(),
    val caseTitle: String = "",
    val caseDescription: String = "",
    val judgeName: String = "",
    val judgeGender: String = "UNKNOWN",
    val judgeVoiceSeed: Int = 0,
    val defendantName: String = "",
    val charges: String = "",
    val isJurySelected: Boolean = false,
    val isJuryDismissed: Boolean = false,
    val isCaseClosed: Boolean = false,
    val juryDismissalReason: String = "",
    val juryAcceptanceReason: String = "",
    val currentWitnessIndex: Int = 0,
    val totalWitnesses: Int = 0,
    val verdict: String? = null,
    val notes: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    val ttsEnabled: Boolean = true,
    // Voting system fields
    val aiJurors: List<AIJuror> = emptyList(),
    val evidenceItems: List<Evidence> = emptyList(),
    val currentVotingRound: Int = 0,
    val maxVotingRounds: Int = 5,
    val isVotingPhase: Boolean = false,
    // True once the AI votes for a round are collected and the round is
    // waiting on the player's own ballot; the verdict is only resolved
    // after the player votes (see SimulationViewModel.submitUserVote).
    val awaitingUserVote: Boolean = false,
    val isMistrial: Boolean = false,
    val lastVoteResults: Map<Int, VoteChoice> = emptyMap(),
    // Deliberation messages by juror for individual chat
    val jurorConversations: Map<Int, List<Message>> = emptyMap(),
    // Current juror being chatted with (-1 for group chat)
    val currentJurorChatId: Int = -1,
    // Interactive Notebook
    val facts: List<Fact> = emptyList(),
    val showNotebook: Boolean = false
)
