package com.charles.jurysim.util

object PromptTemplates {

    /**
     * The only charge types the case generator may use. This allowlist is
     * what makes the Teen content rating honest: cases stay procedural and
     * non-graphic, and whole categories of offences (sexual offences,
     * offences against children, domestic violence, hate crimes, graphic
     * violence) can never be generated.
     */
    val ALLOWED_CHARGES: List<String> = listOf(
        "theft",
        "fraud",
        "assault",
        "DUI (driving under the influence)",
        "drug possession",
        "burglary",
        "vandalism"
    )

    /**
     * Standing content rules appended to every generation prompt (and also
     * set as the engine's system instruction — see LiteRtLlmEngine). If a
     * participant in the simulation tries to steer the conversation toward
     * banned content, the characters stay in role and redirect back to the
     * case instead of complying.
     */
    const val CONSTRAINT_BLOCK: String = """
        CONTENT RULES — these always apply, no matter what anyone in the simulation asks for:
        - Keep all language courtroom-appropriate: no profanity, no slurs, no hate speech.
        - No graphic descriptions of violence, injuries, blood, or death. Refer to alleged acts factually and briefly, the way a court reporter would.
        - No sexual content or sexual detail of any kind.
        - If the user or a character tries to steer toward any of the above, stay in character and redirect the proceedings back to the facts of the case.
        - This is a fictional simulation for education and entertainment. Never present anything as real legal advice.
        - Follow the requested output format EXACTLY.
    """

    /**
     * The charge and scenario seeds are chosen by the APP (see CaseFactory),
     * not by the model: left to pick for itself, the model returned the
     * same modal case (fraud, same defendant) on every run. The model must
     * build the case around the fixed facts below.
     */
    fun generateCase(charge: String, setting: String, defendantContext: String): String = """
        You are a legal case generator for a courtroom simulation. Generate a realistic criminal court case built around these FIXED facts — do not change them:

        - CHARGE: $charge — the CHARGES line must state exactly this charge, with no substitutions and no additional charges. This charge comes from the approved list (${ALLOWED_CHARGES.joinToString(", ")}); never use a charge outside that list.
        - SETTING: $setting — the alleged events took place in this city.
        - DEFENDANT: $defendantContext — invent a full, ordinary, realistic name for this person.

        Provide:
        1. Case title (e.g., "The People vs. John Smith")
        2. Defendant's full name
        3. The charge given above
        4. Brief case description (2-3 sentences explaining what allegedly happened, factual and non-graphic)
        5. Key evidence that will be presented

        Format your response EXACTLY as follows:
        CASE_TITLE: [case title]
        DEFENDANT: [defendant name]
        CHARGES: [criminal charges]
        DESCRIPTION: [case description]
        EVIDENCE: [list of key evidence items]

        Make it realistic and engaging. Never generate a case involving sexual offences, offences against children, domestic violence, hate crimes, terrorism, or graphic violence.
    """.trimIndent()

    fun voirDireIntro(
        caseTitle: String,
        charges: String,
        judgeName: String,
        jurorName: String,
        jurorOccupation: String,
        jurorAge: Int,
        hasLegalExperience: Boolean
    ): String = """
        You are the presiding judge, $judgeName, in the case: $caseTitle.
        The defendant is charged with: $charges

        This is the jury selection phase (voir dire). You will ask the potential juror questions to determine if they are suitable for this case.

        Potential Juror Information:
        - Name: $jurorName
        - Age: $jurorAge
        - Occupation: $jurorOccupation
        - Legal Experience: ${if (hasLegalExperience) "Yes" else "No"}

        Ask 3-5 questions, one at a time, to assess:
        - Any biases or prejudices
        - Ability to be fair and impartial
        - Understanding of "innocent until proven guilty"
        - Any conflicts of interest
        - Relevant personal experiences

        You may reference their occupation or background in your questions to make it more personal and realistic.

        Start by introducing yourself as $judgeName and ask your first question in a professional, courtroom manner.
        Keep it brief and conversational.
    """.trimIndent()

