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
import org.json.JSONArray
import org.json.JSONObject

/**
 * A serializable snapshot of an in-progress trial, stored in DataStore
 * (see PreferencesRepository) so the trial survives process death —
 * force-stop, or the system killing the app behind a full-screen ad —
 * and resumes exactly where it left off, including mid-deliberation,
 * with juror stances, votes and 1-to-1 conversations intact.
 *
 * Transient fields are deliberately NOT stored (isLoading, error,
 * isVotingPhase, awaitingUserVote, showNotebook): a restore always
 * lands on a stable, non-loading state the player can continue from.
 */
data class TrialSnapshot(
    val state: SimulationState,
    val spokenJurorIds: List<Int>,
    val assessedJurorIds: List<Int>,
    val quietAssessmentCursor: Int,
    val voirDireQuestionCount: Int,
    val trialMessages: List<Message>
) {
    companion object {

        fun encode(snapshot: TrialSnapshot): String {
            val root = JSONObject()
            root.put("state", encodeState(snapshot.state))
            root.put("spokenJurorIds", JSONArray(snapshot.spokenJurorIds))
            root.put("assessedJurorIds", JSONArray(snapshot.assessedJurorIds))
            root.put("quietAssessmentCursor", snapshot.quietAssessmentCursor)
            root.put("voirDireQuestionCount", snapshot.voirDireQuestionCount)
            root.put("trialMessages", encodeMessages(snapshot.trialMessages))
            return root.toString()
        }

        /** Returns null on any malformed input — a bad snapshot is ignored, never fatal. */
        fun decode(json: String): TrialSnapshot? = try {
            val root = JSONObject(json)
            TrialSnapshot(
                state = decodeState(root.getJSONObject("state")),
                spokenJurorIds = root.optJSONArray("spokenJurorIds").toIntList(),
                assessedJurorIds = root.optJSONArray("assessedJurorIds").toIntList(),
                quietAssessmentCursor = root.optInt("quietAssessmentCursor", 0),
                voirDireQuestionCount = root.optInt("voirDireQuestionCount", 0),
                trialMessages = decodeMessages(root.optJSONArray("trialMessages"))
            )
        } catch (e: Exception) {
            null
        }

        private fun encodeState(s: SimulationState): JSONObject {
            val o = JSONObject()
            o.put("currentPhase", s.currentPhase.name)
            o.put("messages", encodeMessages(s.messages))
            o.put("caseTitle", s.caseTitle)
            o.put("caseDescription", s.caseDescription)
            o.put("judgeName", s.judgeName)
            o.put("judgeGender", s.judgeGender)
            o.put("judgeVoiceSeed", s.judgeVoiceSeed)
            o.put("defendantName", s.defendantName)
            o.put("charges", s.charges)
            o.put("isJurySelected", s.isJurySelected)
            o.put("isJuryDismissed", s.isJuryDismissed)
            o.put("isCaseClosed", s.isCaseClosed)
            o.put("juryDismissalReason", s.juryDismissalReason)
            o.put("juryAcceptanceReason", s.juryAcceptanceReason)
            o.put("currentWitnessIndex", s.currentWitnessIndex)
            o.put("totalWitnesses", s.totalWitnesses)
            o.putNullable("verdict", s.verdict)
            o.put("notes", s.notes)
            o.put("ttsEnabled", s.ttsEnabled)
            o.put("aiJurors", encodeJurors(s.aiJurors))
            o.put("evidenceItems", encodeEvidence(s.evidenceItems))
            o.put("currentVotingRound", s.currentVotingRound)
            o.put("maxVotingRounds", s.maxVotingRounds)
            o.put("isMistrial", s.isMistrial)
            val votes = JSONObject()
            s.lastVoteResults.forEach { (id, vote) -> votes.put(id.toString(), vote.name) }
            o.put("lastVoteResults", votes)
            val conversations = JSONObject()
            s.jurorConversations.forEach { (id, msgs) -> conversations.put(id.toString(), encodeMessages(msgs)) }
            o.put("jurorConversations", conversations)
            o.put("currentJurorChatId", s.currentJurorChatId)
            o.put("facts", encodeFacts(s.facts))
            return o
        }

        private fun decodeState(o: JSONObject): SimulationState {
            val votes = mutableMapOf<Int, VoteChoice>()
            o.optJSONObject("lastVoteResults")?.let { obj ->
                obj.keys().forEach { key ->
                    key.toIntOrNull()?.let { id ->
                        voteChoiceOrNull(obj.optString(key))?.let { votes[id] = it }
                    }
                }
            }
            val conversations = mutableMapOf<Int, List<Message>>()
            o.optJSONObject("jurorConversations")?.let { obj ->
                obj.keys().forEach { key ->
                    key.toIntOrNull()?.let { id ->
                        conversations[id] = decodeMessages(obj.optJSONArray(key))
                    }
                }
            }
            return SimulationState(
                currentPhase = trialPhaseOrDefault(o.optString("currentPhase")),
                messages = decodeMessages(o.optJSONArray("messages")),
                caseTitle = o.optString("caseTitle"),
                caseDescription = o.optString("caseDescription"),
                judgeName = o.optString("judgeName"),
                judgeGender = o.optString("judgeGender", "UNKNOWN"),
                judgeVoiceSeed = o.optInt("judgeVoiceSeed", 0),
                defendantName = o.optString("defendantName"),
                charges = o.optString("charges"),
                isJurySelected = o.optBoolean("isJurySelected", false),
                isJuryDismissed = o.optBoolean("isJuryDismissed", false),
                isCaseClosed = o.optBoolean("isCaseClosed", false),
                juryDismissalReason = o.optString("juryDismissalReason"),
                juryAcceptanceReason = o.optString("juryAcceptanceReason"),
                currentWitnessIndex = o.optInt("currentWitnessIndex", 0),
                totalWitnesses = o.optInt("totalWitnesses", 0),
                verdict = o.nullableString("verdict"),
                notes = o.optString("notes"),
                ttsEnabled = o.optBoolean("ttsEnabled", true),
                aiJurors = decodeJurors(o.optJSONArray("aiJurors")),
                evidenceItems = decodeEvidence(o.optJSONArray("evidenceItems")),
                currentVotingRound = o.optInt("currentVotingRound", 0),
                maxVotingRounds = o.optInt("maxVotingRounds", 5),
                isMistrial = o.optBoolean("isMistrial", false),
                lastVoteResults = votes,
                jurorConversations = conversations,
                currentJurorChatId = o.optInt("currentJurorChatId", -1),
                facts = decodeFacts(o.optJSONArray("facts"))
            )
        }

        private fun encodeMessages(messages: List<Message>): JSONArray {
            val arr = JSONArray()
            messages.forEach { m ->
                val o = JSONObject()
                o.put("content", m.content)
                o.put("isUser", m.isUser)
                o.put("timestamp", m.timestamp)
                o.putNullable("speaker", m.speaker)
                arr.put(o)
            }
            return arr
        }

        private fun decodeMessages(arr: JSONArray?): List<Message> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Message(
                    content = o.optString("content"),
                    isUser = o.optBoolean("isUser", false),
                    timestamp = o.optLong("timestamp", 0L),
                    speaker = o.nullableString("speaker")
                )
            }
        }

        private fun encodeJurors(jurors: List<AIJuror>): JSONArray {
            val arr = JSONArray()
            jurors.forEach { j ->
                val o = JSONObject()
                o.put("id", j.id)
                o.put("name", j.name)
                o.put("occupation", j.occupation)
                o.put("personality", j.personality)
                o.put("initialLeaning", j.initialLeaning.name)
                o.put("age", j.age)
                o.put("hiddenBias", j.hiddenBias)
                o.put("avatarId", j.avatarId)
                o.putNullable("currentVote", j.currentVote?.name)
                o.put("stanceScore", j.stanceScore)
                o.put("stanceNote", j.stanceNote)
                arr.put(o)
            }
            return arr
        }

        private fun decodeJurors(arr: JSONArray?): List<AIJuror> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AIJuror(
                    id = o.optInt("id", i + 1),
                    name = o.optString("name"),
                    occupation = o.optString("occupation"),
                    personality = o.optString("personality"),
                    initialLeaning = jurorLeaningOrDefault(o.optString("initialLeaning")),
                    age = o.optInt("age", 30),
                    hiddenBias = o.optString("hiddenBias", "None"),
                    avatarId = o.optInt("avatarId", 0),
                    currentVote = voteChoiceOrNull(o.nullableString("currentVote")),
                    stanceScore = o.optInt("stanceScore", 0),
                    stanceNote = o.optString("stanceNote")
                )
            }
        }

        private fun encodeEvidence(items: List<Evidence>): JSONArray {
            val arr = JSONArray()
            items.forEach { e ->
                val o = JSONObject()
                o.put("id", e.id)
                o.put("name", e.name)
                o.put("description", e.description)
                o.put("significance", e.significance)
                o.put("presentedBy", e.presentedBy)
                arr.put(o)
            }
            return arr
        }

        private fun decodeEvidence(arr: JSONArray?): List<Evidence> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Evidence(
                    id = o.optInt("id", i + 1),
                    name = o.optString("name"),
                    description = o.optString("description"),
                    significance = o.optString("significance"),
                    presentedBy = o.optString("presentedBy")
                )
            }
        }

        private fun encodeFacts(facts: List<Fact>): JSONArray {
            val arr = JSONArray()
            facts.forEach { f ->
                val o = JSONObject()
                o.put("id", f.id)
                o.put("type", f.type.name)
                o.put("title", f.title)
                o.put("description", f.description)
                o.put("source", f.source)
                o.put("userNotes", f.userNotes)
                arr.put(o)
            }
            return arr
        }

        private fun decodeFacts(arr: JSONArray?): List<Fact> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Fact(
                    id = o.optString("id"),
                    type = factTypeOrDefault(o.optString("type")),
                    title = o.optString("title"),
                    description = o.optString("description"),
                    source = o.optString("source"),
                    userNotes = o.optString("userNotes")
                )
            }
        }

        private fun JSONObject.putNullable(name: String, value: String?) {
            if (value == null) put(name, JSONObject.NULL) else put(name, value)
        }

        private fun JSONObject.nullableString(name: String): String? =
            if (!has(name) || isNull(name)) null else optString(name)

        private fun JSONArray?.toIntList(): List<Int> {
            if (this == null) return emptyList()
            return (0 until length()).map { optInt(it) }
        }

        private fun trialPhaseOrDefault(name: String): TrialPhase =
            try { TrialPhase.valueOf(name) } catch (e: Exception) { TrialPhase.SETUP }

        private fun jurorLeaningOrDefault(name: String): JurorLeaning =
            try { JurorLeaning.valueOf(name) } catch (e: Exception) { JurorLeaning.UNDECIDED }

        private fun factTypeOrDefault(name: String): FactType =
            try { FactType.valueOf(name) } catch (e: Exception) { FactType.OTHER }

        private fun voteChoiceOrNull(name: String?): VoteChoice? =
            try { name?.let { VoteChoice.valueOf(it) } } catch (e: Exception) { null }
    }
}
