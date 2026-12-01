package com.charles.jurysim.ui.screens.simulation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.charles.jurysim.data.model.AIJuror
import com.charles.jurysim.data.model.Evidence
import com.charles.jurysim.data.model.JurorLeaning
import com.charles.jurysim.data.model.Message
import com.charles.jurysim.data.model.SimulationState
import com.charles.jurysim.data.model.TrialPhase
import com.charles.jurysim.data.model.VoteChoice
import com.charles.jurysim.data.llm.LlmEngine
import com.charles.jurysim.data.local.TrialSnapshot
import com.charles.jurysim.data.repository.CaseHistoryRepository
import com.charles.jurysim.data.repository.PreferencesRepository
import com.charles.jurysim.util.CaseFactory
import com.charles.jurysim.util.Constants
import com.charles.jurysim.util.ContentFilter
import com.charles.jurysim.util.ConversationContext
import com.charles.jurysim.util.PromptTemplates
import com.charles.jurysim.util.StanceEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.util.Log
import kotlin.text.MatchResult

class SimulationViewModel(
    private val llmEngine: LlmEngine,
    private val preferencesRepository: PreferencesRepository,
    private val caseHistoryRepository: CaseHistoryRepository
) : ViewModel() {
    private data class JudgeProfile(
        val name: String,
        val gender: String,
        val voiceSeed: Int
    )

    private val _state = MutableStateFlow(SimulationState())
    val state: StateFlow<SimulationState> = _state.asStateFlow()

    private val _restoreComplete = MutableStateFlow(false)

    /**
     * True once the saved-trial restore check has run. The navigation
     * guards wait for this before treating an empty state as "no case
     * in progress" â€” otherwise a process recreated mid-trial would
     * bounce to Home before the snapshot has a chance to land.
     */
    val restoreComplete: StateFlow<Boolean> = _restoreComplete.asStateFlow()

    private var voirDireQuestionCount = 0
    private var lastFailedOperation: (suspend () -> Unit)? = null

    /**
     * App-side charge selection (shuffle-bag over the allowlist). The
     * charge is chosen here â€” never by the model â€” so consecutive cases
     * actually vary instead of repeating the model's modal case.
     */
    private val chargeDeck = CaseFactory.ChargeDeck(PromptTemplates.ALLOWED_CHARGES)

    /** In-flight stance assessments; voting waits for these to settle. */
    private val stanceJobs = mutableListOf<Job>()

    /**
     * Serializes stance assessments per juror: two assessments of the
     * same juror must never overlap, or the later one's prompt is built
     * from a stance the earlier one is about to replace.
     */
    private val stanceMutexes = mutableMapOf<Int, Mutex>()

    /**
     * Guards [initialize] so a case is only ever requested once per
     * ViewModel instance. After process death (force-stop, or the system
     * killing the app behind an ad) the navigation back stack can be
     * restored onto a simulation screen backed by a FRESH ViewModel with
     * an empty state; IntroScreen re-calls [initialize] in that case, and
     * this flag keeps that self-heal from double-generating during the
     * normal Home â†’ Intro flow.
     */
    @Volatile private var caseRequested = false

    /** Jurors who have spoken at least once in this deliberation. */
    private val spokenJurorIds = mutableSetOf<Int>()

    /**
     * Jurors whose stance has been re-assessed at least once this
     * deliberation. A juror who never speaks is never a "speaker" in a
     * generated reply, so without this tracking they would vote their
     * initial leaning in every round no matter what was argued â€” one
     * silent juror single-handedly blocked unanimity in testing.
     * collectVotes() runs a catch-up assessment for anyone missing here
     * before votes are cast.
     */
    private val assessedJurorIds = mutableSetOf<Int>()

    /** Round-robin cursor for assessing one quiet juror per exchange. */
    private var quietAssessmentCursor = 0

    private var jurorProfile: com.charles.jurysim.data.model.JurorProfile? = null
    private var trialMessages: List<Message> = emptyList()
    private var judgeProfile: JudgeProfile? = null

    init {
        viewModelScope.launch {
            preferencesRepository.ttsEnabled.collectLatest { enabled ->
                _state.value = _state.value.copy(ttsEnabled = enabled)
            }
        }
        viewModelScope.launch {
            restoreSnapshot()
            persistSnapshots()
        }
    }

    /**
     * Reloads an in-progress trial saved by [persistSnapshots] before
     * the process died (force-stop, or the system killing the app
     * behind a full-screen ad). Before this existed, a process death
     * during deliberation lost the whole trial: the navigation guards
     * found an empty state and bounced the user to Home, and the case
     * never even reached Case History. With the snapshot, the restored
     * back stack lands back in the same phase â€” including mid-
     * deliberation â€” with juror stances and conversations intact.
     */
    private suspend fun restoreSnapshot() {
        try {
            val json = preferencesRepository.loadTrialSnapshot()
            if (json != null && !caseRequested && _state.value.caseTitle.isBlank()) {
                val snapshot = TrialSnapshot.decode(json)
                if (snapshot != null && snapshot.state.caseTitle.isNotBlank()) {
                    jurorProfile = preferencesRepository.getJurorProfile()
                    trialMessages = snapshot.trialMessages
                    spokenJurorIds.addAll(snapshot.spokenJurorIds)
                    assessedJurorIds.addAll(snapshot.assessedJurorIds)
                    quietAssessmentCursor = snapshot.quietAssessmentCursor
                    voirDireQuestionCount = snapshot.voirDireQuestionCount
                    if (snapshot.state.judgeName.isNotBlank()) {
                        judgeProfile = JudgeProfile(
                            name = snapshot.state.judgeName,
                            gender = snapshot.state.judgeGender,
                            voiceSeed = snapshot.state.judgeVoiceSeed
                        )
                    }
                    _state.value = snapshot.state
                    caseRequested = true
                }
            }
        } catch (e: Exception) {
            // A corrupt snapshot must never block a fresh start.
        } finally {
            _restoreComplete.value = true
        }
    }

    /**
     * Saves the in-progress trial after every state change so
     * [restoreSnapshot] can rebuild it after process death. Transient
     * fields are normalized on save: a kill mid-generation restores to
     * a stable, non-loading state the player can continue, and a kill
     * mid-vote restores with no ballot pending (the round is simply
     * voted again). The snapshot is cleared once a verdict is reached
     * â€” from then on Case History is the record â€” and whenever there
     * is no live case.
     */
    private suspend fun persistSnapshots() {
        _state.collect { state ->
            val live = state.caseTitle.isNotBlank() &&
                state.currentPhase != TrialPhase.VERDICT
            if (live) {
                val snapshot = TrialSnapshot(
                    state = state.copy(
                        isLoading = false,
                        error = null,
                        isVotingPhase = false,
                        awaitingUserVote = false
                    ),
                    spokenJurorIds = spokenJurorIds.toList(),
                    assessedJurorIds = assessedJurorIds.toList(),
                    quietAssessmentCursor = quietAssessmentCursor,
                    voirDireQuestionCount = voirDireQuestionCount,
                    trialMessages = trialMessages
                )
                preferencesRepository.saveTrialSnapshot(TrialSnapshot.encode(snapshot))
            } else {
                preferencesRepository.saveTrialSnapshot(null)
            }
        }
    }

    /**
     * Single choke point for ALL model generation in the simulation.
     *
     * 1. Appends [PromptTemplates.CONSTRAINT_BLOCK] to the prompt (the
     *    engine also carries the same rules as its system instruction).
     * 2. Runs the raw output through [ContentFilter.sanitize] so slurs
     *    and strong profanity can never reach the UI, case history, or
     *    TTS â€” even if the model ignores its instructions.
     */
    private suspend fun generateChecked(prompt: String): Result<String> {
        // Final safety net: no prompt may ever approach the model's
        // 4,096-token input limit (see ConversationContext). Call sites
        // budget their histories properly; this only fires if some
        // surface still slips an oversized prompt through, degrading to
        // a condensed prompt instead of the native token error that
        // used to kill deliberations outright.
        val bounded = ConversationContext.fitPrompt(prompt)
        val constrained = bounded.trimEnd() + "\n\n" + PromptTemplates.CONSTRAINT_BLOCK
        return llmEngine.generate(constrained).mapCatching { raw ->
            ContentFilter.sanitize(raw)
        }
    }

    /**
     * Renders a message list as a token-budgeted conversation history
     * (recent turns in full, older turns as a condensed digest â€” see
     * ConversationContext).
     */
    private fun historyText(
        messages: List<Message>,
        maxTokens: Int,
        speaker: (Message) -> String
    ): String = ConversationContext.buildHistory(
        lines = messages.map { "${speaker(it)}: ${it.content}" },
        maxTokens = maxTokens
    )

    /**
     * Records a user report against an AI-generated [message] (long-press
     * "Report this content" in the chat UI). The flag is stored locally
     * in DataStore; nothing is transmitted by the app itself. The UI also
     * offers a pre-filled email to the developer after reporting.
     */
    fun reportMessage(message: Message) {
        viewModelScope.launch {
            preferencesRepository.recordContentReport(
                speaker = message.speaker ?: "AI",
                content = message.content
            )
        }
    }

    fun initialize() {
        if (caseRequested) return
        caseRequested = true
        viewModelScope.launch {
            jurorProfile = preferencesRepository.getJurorProfile()
            generateCase()
        }
    }

    private suspend fun generateCase() {
        judgeProfile = createJudgeProfile()
        _state.value = _state.value.copy(
            isLoading = true,
            currentPhase = TrialPhase.INTRO,
            judgeName = judgeProfile?.name.orEmpty(),
            judgeGender = judgeProfile?.gender ?: "UNKNOWN",
            judgeVoiceSeed = judgeProfile?.voiceSeed ?: 0
        )

        // The app picks the charge and scenario seeds; the model only
        // writes the case around them (see CaseFactory).
        val charge = chargeDeck.next()
        val setting = CaseFactory.randomSetting()
        val defendantContext = CaseFactory.randomDefendantContext()

        val prompt = PromptTemplates.generateCase(charge, setting, defendantContext)
        val result = generateChecked(prompt)

        result.fold(
            onSuccess = { response ->
                parseCase(response)
            },
            onFailure = { error ->
                lastFailedOperation = { generateCase() }
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
                return
            }
        )

        if (!CaseFactory.matchesCharge(_state.value.charges, charge)) {
            // The model drifted from the assigned charge: regenerate once
            // with the same fixed facts, and if it still drifts, keep the
            // generated story but label it with the assigned charge (the
            // story was written under the constraint).
            val retry = generateChecked(prompt)
            retry.onSuccess { retryResponse -> parseCase(retryResponse) }
            if (!CaseFactory.matchesCharge(_state.value.charges, charge)) {
                _state.value = _state.value.copy(charges = charge)
            }
        }
    }

    private fun parseCase(response: String) {
        val caseTitle = response.substringAfter("CASE_TITLE:").substringBefore("DEFENDANT:").trim()
        val defendant = response.substringAfter("DEFENDANT:").substringBefore("CHARGES:").trim()
        val charges = response.substringAfter("CHARGES:").substringBefore("DESCRIPTION:").trim()
        val description = response.substringAfter("DESCRIPTION:").substringBefore("EVIDENCE:").trim()

        _state.value = _state.value.copy(
            caseTitle = caseTitle,
            defendantName = defendant,
            charges = charges,
            caseDescription = description,
            isLoading = false
        )
    }

    fun startVoirDire() {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.VOIR_DIRE,
                messages = emptyList(),
                isLoading = true
            )

            val profile = jurorProfile ?: com.charles.jurysim.data.model.JurorProfile()

            val prompt = PromptTemplates.voirDireIntro(
                caseTitle = _state.value.caseTitle,
                charges = _state.value.charges,
                judgeName = getJudgeName(),
                jurorName = profile.name.ifBlank { "Potential Juror" },
                jurorOccupation = profile.occupation.ifBlank { "Not specified" },
                jurorAge = profile.age,
                hasLegalExperience = profile.hasLegalExperience
            )

            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val message = Message(
                    content = response,
                    isUser = false,
                    speaker = getJudgeDisplaySpeaker()
                )
                _state.value = _state.value.copy(
                    messages = _state.value.messages + message,
                    isLoading = false
                )
                voirDireQuestionCount = 1
            }.onFailure { error ->
                lastFailedOperation = {
                    startVoirDire()
                }
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    fun respondToVoirDire(userResponse: String) {
        viewModelScope.launch {
            if (_state.value.isJurySelected || _state.value.isJuryDismissed || _state.value.isCaseClosed) {
                return@launch
            }

            val userMessage = Message(content = userResponse, isUser = true)
            _state.value = _state.value.copy(
                messages = _state.value.messages + userMessage,
                isLoading = true
            )

            val conversation = historyText(_state.value.messages, HISTORY_TOKENS_VOIR_DIRE) {
                if (it.isUser) "Potential Juror" else it.speaker ?: "Judge"
            }

            val prompt = PromptTemplates.voirDireQuestion(
                previousConversation = conversation,
                judgeName = getJudgeName()
            )
            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val message = Message(
                    content = response,
                    isUser = false,
                    speaker = getJudgeDisplaySpeaker()
                )

                val updatedMessages = _state.value.messages + message

                // Check if selected or dismissed
                val isSelected = response.contains("SELECTED:", ignoreCase = true)
                val isDismissed = response.contains("DISMISSED:", ignoreCase = true)

                // Extract reasons if provided
                val acceptanceReason = if (isSelected) {
                    response.substringAfter("SELECTED:", "").trim().ifBlank {
                        "The court believes you will be a fair and impartial juror for this case."
                    }
                } else ""

                val dismissalReason = if (isDismissed) {
                    response.substringAfter("DISMISSED:", "").trim().ifBlank {
                        "Based on your responses during voir dire, the attorneys decided to exercise a peremptory challenge."
                    }
                } else ""

                _state.value = _state.value.copy(
                    messages = updatedMessages,
                    isLoading = false,
                    isJurySelected = isSelected,
                    isJuryDismissed = isDismissed,
                    isCaseClosed = isDismissed,
                    juryAcceptanceReason = acceptanceReason,
                    juryDismissalReason = dismissalReason
                )

                if (isSelected) {
                    voirDireQuestionCount = 0
                } else if (isDismissed) {
                    // Don't auto-generate new case, let JuryDismissedScreen handle it
                }

                voirDireQuestionCount++
            }.onFailure { error ->
                lastFailedOperation = {
                    respondToVoirDire(userResponse)
                }
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    fun startOpeningStatements() {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.OPENING_STATEMENTS,
                messages = emptyList(),
                isLoading = true
            )

            // Prosecution opening
            val prosecutionPrompt = PromptTemplates.openingStatement(
                side = "Prosecution",
                caseDescription = _state.value.caseDescription,
                charges = _state.value.charges,
                defendantName = _state.value.defendantName
            )

            // Defense opening
            val defensePrompt = PromptTemplates.openingStatement(
                side = "Defense",
                caseDescription = _state.value.caseDescription,
                charges = _state.value.charges,
                defendantName = _state.value.defendantName
            )

            try {
                // Run generations in parallel to save time
                val prosecutionDeferred = async { generateChecked(prosecutionPrompt) }
                val defenseDeferred = async { generateChecked(defensePrompt) }

                val prosecutionResult = prosecutionDeferred.await()
                val defenseResult = defenseDeferred.await()

                val newMessages = mutableListOf<Message>()

                prosecutionResult.onSuccess { response ->
                    newMessages.add(Message(content = response, isUser = false, speaker = "Prosecutor"))
                }.onFailure {
                    // Log error but continue if possible?
                }

                defenseResult.onSuccess { response ->
                    newMessages.add(Message(content = response, isUser = false, speaker = "Defense Attorney"))
                }

                if (newMessages.isEmpty()) {
                    val error = prosecutionResult.exceptionOrNull()?.message ?: defenseResult.exceptionOrNull()?.message ?: "Failed to generate statements"
                    _state.value = _state.value.copy(
                        isLoading = false,
                        error = error
                    )
                } else {
                    _state.value = _state.value.copy(
                        messages = newMessages,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = e.message
                )
            }
        }
    }

    fun startWitnessTestimony() {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.WITNESS_TESTIMONY,
                currentWitnessIndex = 0,
                totalWitnesses = Constants.TOTAL_PROSECUTION_WITNESSES + Constants.TOTAL_DEFENSE_WITNESSES,
                isLoading = true
            )

            presentNextWitness()
        }
    }

    private suspend fun presentNextWitness() {
        val currentIndex = _state.value.currentWitnessIndex
        val totalWitnesses = _state.value.totalWitnesses

        if (currentIndex >= totalWitnesses) {
            _state.value = _state.value.copy(isLoading = false)
            return
        }

        val side = if (currentIndex < Constants.TOTAL_PROSECUTION_WITNESSES) "Prosecution" else "Defense"
        val witnessNumber = if (side == "Prosecution") currentIndex + 1 else currentIndex - Constants.TOTAL_PROSECUTION_WITNESSES + 1
        val totalForSide = if (side == "Prosecution") Constants.TOTAL_PROSECUTION_WITNESSES else Constants.TOTAL_DEFENSE_WITNESSES

        val prompt = PromptTemplates.generateWitness(
            witnessNumber = witnessNumber,
            totalWitnesses = totalForSide,
            side = side,
            caseDescription = _state.value.caseDescription,
            defendantName = _state.value.defendantName
        )

        val result = generateChecked(prompt)

        result.onSuccess { response ->
            val witnessName = response.substringAfter("WITNESS:").substringBefore("TESTIMONY:").trim()
            val testimony = response.substringAfter("TESTIMONY:").trim()

            val message = Message(
                content = "$witnessName takes the stand.\n\n$testimony",
                isUser = false,
                speaker = "$side Witness"
            )

            // Auto-tag Witness
            addFact(com.charles.jurysim.data.model.Fact(
                id = "WIT_${currentIndex + 1}",
                type = com.charles.jurysim.data.model.FactType.PERSON,
                title = witnessName,
                description = "Witness for the $side",
                source = "Witness Testimony"
            ))

            _state.value = _state.value.copy(
                messages = _state.value.messages + message,
                currentWitnessIndex = currentIndex + 1,
                isLoading = false
            )
        }.onFailure { error ->
            _state.value = _state.value.copy(
                isLoading = false,
                error = error.message
            )
        }
    }

    fun startEvidencePresentation() {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.EVIDENCE_PRESENTATION,
                isLoading = true
            )

            val prompt = PromptTemplates.presentEvidence(
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName
            )

            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val message = Message(
                    content = response,
                    isUser = false,
                    speaker = "Prosecutor"
                )
                
                parseAndStoreEvidence(response)
                
                _state.value = _state.value.copy(
                    messages = _state.value.messages + message,
                    isLoading = false
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    fun startClosingArguments() {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.CLOSING_ARGUMENTS,
                isLoading = true
            )

            // Prosecution closing
            val prosecutionPrompt = PromptTemplates.closingArgument(
                side = "Prosecution",
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges
            )

            // Defense closing
            val defensePrompt = PromptTemplates.closingArgument(
                side = "Defense",
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges
            )

            try {
                // Run generations in parallel
                val prosecutionDeferred = async { generateChecked(prosecutionPrompt) }
                val defenseDeferred = async { generateChecked(defensePrompt) }

                val prosecutionResult = prosecutionDeferred.await()
                val defenseResult = defenseDeferred.await()

                val newMessages = mutableListOf<Message>()

                prosecutionResult.onSuccess { response ->
                    newMessages.add(Message(content = response, isUser = false, speaker = "Prosecutor"))
                }

                defenseResult.onSuccess { response ->
                    newMessages.add(Message(content = response, isUser = false, speaker = "Defense Attorney"))
                }

                if (newMessages.isEmpty()) {
                    val error = prosecutionResult.exceptionOrNull()?.message ?: defenseResult.exceptionOrNull()?.message ?: "Failed to generate closing arguments"
                    _state.value = _state.value.copy(
                        isLoading = false,
                        error = error
                    )
                } else {
                    _state.value = _state.value.copy(
                        messages = _state.value.messages + newMessages,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = e.message
                )
            }
        }
    }

    fun startDeliberation() {
        viewModelScope.launch {
            spokenJurorIds.clear()
            assessedJurorIds.clear()
            quietAssessmentCursor = 0
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.DELIBERATION,
                messages = emptyList(),
                isLoading = true
            )

            val prompt = PromptTemplates.deliberationStart(
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges,
                jurors = _state.value.aiJurors
            )

            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val message = Message(
                    content = response,
                    isUser = false,
                    speaker = "Jury Room"
                )
                _state.value = _state.value.copy(
                    messages = _state.value.messages + message,
                    isLoading = false
                )
                markDeliberationSpeakers(response)
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    /** Records which jurors spoke in a generated jury-room reply. */
    private fun markDeliberationSpeakers(response: String) {
        val jurorsByName = _state.value.aiJurors.associateBy { it.name }
        response.lineSequence().forEach { line ->
            val speaker = line.substringBefore(":", "").trim()
            jurorsByName[speaker]?.let { spokenJurorIds.add(it.id) }
        }
    }

    fun contributeToDeliberation(userInput: String) {
        viewModelScope.launch {
            val userMessage = Message(content = userInput, isUser = true, speaker = "You")
            _state.value = _state.value.copy(
                messages = _state.value.messages + userMessage,
                isLoading = true
            )

            val conversation = historyText(_state.value.messages, HISTORY_TOKENS_DELIBERATION) {
                it.speaker ?: if (it.isUser) "User" else "Other"
            }

            val prompt = PromptTemplates.deliberationResponse(
                conversation = conversation,
                userInput = userInput,
                jurors = _state.value.aiJurors,
                quietJurors = _state.value.aiJurors
                    .filter { it.id !in spokenJurorIds }
                    .map { it.name }
            )
            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val message = Message(
                    content = response,
                    isUser = false,
                    speaker = "Jury Room"
                )
                _state.value = _state.value.copy(
                    messages = _state.value.messages + message,
                    isLoading = false
                )
                assessDeliberationSpeakers(userInput, response)
            }.onFailure { error ->
                lastFailedOperation = {
                    // Remove the user message we just added since we're going to retry
                    val messagesWithoutLast = _state.value.messages.dropLast(1)
                    _state.value = _state.value.copy(messages = messagesWithoutLast)
                    contributeToDeliberation(userInput)
                }
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    fun proceedToVerdict() {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.VERDICT,
                isLoading = true
            )

            val conversation = historyText(_state.value.messages, HISTORY_TOKENS_FINAL_VERDICT) {
                it.speaker ?: if (it.isUser) "User" else "Other"
            }

            val prompt = PromptTemplates.finalVerdict(conversation)
            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val verdict = if (response.contains("VERDICT: GUILTY", ignoreCase = true)) {
                    "GUILTY"
                } else {
                    "NOT GUILTY"
                }

                val reasoning = response.substringAfter("REASONING:", "").trim()
                val message = Message(
                    content = reasoning,
                    isUser = false,
                    speaker = "Jury"
                )

                _state.value = _state.value.copy(
                    verdict = verdict,
                    messages = _state.value.messages + message,
                    isLoading = false
                )

                // Save case to history
                viewModelScope.launch {
                    caseHistoryRepository.saveCase(
                        caseTitle = _state.value.caseTitle,
                        defendantName = _state.value.defendantName,
                        charges = _state.value.charges,
                        caseDescription = _state.value.caseDescription,
                        verdict = verdict,
                        wasJurySelected = _state.value.isJurySelected,
                        modelUsed = Constants.LITERTLM_MODEL_DISPLAY_NAME
                    )
                }
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    fun proceedToNextPhase() {
        when (_state.value.currentPhase) {
            TrialPhase.OPENING_STATEMENTS -> {
                if (_state.value.currentWitnessIndex < _state.value.totalWitnesses) {
                    viewModelScope.launch {
                        _state.value = _state.value.copy(isLoading = true)
                        presentNextWitness()
                    }
                } else {
                    startWitnessTestimony()
                }
            }
            TrialPhase.WITNESS_TESTIMONY -> {
                if (_state.value.currentWitnessIndex < _state.value.totalWitnesses) {
                    viewModelScope.launch {
                        _state.value = _state.value.copy(isLoading = true)
                        presentNextWitness()
                    }
                } else {
                    startEvidencePresentation()
                }
            }
            TrialPhase.EVIDENCE_PRESENTATION -> startClosingArguments()
            TrialPhase.CLOSING_ARGUMENTS -> startDeliberation()
            else -> {}
        }
    }

    fun updateNotes(notes: String) {
        _state.value = _state.value.copy(notes = notes)
    }

    fun retryLastOperation() {
        viewModelScope.launch {
            _state.value = _state.value.copy(error = null)
            lastFailedOperation?.invoke()
            lastFailedOperation = null
        }
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun reset() {
        _state.value = SimulationState()
        voirDireQuestionCount = 0
        lastFailedOperation = null
        trialMessages = emptyList()
        caseRequested = false
        spokenJurorIds.clear()
        assessedJurorIds.clear()
        quietAssessmentCursor = 0
        initialize()
    }

    // Generate AI jurors when jury is selected
    fun generateAIJurors() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true)

            val prompt = PromptTemplates.generateAIJurors()
            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val jurors = parseJurors(response)
                _state.value = _state.value.copy(
                    aiJurors = jurors,
                    isLoading = false
                )
            }.onFailure { error ->
                // Create default jurors if generation fails
                val defaultJurors = createDefaultJurors()
                _state.value = _state.value.copy(
                    aiJurors = defaultJurors,
                    isLoading = false,
                    error = "Using default jurors: ${error.message}"
                )
            }
        }
    }

    private fun parseJurors(response: String): List<AIJuror> = JurorParsing.parseJurors(response)

    private fun createDefaultJurors(): List<AIJuror> = JurorParsing.defaultJurors()

    // Chat with individual juror
    fun chatWithJuror(jurorId: Int, userInput: String) {
        viewModelScope.launch {
            val juror = _state.value.aiJurors.find { it.id == jurorId } ?: return@launch

            val userMessage = Message(content = userInput, isUser = true, speaker = "You")
            val currentConversation = _state.value.jurorConversations[jurorId] ?: emptyList()
            val updatedConversation = currentConversation + userMessage

            _state.value = _state.value.copy(
                jurorConversations = _state.value.jurorConversations + (jurorId to updatedConversation),
                currentJurorChatId = jurorId,
                isLoading = true
            )

            val conversationText = historyText(updatedConversation, HISTORY_TOKENS_JUROR_CHAT) {
                if (it.isUser) "You" else juror.name
            }

            val prompt = PromptTemplates.individualJurorChat(
                jurorName = juror.name,
                jurorOccupation = juror.occupation,
                jurorPersonality = juror.personality,
                jurorHiddenBias = juror.hiddenBias,
                jurorStance = StanceEngine.description(juror.stanceScore),
                jurorStanceNote = juror.stanceNote,
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges,
                previousConversation = conversationText,
                userInput = userInput
            )

            var result = generateChecked(prompt)

            // Degenerate-generation guard: if the juror answered with a
            // near-verbatim repeat of their previous reply (observed on
            // device in round 3: the same hedged paragraph returned for
            // two different on-point arguments), the exchange cannot move
            // them -- regenerate once with an explicit instruction to
            // answer the new point instead of restating the old one.
            val firstResponse = result.getOrNull()
            val previousReply = currentConversation.lastOrNull { !it.isUser }?.content
            if (firstResponse != null && previousReply != null &&
                StanceEngine.isRepeatReply(previousReply, firstResponse)
            ) {
                Log.d(TAG, "chat juror=${juror.name} repeat-reply detected; regenerating")
                val retry = generateChecked(
                    prompt + "\n\nIMPORTANT: your previous reply in this conversation said almost exactly that. Do NOT repeat it. Answer the user's newest point directly, and state plainly whether it changes your position and why."
                )
                if (retry.isSuccess) result = retry
            }
            Log.d(TAG, "chat juror=${juror.name} score=${juror.stanceScore} reply=${result.getOrNull()?.take(120)}")

            result.onSuccess { response ->
                val jurorMessage = Message(
                    content = response.trim(),
                    isUser = false,
                    speaker = juror.name
                )
                val finalConversation = updatedConversation + jurorMessage
                _state.value = _state.value.copy(
                    jurorConversations = _state.value.jurorConversations + (jurorId to finalConversation),
                    isLoading = false
                )
                // Persuasion is stateful: fold this exchange into the
                // juror's tracked stance so it survives to the vote.
                assessJurorStance(
                    jurorId,
                    "You: $userInput\n${juror.name}: ${response.trim()}"
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = error.message
                )
            }
        }
    }

    fun setCurrentJurorChat(jurorId: Int) {
        _state.value = _state.value.copy(currentJurorChatId = jurorId)
    }

    /**
     * Re-assesses one juror's stance after an exchange, judged against the
     * standard that juror stated themselves (see StanceEngine). Runs as a
     * tracked background job; collectVotes() waits for these to settle so
     * a vote never races a persuasion update.
     */
    private fun assessJurorStance(jurorId: Int, exchange: String) {
        assessedJurorIds.add(jurorId)
        val job = viewModelScope.launch { assessJurorStanceNow(jurorId, exchange) }
        stanceJobs.add(job)
    }

    /** The stance re-assessment itself; see [assessJurorStance]. */
    private suspend fun assessJurorStanceNow(jurorId: Int, exchange: String) {
        val mutex = stanceMutexes.getOrPut(jurorId) { Mutex() }
        mutex.withLock {
            val juror = _state.value.aiJurors.find { it.id == jurorId } ?: return
            val baseScore = juror.stanceScore
            // Give the assessor the juror's recent private conversation
            // (excluding the latest exchange, which is passed separately)
            // so cumulative concessions register instead of each exchange
            // being judged in isolation.
            val earlierConversation = _state.value.jurorConversations[jurorId]
                ?.dropLast(2)
                ?.takeIf { it.isNotEmpty() }
                ?.let { earlier ->
                    historyText(earlier, HISTORY_TOKENS_ASSESSMENT_CONTEXT) {
                        if (it.isUser) "You" else juror.name
                    }
                }
            val fullExchange = if (earlierConversation.isNullOrBlank()) {
                exchange
            } else {
                "Earlier private conversation with the user:\n$earlierConversation\n\nThe latest exchange:\n$exchange"
            }
            val prompt = PromptTemplates.jurorStanceAssessment(
                jurorName = juror.name,
                jurorPersonality = juror.personality,
                jurorHiddenBias = juror.hiddenBias,
                currentScore = baseScore,
                currentNote = juror.stanceNote,
                caseDescription = _state.value.caseDescription,
                charges = _state.value.charges,
                exchange = fullExchange
            )
            generateChecked(prompt).onSuccess { response ->
                val parsed = StanceEngine.parseAssessment(response)
                if (parsed == null) {
                    Log.d(TAG, "assess juror=${juror.name} UNPARSEABLE response: ${response.take(200)}")
                    return@onSuccess
                }
                val (assessed, note) = parsed
                // Apply the assessment as a DELTA against the juror's
                // CURRENT score, not the score captured when this job
                // started: assessments run in the background while the
                // player keeps persuading, and writing back a stale
                // absolute score erased concurrent movement -- a
                // persuaded juror's stance froze, and their vote froze
                // with it.
                val current = _state.value.aiJurors.find { it.id == jurorId } ?: return@onSuccess
                val delta = StanceEngine.assessmentDelta(baseScore, assessed)
                val newScore = StanceEngine.applyDelta(current.stanceScore, delta)
                Log.d(TAG, "assess juror=${juror.name} base=$baseScore assessed=$assessed delta=$delta current=${current.stanceScore} -> $newScore note=$note")
                updateJurorStance(
                    jurorId = jurorId,
                    score = newScore,
                    note = note.ifBlank { current.stanceNote }
                )
            }
        }
    }

    private fun updateJurorStance(jurorId: Int, score: Int, note: String) {
        _state.value = _state.value.copy(
            aiJurors = _state.value.aiJurors.map { juror ->
                if (juror.id == jurorId) {
                    juror.apply {
                        stanceScore = score
                        stanceNote = note
                    }
                } else {
                    juror
                }
            }
        )
    }

    /**
     * After a group deliberation exchange, re-assess the jurors who spoke
     * in the generated reply â€” they are the ones reacting to the player's
     * argument â€” against the FULL exchange (the player's argument plus
     * everything the room said back, so concessions by other jurors can
     * move a speaker too).
     *
     * Also re-assesses ONE juror who did not speak, rotating through the
     * panel: a juror who stays silent still hears every argument, and if
     * they are never assessed they vote their initial leaning forever.
     */
    private fun assessDeliberationSpeakers(userInput: String, response: String) {
        markDeliberationSpeakers(response)
        val exchange = "You (in the jury room): $userInput\n$response"
        val jurorsByName = _state.value.aiJurors.associateBy { it.name }
        val speakerNames = mutableSetOf<String>()
        response.lineSequence().forEach { line ->
            val speaker = line.substringBefore(":", "").trim()
            if (speaker in jurorsByName) speakerNames.add(speaker)
        }
        val speakerIds = speakerNames.take(3).mapNotNull { jurorsByName[it]?.id }
        speakerIds.forEach { assessJurorStance(it, exchange) }

        val panel = _state.value.aiJurors
        if (panel.isNotEmpty()) {
            val quiet = (0 until panel.size)
                .map { panel[(quietAssessmentCursor + it) % panel.size] }
                .firstOrNull { it.id !in speakerIds }
            if (quiet != null) {
                quietAssessmentCursor = (panel.indexOf(quiet) + 1) % panel.size
                assessJurorStance(quiet.id, exchange)
            }
        }
    }

    // Start voting process
    fun startVoting() {
        viewModelScope.launch {
            // A ballot from the previous collection is still waiting for
            // the player â€” never stack a second round on top of it.
            if (_state.value.awaitingUserVote) return@launch
            _state.value = _state.value.copy(
                isVotingPhase = true,
                currentVotingRound = _state.value.currentVotingRound + 1,
                isLoading = true
            )

            collectVotes()
        }
    }

    private suspend fun collectVotes() {
        // Let any in-flight persuasion updates land before votes are cast.
        stanceJobs.toList().forEach { it.join() }
        stanceJobs.clear()

        // Catch-up: a juror who was never assessed this deliberation
        // (typically one who never spoke) still heard the player's
        // arguments. Judge those arguments against their stated standard
        // once, now, so their vote reflects the deliberation instead of
        // only their initial leaning.
        val neverAssessed = _state.value.aiJurors.filter { it.id !in assessedJurorIds }
        if (neverAssessed.isNotEmpty()) {
            val userArguments = historyText(
                _state.value.messages.filter { it.isUser },
                HISTORY_TOKENS_CATCH_UP
            ) { "You (in the jury room)" }
            val exchange = "The jury has been deliberating. " +
                "The arguments the user has made in the jury room so far:\n$userArguments"
            neverAssessed.forEach { juror ->
                assessedJurorIds.add(juror.id)
                assessJurorStanceNow(juror.id, exchange)
            }
        }

        val votes = mutableMapOf<Int, VoteChoice>()
        val deliberationSummary = historyText(_state.value.messages, HISTORY_TOKENS_VOTE_SUMMARY) {
            it.speaker ?: "Unknown"
        }

        for (juror in _state.value.aiJurors) {
            // The tracked stance is the source of truth. Once persuasion
            // has moved a juror decisively, their vote follows the stance
            // they hold NOW â€” including concessions made in 1-to-1 chat â€”
            // instead of being re-derived by the model from personality,
            // bias and their initial leaning, which is what left holdouts
            // voting their first impression in every round and made
            // unanimous verdicts unreachable. Only a genuinely undecided
            // juror's vote is role-played by the model.
            val stanceVote = StanceEngine.voteForScore(juror.stanceScore)
            Log.d(TAG, "vote juror=${juror.name} score=${juror.stanceScore} stanceVote=$stanceVote prevVote=${juror.currentVote}")
            if (stanceVote != null) {
                votes[juror.id] = stanceVote
            } else {
                val oneToOne = _state.value.jurorConversations[juror.id]
                    ?.let { conversation ->
                        historyText(conversation, HISTORY_TOKENS_VOTE_ONE_TO_ONE) {
                            if (it.isUser) "You" else juror.name
                        }
                    }
                    ?.takeIf { it.isNotBlank() }
                    ?: "None â€” you have not spoken privately with the user."

                val prompt = PromptTemplates.jurorVote(
                    jurorName = juror.name,
                    jurorPersonality = juror.personality,
                    jurorHiddenBias = juror.hiddenBias,
                    stanceScore = juror.stanceScore,
                    stanceNote = juror.stanceNote,
                    previousVote = juror.currentVote?.name,
                    caseDescription = _state.value.caseDescription,
                    defendantName = _state.value.defendantName,
                    charges = _state.value.charges,
                    deliberationSummary = deliberationSummary,
                    oneToOneSummary = oneToOne,
                    votingRound = _state.value.currentVotingRound
                )

                val result = generateChecked(prompt)
                result.onSuccess { response ->
                    // Parse the VOTE: line itself. The old whole-response
                    // substring check flipped genuine GUILTY votes whose
                    // one-sentence reason happened to contain the words
                    // "not guilty" (e.g. "I no longer believe he is NOT
                    // GUILTY of the charge as charged").
                    val vote = StanceEngine.parseVote(response)
                        ?: if (response.contains("VOTE: GUILTY", ignoreCase = true) &&
                            !response.contains("NOT_GUILTY", ignoreCase = true) &&
                            !response.contains("NOT GUILTY", ignoreCase = true)
                        ) {
                            VoteChoice.GUILTY
                        } else {
                            VoteChoice.NOT_GUILTY
                        }
                    Log.d(TAG, "vote juror=${juror.name} modelVote=$vote raw=${response.lineSequence().firstOrNull()}")
                    votes[juror.id] = vote
                }.onFailure {
                    // Fall back to the direction of the juror's tracked
                    // stance, then their initial leaning, if the vote
                    // generation fails for an undecided juror.
                    votes[juror.id] = when {
                        juror.stanceScore > 0 -> VoteChoice.GUILTY
                        juror.stanceScore < 0 -> VoteChoice.NOT_GUILTY
                        else -> when (juror.initialLeaning) {
                            JurorLeaning.LEANING_GUILTY -> VoteChoice.GUILTY
                            JurorLeaning.LEANING_NOT_GUILTY -> VoteChoice.NOT_GUILTY
                            JurorLeaning.UNDECIDED -> if (Math.random() > 0.5) VoteChoice.GUILTY else VoteChoice.NOT_GUILTY
                        }
                    }
                }
            }

            // Persist the vote and keep the juror's stance consistent
            // with it, so the next round starts from where they landed.
            val castVote = votes[juror.id]
            if (castVote != null) {
                updateJurorStance(
                    jurorId = juror.id,
                    score = StanceEngine.anchorAfterVote(juror.stanceScore, castVote),
                    note = juror.stanceNote
                )
                _state.value = _state.value.copy(
                    aiJurors = _state.value.aiJurors.map {
                        if (it.id == juror.id) it.apply { currentVote = castVote } else it
                    }
                )
            }
        }

        Log.d(TAG, "tally round=${_state.value.currentVotingRound} guilty=${votes.values.count { it == VoteChoice.GUILTY }} notGuilty=${votes.values.count { it == VoteChoice.NOT_GUILTY }}")

        // The AI votes are in, but the round is NOT resolved yet: the
        // player's own ballot is part of the round, so the verdict is
        // only checked in submitUserVote() once they have cast it. This
        // matters most in the final round â€” resolving here declared a
        // mistrial before the player ever saw the ballot dialog.
        _state.value = _state.value.copy(
            lastVoteResults = votes,
            isLoading = false,
            awaitingUserVote = true
        )
    }

    fun submitUserVote(vote: VoteChoice) {
        val updatedVotes = _state.value.lastVoteResults.toMutableMap()
        updatedVotes[0] = vote // User is juror 0

        _state.value = _state.value.copy(lastVoteResults = updatedVotes, awaitingUserVote = false)
        checkVerdictResult(updatedVotes)
    }

    private fun checkVerdictResult(votes: Map<Int, VoteChoice>) {
        val decision = VerdictResolver.resolve(
            votes = votes,
            currentRound = _state.value.currentVotingRound,
            maxRounds = _state.value.maxVotingRounds
        )

        when (decision) {
            is VerdictDecision.Unanimous -> finalizeVerdict(decision.verdict)
            VerdictDecision.Mistrial -> declareMistrial()
            is VerdictDecision.Hung -> {
                val voteMessage = Message(
                    content = "Vote results - Round ${_state.value.currentVotingRound}: Guilty: ${decision.guilty}, Not Guilty: ${decision.notGuilty}. The jury has not reached a unanimous verdict. Continue deliberation.",
                    isUser = false,
                    speaker = "Foreperson"
                )
                _state.value = _state.value.copy(
                    isVotingPhase = false,
                    messages = _state.value.messages + voteMessage
                )
            }
        }
    }

    private fun finalizeVerdict(verdict: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                currentPhase = TrialPhase.VERDICT,
                verdict = verdict,
                isVotingPhase = false,
                isLoading = false
            )

            val reasonMessage = Message(
                content = "The jury has reached a unanimous verdict of $verdict after ${_state.value.currentVotingRound} round(s) of voting.",
                isUser = false,
                speaker = "Foreperson"
            )
            _state.value = _state.value.copy(
                messages = _state.value.messages + reasonMessage
            )

            // Save case to history
            caseHistoryRepository.saveCase(
                caseTitle = _state.value.caseTitle,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges,
                caseDescription = _state.value.caseDescription,
                verdict = verdict,
                wasJurySelected = _state.value.isJurySelected,
                modelUsed = Constants.LITERTLM_MODEL_DISPLAY_NAME
            )
        }
    }

    private fun declareMistrial() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true)

            val prompt = PromptTemplates.mistrialAnnouncement(
                caseTitle = _state.value.caseTitle,
                votingRounds = _state.value.maxVotingRounds,
                judgeName = getJudgeName()
            )

            val result = generateChecked(prompt)

            result.onSuccess { response ->
                val mistrialMessage = Message(
                    content = response,
                    isUser = false,
                    speaker = getJudgeDisplaySpeaker()
                )
                _state.value = _state.value.copy(
                    currentPhase = TrialPhase.VERDICT,
                    verdict = "MISTRIAL",
                    isMistrial = true,
                    isVotingPhase = false,
                    messages = _state.value.messages + mistrialMessage,
                    isLoading = false
                )
            }.onFailure {
                _state.value = _state.value.copy(
                    currentPhase = TrialPhase.VERDICT,
                    verdict = "MISTRIAL",
                    isMistrial = true,
                    isVotingPhase = false,
                    isLoading = false
                )
            }

            // Save case to history
            caseHistoryRepository.saveCase(
                caseTitle = _state.value.caseTitle,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges,
                caseDescription = _state.value.caseDescription,
                verdict = "MISTRIAL",
                wasJurySelected = _state.value.isJurySelected,
                modelUsed = Constants.LITERTLM_MODEL_DISPLAY_NAME
            )
        }
    }

    // Generate AI notes from trial
    fun generateAINotes() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true)

            val witnessTestimony = historyText(
                trialMessages.filter { it.speaker?.contains("Witness") == true },
                HISTORY_TOKENS_NOTES_TESTIMONY
            ) { it.speaker ?: "Witness" }

            val evidenceText = ConversationContext.truncateToTokens(
                _state.value.evidenceItems.joinToString("\n") {
                    "- ${it.name}: ${it.description} (${it.significance})"
                }.ifEmpty {
                    trialMessages
                        .filter { it.content.contains("EVIDENCE", ignoreCase = true) }
                        .joinToString("\n\n") { it.content }
                },
                HISTORY_TOKENS_NOTES_EVIDENCE
            )

            val prompt = PromptTemplates.generateAINotes(
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges,
                witnessTestimony = witnessTestimony,
                evidencePresented = evidenceText
            )

            val result = generateChecked(prompt)

            result.onSuccess { response ->
                _state.value = _state.value.copy(
                    notes = response.trim(),
                    isLoading = false
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = "Failed to generate notes: ${error.message}"
                )
            }
        }
    }

    // Store evidence items when they're presented
    fun storeTrialMessages() {
        trialMessages = _state.value.messages.toList()
    }

    fun toggleNotebook() {
        _state.value = _state.value.copy(showNotebook = !_state.value.showNotebook)
    }

    fun addFact(fact: com.charles.jurysim.data.model.Fact) {
        _state.value = _state.value.copy(
            facts = _state.value.facts + fact
        )
    }

    fun updateFactNotes(factId: String, notes: String) {
        val updatedFacts = _state.value.facts.map {
            if (it.id == factId) it.copy(userNotes = notes) else it
        }
        _state.value = _state.value.copy(facts = updatedFacts)
    }

    fun submitQuestion(question: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true)

            // 1. Ask Judge
            val judgePrompt = PromptTemplates.judgeRuling(
                caseDescription = _state.value.caseDescription,
                defendantName = _state.value.defendantName,
                charges = _state.value.charges,
                currentWitness = "Witness ${_state.value.currentWitnessIndex}",
                question = question,
                judgeName = getJudgeName()
            )

            val judgeResult = generateChecked(judgePrompt)
            
            val judgeResponse = judgeResult.getOrElse {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = "Judge failed to rule: ${it.message}"
                )
                return@launch
            }

            val isAllowed = judgeResponse.contains("ALLOWED", ignoreCase = true)
            val judgeMessage = Message(
                content = judgeResponse,
                isUser = false,
                speaker = getJudgeDisplaySpeaker()
            )
            
            _state.value = _state.value.copy(
                messages = _state.value.messages + Message(content = question, isUser = true, speaker = "You") + judgeMessage
            )

            if (isAllowed) {
                // 2. Ask Witness
                val witnessPrompt = PromptTemplates.witnessCrossExam(
                    witnessName = "Witness ${_state.value.currentWitnessIndex}",
                    caseDescription = _state.value.caseDescription,
                    defendantName = _state.value.defendantName,
                    question = question
                )

                val witnessResult = generateChecked(witnessPrompt)
                
                witnessResult.onSuccess { witnessResponse ->
                     val witnessMessage = Message(
                        content = witnessResponse,
                        isUser = false,
                        speaker = "Witness"
                    )
                    _state.value = _state.value.copy(
                        messages = _state.value.messages + witnessMessage,
                        isLoading = false
                    )
                }.onFailure {
                    _state.value = _state.value.copy(isLoading = false)
                }
            } else {
                _state.value = _state.value.copy(isLoading = false)
            }
        }
    }

    fun parseAndStoreEvidence(evidenceResponse: String) {
        val evidenceList = mutableListOf<Evidence>()
        val evidencePattern = Regex("""EVIDENCE\s*\[?(\d+)\]?[:\s]*(.+?)(?:DESCRIPTION:|Description:)\s*(.+?)(?:SIGNIFICANCE:|Significance:)\s*(.+?)(?=EVIDENCE|\z)""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

        evidencePattern.findAll(evidenceResponse).forEach { match: MatchResult ->
            val id = match.groupValues[1].toIntOrNull() ?: evidenceList.size + 1
            val name = match.groupValues[2].trim()
            val description = match.groupValues[3].trim()
            val significance = match.groupValues[4].trim()

            val evidence = Evidence(id, name, description, significance, "Prosecution")
            evidenceList.add(evidence)
            
            // Auto-tag as Fact
            addFact(com.charles.jurysim.data.model.Fact(
                id = "EV_$id",
                type = com.charles.jurysim.data.model.FactType.EVIDENCE,
                title = name,
                description = description,
                source = "Evidence Presentation"
            ))
        }

        if (evidenceList.isNotEmpty()) {
            _state.value = _state.value.copy(evidenceItems = evidenceList)
        }
    }

    fun getTrialMessages(): List<Message> = trialMessages

    fun goToMainMenu() {
        _state.value = SimulationState()
        voirDireQuestionCount = 0
        lastFailedOperation = null
        trialMessages = emptyList()
        caseRequested = false
        spokenJurorIds.clear()
        assessedJurorIds.clear()
        quietAssessmentCursor = 0
    }

    companion object {
        /**
         * Estimated-token budgets for the history rendered into each
         * prompt surface (see ConversationContext). Each leaves room for
         * that template's fixed text â€” juror roster, case facts, format
         * instructions â€” inside ConversationContext.MAX_PROMPT_BODY_TOKENS,
         * and generateChecked's fitPrompt net catches anything left over.
         */
        const val HISTORY_TOKENS_DELIBERATION = 1500
        const val HISTORY_TOKENS_JUROR_CHAT = 1700
        const val HISTORY_TOKENS_VOIR_DIRE = 1700
        const val HISTORY_TOKENS_FINAL_VERDICT = 2000
        const val HISTORY_TOKENS_VOTE_SUMMARY = 800
        const val HISTORY_TOKENS_VOTE_ONE_TO_ONE = 500
        const val HISTORY_TOKENS_CATCH_UP = 700
        const val HISTORY_TOKENS_NOTES_TESTIMONY = 1100
        const val HISTORY_TOKENS_NOTES_EVIDENCE = 500
        const val HISTORY_TOKENS_ASSESSMENT_CONTEXT = 400

        /** Log tag for stance/vote instrumentation (logcat -s JuryStance). */
        const val TAG = "JuryStance"
    }

    private fun getJudgeName(): String {
        return judgeProfile?.name?.takeIf { it.isNotBlank() }
            ?: _state.value.judgeName.takeIf { it.isNotBlank() }
            ?: "Judge Taylor"
    }

    private fun getJudgeDisplaySpeaker(): String = getJudgeName()

    private fun createJudgeProfile(): JudgeProfile {
        val femaleJudges = listOf(
            "Judge Elena Brooks",
            "Judge Maya Reynolds",
            "Judge Olivia Carter",
            "Judge Priya Singh",
            "Judge Hannah Foster",
            "Judge Lauren Ortiz"
        )
        val maleJudges = listOf(
            "Judge Marcus Bennett",
            "Judge Daniel Hayes",
            "Judge Victor Cole",
            "Judge Anthony Price",
            "Judge Samuel Turner",
            "Judge Adrian Wells"
        )
        val allJudges = femaleJudges.map { it to "FEMALE" } + maleJudges.map { it to "MALE" }
        val selected = allJudges.random()
        return JudgeProfile(
            name = selected.first,
            gender = selected.second,
            voiceSeed = kotlin.random.Random.nextInt()
        )
    }
}