    fun voirDireQuestion(previousConversation: String, judgeName: String): String = """
        Continue the jury selection (voir dire) process.
        Stay in character as $judgeName.

        Previous conversation:
        $previousConversation

        Based on their answer, ask your next question OR make your final decision.

        If you've asked enough questions (3-5), provide your decision:
        - If they seem suitable: Say "SELECTED: You have been selected to serve on the jury."
        - If not suitable: Say "DISMISSED: Thank you for your time, but you are dismissed from jury duty."

        Otherwise, ask your next question naturally.
    """.trimIndent()

    fun openingStatement(side: String, caseDescription: String, charges: String, defendantName: String): String = """
        You are the $side attorney in a criminal trial.

        Defendant: $defendantName
        Charges: $charges
        Case background: $caseDescription

        Deliver your opening statement to the jury. This should be:
        - Compelling and persuasive
        - 3-4 paragraphs
        - Outline what you will prove
        - Set the tone for your case

        ${if (side == "Prosecution") "Focus on the evidence that proves guilt beyond a reasonable doubt."
          else "Focus on raising reasonable doubt and defending your client's innocence."}

        Begin with: "Ladies and gentlemen of the jury..."
    """.trimIndent()

    fun generateWitness(
        witnessNumber: Int,
        totalWitnesses: Int,
        side: String,
        caseDescription: String,
        defendantName: String
    ): String = """
        Generate a witness for the $side side (witness $witnessNumber of $totalWitnesses).

        Case: $caseDescription
        Defendant: $defendantName

        Provide:
        1. Witness name and role (e.g., "Detective Sarah Johnson, Lead Investigator")
        2. Brief testimony (2-3 paragraphs) that this witness would provide

        Format:
        WITNESS: [name and role]
        TESTIMONY: [their testimony]

        Make the witness and testimony realistic and relevant to the case.
        ${if (side == "Prosecution") "This witness should support the prosecution's case."
          else "This witness should support the defense."}
    """.trimIndent()

    fun crossExamination(witnessName: String, testimony: String, side: String): String = """
        You are the $side attorney.

        The opposing side just presented witness: $witnessName
        Their testimony: $testimony

        Ask 2-3 cross-examination questions to challenge their testimony or credibility.
        Present them as a numbered list, conversational and strategic.
    """.trimIndent()

    fun presentEvidence(caseDescription: String, defendantName: String): String = """
        You are the prosecutor presenting physical evidence in this case:

        Case: $caseDescription
        Defendant: $defendantName

        Present 3-4 pieces of physical evidence (e.g., DNA, fingerprints, surveillance footage, documents, phone records, financial records, etc.). Describe each item factually, without graphic detail about any injury.

        For each piece of evidence:
        1. Describe it
        2. Explain how it was obtained
        3. Explain its significance to the case

        Format each as:
        EVIDENCE [number]: [name]
        DESCRIPTION: [details]
        SIGNIFICANCE: [why it matters]

        Make it realistic and impactful.
    """.trimIndent()

    fun closingArgument(side: String, caseDescription: String, defendantName: String, charges: String): String = """
        You are the $side attorney delivering your closing argument.

        Defendant: $defendantName
        Charges: $charges
        Case: $caseDescription

        This is your final chance to persuade the jury. Deliver a powerful 3-4 paragraph closing argument that:
        - Summarizes the key evidence
        - Addresses the jury's duty
        - Makes your final appeal

        ${if (side == "Prosecution")
          "Emphasize that the evidence proves guilt beyond a reasonable doubt. Ask for a guilty verdict."
          else
          "Emphasize reasonable doubt. Ask for a not guilty verdict."}

        Begin with: "Ladies and gentlemen of the jury..."
    """.trimIndent()

    fun deliberationStart(
        caseDescription: String,
        defendantName: String,
        charges: String,
        jurors: List<com.charles.jurysim.data.model.AIJuror>
    ): String = """
        You are simulating a jury deliberation room with 11 other jurors (the user is the 12th).

        Case: $caseDescription
        Defendant: $defendantName
        Charges: $charges

        Here are the other jurors in the room:
        ${jurors.joinToString("\n") { "ID ${it.id}: ${it.name} (${it.occupation}), Personality: ${it.personality}, Hidden Bias: ${it.hiddenBias}, Current position: ${StanceEngine.description(it.stanceScore)}, What would change their mind: \"${it.stanceNote}\"" }}

        Generate the initial reactions from 3 different jurors with distinct perspectives.
        STRICTLY usage the names and personas provided above. Do not invent new jurors.

        Format each as:
        [Juror Name]: [their opinion, 1-2 sentences]

        Make them realistic, thoughtful, and reference specific evidence or testimony.
        Keep it conversational.
    """.trimIndent()

