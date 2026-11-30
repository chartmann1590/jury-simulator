package com.charles.jurysim.data.model

data class AIJuror(
    val id: Int,
    val name: String,
    val occupation: String,
    val personality: String,
    val initialLeaning: JurorLeaning,
    val age: Int = 30,
    val hiddenBias: String = "None",
    val avatarId: Int = 0,
    var currentVote: VoteChoice? = null,
    /**
     * The juror's CURRENT position, -100 (certain not guilty) to +100
     * (certain guilty). Unlike [initialLeaning], this evolves as the
     * player persuades the juror — see util/StanceEngine.
     */
    var stanceScore: Int = 0,
    /** What would change this juror's mind, in their own words. */
    var stanceNote: String = ""
)

enum class JurorLeaning {
    LEANING_GUILTY,
    LEANING_NOT_GUILTY,
    UNDECIDED
}

enum class VoteChoice {
    GUILTY,
    NOT_GUILTY
}