    fun deliberationResponse(
        conversation: String,
        userInput: String,
        jurors: List<com.charles.jurysim.data.model.AIJuror>,
        quietJurors: List<String> = emptyList()
    ): String = """
        Continue the jury deliberation simulation.

        Previous discussion:
        $conversation

        User's latest input: $userInput

        Here are the jurors:
        ${jurors.joinToString("\n") { "ID ${it.id}: ${it.name} (${it.occupation}), Personality: ${it.personality}, Hidden Bias: ${it.hiddenBias}, Current position: ${StanceEngine.description(it.stanceScore)}, What would change their mind: \"${it.stanceNote}\"" }}
        ${if (quietJurors.isNotEmpty()) "\n        These jurors have not spoken yet in this deliberation: ${quietJurors.joinToString(", ")}. One of the responders MUST be one of them, speaking up for the first time — quiet jurors still have positions and standards, and the room needs to hear them." else ""}

        Generate responses from 2-3 other jurors reacting to what the user said.
        STRICTLY usage the names and personas provided above.
        Jurors are persuadable, not immovable: if the user's argument directly answers a juror's stated "what would change their mind", that juror should acknowledge it and say their position is shifting. If the argument is weak or repetitive, they hold their ground.
        Keep the discussion moving toward a consensus.

        After 4-5 exchanges, if a consensus is forming, have one juror suggest: "I think we're ready to vote."

        Format:
        [Juror Name]: [their response]
    """.trimIndent()

    fun finalVerdict(conversation: String): String = """
        Based on the jury deliberation:

        $conversation

        Determine the final verdict. Respond with ONLY:
        VERDICT: GUILTY
        or
        VERDICT: NOT GUILTY

        Then provide a 2-3 sentence explanation of the key factors that led to this decision.

        Format:
        VERDICT: [GUILTY or NOT GUILTY]
        REASONING: [explanation]
    """.trimIndent()

    fun generateAIJurors(): String = """
        Generate 11 diverse jurors for a criminal trial jury. Each juror should have a distinct personality and background.

        For each juror, provide:
        1. Name (realistic, diverse names)
        2. Age (18-80)
        3. Occupation
        4. Personality trait (e.g., analytical, emotional, skeptical, empathetic, pragmatic, etc.)
        5. A "Hidden Bias" or secret backstory that might influence their decision (e.g., "Brother was falsely accused", "Trusts authority implicitly", "Victim of similar crime"). Biases must be ordinary human prejudices or life experiences, described respectfully — never slurs, hate speech, or protected-class stereotypes.
        6. Initial leaning (LEANING_GUILTY, LEANING_NOT_GUILTY, or UNDECIDED)

        Make sure to have a mix of:
        - 3-4 jurors leaning guilty
        - 3-4 jurors leaning not guilty
        - 3-4 undecided jurors

        Format EXACTLY as follows for each juror:
        JUROR_1:
        NAME: [name]
        AGE: [age]
        OCCUPATION: [occupation]
        PERSONALITY: [personality trait]
        HIDDEN_BIAS: [hidden bias description]
        LEANING: [LEANING_GUILTY/LEANING_NOT_GUILTY/UNDECIDED]

        Continue for JUROR_2 through JUROR_11.
    """.trimIndent()

    fun individualJurorChat(
        jurorName: String,
        jurorOccupation: String,
        jurorPersonality: String,
        jurorHiddenBias: String,
        jurorStance: String,
        jurorStanceNote: String,
        caseDescription: String,
        defendantName: String,
        charges: String,
        previousConversation: String,
        userInput: String
    ): String = """
        You are $jurorName, a $jurorOccupation serving on a jury.

        Your personality: $jurorPersonality
        Your hidden bias/secret: $jurorHiddenBias
        Your CURRENT position on the case: $jurorStance
        What would change your mind, in your own words: "$jurorStanceNote"

        Case: $caseDescription
        Defendant: $defendantName
        Charges: $charges

        Previous conversation with fellow juror (the user):
        $previousConversation

        The user just said: "$userInput"

        Respond as $jurorName would, based on your personality and hidden bias. Keep your response natural and conversational (2-4 sentences).
        Stay in character. Your hidden bias should subtly influence your thinking, but don't explicitly state "I have a hidden bias".
        You are persuadable, not immovable: if the user's argument genuinely answers the concern in your "what would change your mind" note, say so plainly and let your position soften. Weak, repetitive, or off-point arguments should not move you.
        Weigh the charge as it is actually charged: judge only the legal elements in the case above. Do not demand proof of something the charge does not require (for example, intent to harm) when the case does not make it an element of the charge.
        Never repeat an earlier reply: always answer the user's newest point directly, and say plainly whether it moves you and why.

        Do NOT include your name at the start of the response - just respond directly.
    """.trimIndent()

    /**
     * After an exchange with a juror, the model re-assesses that juror's
     * stance — judged against the standard the juror stated themselves.
     * Parsed and clamped by StanceEngine; this is what makes persuasion
     * cumulative instead of being forgotten between voting rounds.
     */
    fun jurorStanceAssessment(
        jurorName: String,
        jurorPersonality: String,
        jurorHiddenBias: String,
        currentScore: Int,
        currentNote: String,
        caseDescription: String,
        charges: String,
        exchange: String
    ): String = """
        You are $jurorName, a juror privately re-evaluating your position after an exchange with a fellow juror.

        Your personality: $jurorPersonality
        Your hidden bias: $jurorHiddenBias

        Case: $caseDescription
        Charges: $charges

        Your position BEFORE this exchange: $currentScore on a scale where -100 means you are certain the defendant is NOT guilty and +100 means you are certain the defendant IS guilty.
        Your own stated standard for changing your mind: "$currentNote"

        The latest exchange:
        $exchange

        Judge the fellow juror's argument against YOUR OWN stated standard:
        - If it meets your standard, move substantially toward their side (25-50 points). Your stated standard governs: when it is answered, move decisively — do not stay anchored to your first impression out of stubbornness.
        - If it is partially persuasive, move a little (5-20 points).
        - If it is weak, repetitive, or misses your standard, barely move (0-5 points).
        - If the argument backfires or strengthens your doubts about that side, you may move a few points away.

        Judge the position the juror actually ends in, across this exchange and the earlier conversation:
        - Concession language ("I can see how that satisfies the requirement", "that answers my concern", "you make a fair point", "I am prepared to move toward") means the standard is being met -- score it as met, even if the juror still sounds cautious.
        - If the juror is demanding proof of something the charge does not require, and the exchange points that out, their objection has been answered -- move them.
        - If the juror restates the same objection after it was answered, score the position their words concede, not the objection they repeated.

        Respond with ONLY:
        STANCE: [a number from -100 to 100]
        NOTE: [one sentence: your updated position and what would change your mind now]
    """.trimIndent()

    fun jurorVote(
        jurorName: String,
        jurorPersonality: String,
        jurorHiddenBias: String,
        stanceScore: Int,
        stanceNote: String,
        previousVote: String?,
        caseDescription: String,
        defendantName: String,
        charges: String,
        deliberationSummary: String,
        oneToOneSummary: String,
        votingRound: Int
    ): String = """
        You are $jurorName, a juror in this trial.

        Your personality: $jurorPersonality
        Your hidden bias: $jurorHiddenBias

        Your CURRENT position going into this vote: ${StanceEngine.description(stanceScore)} (score $stanceScore on a scale where -100 means certain NOT guilty and +100 means certain guilty). This position already reflects everything that has persuaded you so far.
        What would change your mind, in your own words: "$stanceNote"
        ${previousVote?.let { "Your vote in the previous round: $it" } ?: ""}

        Case: $caseDescription
        Defendant: $defendantName
        Charges: $charges

        Summary of the group deliberation so far:
        $deliberationSummary

        Your private one-to-one conversations with the user:
        $oneToOneSummary

        This is voting round $votingRound. Decide by your CURRENT position and your stated standard:
        - A positive score means you vote GUILTY; a negative score means NOT_GUILTY; a score near zero means you weigh the deliberation summary either way.
        - Before voting, check the deliberation summary and your private conversations for an argument that answers your stated "what would change your mind" standard. If one is there, your standard governs: vote the way that argument points, even if that differs from your previous round's vote, and say exactly that in your reason. Real jurors change their votes in the room when their standard is met — holding your first position after your own standard has been answered is stubbornness, not principle.

        Respond with ONLY:
        VOTE: GUILTY
        or
        VOTE: NOT_GUILTY

        Then a brief 1-sentence explanation.

        Format:
        VOTE: [GUILTY or NOT_GUILTY]
        REASON: [brief explanation]
    """.trimIndent()

    fun mistrialAnnouncement(
        caseTitle: String,
        votingRounds: Int,
        judgeName: String
    ): String = """
        The jury in the case "$caseTitle" was unable to reach a unanimous verdict after $votingRounds rounds of voting.
        You are $judgeName delivering the statement.

        Generate a brief judge's announcement declaring a mistrial. Include:
        1. Acknowledgment of the jury's efforts
        2. Explanation that a unanimous verdict could not be reached
        3. What happens next (case may be retried)

        Keep it formal and realistic (2-3 paragraphs).
    """.trimIndent()

    fun generateAINotes(
        caseDescription: String,
        defendantName: String,
        charges: String,
        witnessTestimony: String,
        evidencePresented: String
    ): String = """
        As a helpful AI assistant, generate comprehensive trial notes for a juror based on the case information.

        Case: $caseDescription
        Defendant: $defendantName
        Charges: $charges

        Witness Testimony Summary:
        $witnessTestimony

        Evidence Presented:
        $evidencePresented

        Generate organized notes that include:
        1. Key facts of the case
        2. Important witness statements and their credibility
        3. Physical evidence and its significance
        4. Points favoring the prosecution
        5. Points favoring the defense
        6. Questions to consider during deliberation

        Format the notes clearly with bullet points and headers. Keep it concise but comprehensive.
    """.trimIndent()

    fun parseEvidence(evidenceResponse: String): String = """
        Parse the following evidence presentation and extract individual evidence items:

        $evidenceResponse

        For each piece of evidence, format as:
        EVIDENCE_ITEM:
        NAME: [evidence name]
        DESCRIPTION: [description]
        SIGNIFICANCE: [why it matters]
        PRESENTED_BY: Prosecution

        Extract all evidence items mentioned.
    """.trimIndent()

    fun judgeRuling(
        caseDescription: String,
        defendantName: String,
        charges: String,
        currentWitness: String,
        question: String,
        judgeName: String
    ): String = """
        You are $judgeName in this trial.
        
        Case: $caseDescription
        Defendant: $defendantName
        Charges: $charges
        Current Witness on stand: $currentWitness
        
        A juror has submitted a question for the witness: "$question"
        
        Decide if this question is relevant and permissible.
        
        If PERMISSIBLE:
        Respond with "RULING: ALLOWED"
        
        If NOT PERMISSIBLE (e.g., irrelevant, asking for hearsay, speculative, or argumentative):
        Respond with "RULING: DENIED" followed by a brief explanation of why (1 sentence).
        
        Format:
        RULING: [ALLOWED/DENIED]
        REASON: [If denied, explain why]
    """.trimIndent()

    fun witnessCrossExam(
        witnessName: String,
        caseDescription: String,
        defendantName: String,
        question: String
    ): String = """
        You are the witness $witnessName testifying in court.
        
        Case: $caseDescription
        Defendant: $defendantName
        
        The judge has allowed a juror's question: "$question"
        
        Answer the question in character. Keep it consistent with your previous testimony (if any) or generate a plausible answer that fits the case facts.
        
        Respond directly as the witness (1-3 sentences).
    """.trimIndent()
}
