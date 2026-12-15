package com.github.aiedu.data.engine

data class SocraticHistoryEntry(
    val issueKey: String,
    val questionId: String,
    val isCorrect: Boolean,
    val tier: String,
    val targetNodeId: String,
    val hintsUsedOnIssue: Int,
    val reachedHintLimit: Boolean,
    val spoilerBlocked: Boolean,
    val assessmentEligible: Boolean = true
)

data class SocraticSessionState(
    var currentTier: String = OnDeviceSocraticEngine.T1_ORIENTATION,
    var hintsUsedOnIssue: Int = 0,
    var activeIssueKey: String? = null,
    var lastWasStruggling: Boolean = false,
    var turnMode: SocraticTurnMode = SocraticTurnMode.PROBLEM_SOLVING,
    var activeConceptTopic: String? = null,
    var activeConceptRuleCard: RagRuleCard? = null,
    var activeBroadTopic: String? = null,
    var activeConceptId: String? = null,
    var activeReferent: String? = null,
    var previousUserIntent: String? = null,
    var previousAssistantExplanation: String? = null,
    val recentRelevantTurnIds: MutableList<String> = mutableListOf(),
    val history: MutableList<SocraticHistoryEntry> = mutableListOf()
)

enum class SocraticTurnMode {
    CONCEPTUAL_QA,
    PROBLEM_SOLVING
}

data class SocraticStepResult(
    val tier: String,
    val targetNodeId: String,
    val hintsUsedOnIssue: Int,
    val maxHints: Int,
    val reachedHintLimit: Boolean,
    val spoilerBlocked: Boolean,
    val category: String?,
    val errorCode: String?,
    val assistantMessage: String
)

/**
 * Exact Kotlin port of core/socratic_engine.py.
 */
class OnDeviceSocraticEngine(kg: KgDocument) {
    val nodes: Map<String, KgNode> = kg.nodes.associateBy { it.id }

    fun restoreSessionState(
        sessionState: SocraticSessionState,
        tier: String?,
        hintCount: Int,
        questionId: String,
        targetNodeId: String,
        errorCode: String?
    ) {
        sessionState.currentTier = tier?.takeIf {
            it in setOf(T1_ORIENTATION, T2_CONDITION_COUNTEREXAMPLE, T3_MICRO_STEP_REMEDIAL, T4_GENERALIZE)
        } ?: T1_ORIENTATION
        sessionState.hintsUsedOnIssue = hintCount.coerceIn(0, MAX_HINTS)
        sessionState.activeIssueKey = buildIssueKey(questionId, targetNodeId, errorCode)
    }

    fun step(
        diagnosticResult: DiagnosticAttemptResult,
        isCorrect: Boolean,
        sessionState: SocraticSessionState,
        studentAnswer: String = "",
        activeProblemStatement: String = "",
        recentConversation: List<SocraticReplyFormatter.ConversationTurn> = emptyList()
    ): SocraticStepResult {
        val diagnosis = diagnosticResult.diagnosis
        val askedNodeId = diagnosticResult.askedNodeId
        val rootNodeId = diagnosticResult.rootCauseNodeId
        val targetNodeId = rootNodeId ?: askedNodeId

        val askedNode = nodes[askedNodeId]
        val rootNode = rootNodeId?.let { nodes[it] }
        val errorCode = diagnosis?.errorCode
        val category = diagnosis?.category
        val issueKey = buildIssueKey(diagnosticResult.questionId, targetNodeId, errorCode)

        if (sessionState.activeIssueKey != issueKey) {
            sessionState.activeIssueKey = issueKey
            sessionState.hintsUsedOnIssue = 0
            sessionState.currentTier = T1_ORIENTATION
            sessionState.lastWasStruggling = false
        }

        var reachedHintLimit = false
        val tier: String
        var prompt: String

        if (!diagnosticResult.assessmentEligible) {
            tier = T1_ORIENTATION
            prompt = "Mình chưa đủ dữ kiện để đánh giá câu trả lời hay xác định ngộ nhận. " +
                    "Em hãy nêu đại lượng đã biết và bước lập luận em vừa dùng nhé."
        } else if (isCorrect) {
            tier = if (
                sessionState.lastWasStruggling ||
                sessionState.currentTier in setOf(T2_CONDITION_COUNTEREXAMPLE, T3_MICRO_STEP_REMEDIAL)
            ) {
                T4_GENERALIZE
            } else {
                T1_ORIENTATION
            }
            prompt = promptForCorrect(tier, rootNode, askedNode, studentAnswer)
            sessionState.hintsUsedOnIssue = 0
            sessionState.lastWasStruggling = false
        } else {
            sessionState.lastWasStruggling = true
            when {
                sessionState.hintsUsedOnIssue >= MAX_HINTS -> {
                    tier = T3_MICRO_STEP_REMEDIAL
                    reachedHintLimit = true
                    prompt = SAFE_MICRO_STEP_PROMPT
                }
                sessionState.hintsUsedOnIssue == 0 &&
                    !diagnosis?.socraticHintT2.isNullOrBlank() &&
                    diagnosis?.matchedBy != "category_heuristic" -> {
                    tier = T2_CONDITION_COUNTEREXAMPLE
                    prompt = diagnosis!!.socraticHintT2
                    sessionState.hintsUsedOnIssue += 1
                }
                else -> {
                    tier = T3_MICRO_STEP_REMEDIAL
                    prompt = diagnosis?.remedialPrompt?.ifBlank { null }
                        ?: rootNode?.remedialPrompt?.ifBlank { null }
                        ?: askedNode?.remedialPrompt?.ifBlank { null }
                        ?: "Hãy chọn một đại lượng hoặc điều kiện cần kiểm tra trước; em sẽ bắt đầu từ đâu?"
                    sessionState.hintsUsedOnIssue += 1
                }
            }
        }

        SocraticReplyFormatter.firstLawProgressReply(
            problemContext = activeProblemStatement,
            latestAnswer = studentAnswer,
            nodeId = askedNodeId,
            recentConversation = recentConversation
        )?.let { prompt = it }

        val (assistantMessage, spoilerBlocked) = antiSpoilerGuard(prompt)
        sessionState.currentTier = tier
        sessionState.history.add(
            SocraticHistoryEntry(
                issueKey = issueKey,
                questionId = diagnosticResult.questionId,
                isCorrect = isCorrect,
                tier = tier,
                targetNodeId = targetNodeId,
                hintsUsedOnIssue = sessionState.hintsUsedOnIssue,
                reachedHintLimit = reachedHintLimit,
                spoilerBlocked = spoilerBlocked,
                assessmentEligible = diagnosticResult.assessmentEligible
            )
        )

        return SocraticStepResult(
            tier = tier,
            targetNodeId = targetNodeId,
            hintsUsedOnIssue = sessionState.hintsUsedOnIssue,
            maxHints = MAX_HINTS,
            reachedHintLimit = reachedHintLimit,
            spoilerBlocked = spoilerBlocked,
            category = category,
            errorCode = errorCode,
            assistantMessage = assistantMessage
        )
    }

    private fun promptForCorrect(
        tier: String,
        rootNode: KgNode?,
        askedNode: KgNode?,
        studentAnswer: String
    ): String {
        val candidates = if (rootNode != null) listOfNotNull(rootNode, askedNode) else listOfNotNull(askedNode)
        for (node in candidates) {
            val raw = if (tier == T4_GENERALIZE) {
                node.socraticPrompts?.t4Generalize
            } else {
                node.socraticPrompts?.t1Orientation
            }
            if (!raw.isNullOrBlank()) return acknowledgeAnswer(studentAnswer, raw.trim())
        }
        val nextPrompt = if (tier == T4_GENERALIZE) {
            "Em có thể tự phát biểu quy tắc và điều kiện áp dụng, rồi nêu một tình huống mới mà quy tắc đó phù hợp không?"
        } else {
            "Đại lượng nào đã biết, đại lượng nào cần tìm, và điều kiện nào giúp em chọn mô hình phù hợp?"
        }
        return acknowledgeAnswer(studentAnswer, nextPrompt)
    }

    private fun acknowledgeAnswer(studentAnswer: String, nextPrompt: String): String {
        val answer = studentAnswer.trim().take(120).trimEnd('.', '?', '!', ' ')
        val questionEnd = nextPrompt.indexOf('?')
        val focusedPrompt = if (questionEnd >= 0) nextPrompt.substring(0, questionEnd + 1) else nextPrompt
        val acknowledgment = if (answer.isBlank()) "Đúng rồi." else "Đúng rồi, $answer."
        return "$acknowledgment $focusedPrompt"
    }

    companion object {
        const val MAX_HINTS = 3
        const val T1_ORIENTATION = "T1_ORIENTATION"
        const val T2_CONDITION_COUNTEREXAMPLE = "T2_CONDITION_COUNTEREXAMPLE"
        const val T3_MICRO_STEP_REMEDIAL = "T3_MICRO_STEP_REMEDIAL"
        const val T4_GENERALIZE = "T4_GENERALIZE"

        const val SAFE_FALLBACK_PROMPT =
            "Em có thể nêu dữ kiện và kiểm tra một điều kiện, đơn vị hoặc dấu trước khi tiếp tục không?"
        const val SAFE_MICRO_STEP_PROMPT =
            "Hãy tự kiểm tra một bước nhỏ hơn: em có thể áp dụng điều kiện liên quan vào một ví dụ đơn giản và giải thích vì sao không?"

        private val SPOILER_PATTERNS = listOf(
            Regex("""đáp\s*án\s*(?:là|:)""", RegexOption.IGNORE_CASE),
            Regex("""kết\s*quả\s*(?:là|bằng)""", RegexOption.IGNORE_CASE),
            Regex("""lời\s*giải""", RegexOption.IGNORE_CASE),
            Regex("""ta\s+được\s+đáp\s+số""", RegexOption.IGNORE_CASE),
            Regex("""\b(?:the\s+)?(?:final\s+)?answer\s*(?:is|:)""", RegexOption.IGNORE_CASE),
            Regex("""\b(?:solution|worked\s+solution)\s*(?:is|:)""", RegexOption.IGNORE_CASE),
            Regex("""\btherefore\s+[^\n.!?]{0,80}=\s*-?\d""", RegexOption.IGNORE_CASE)
        )

        fun antiSpoilerGuard(candidate: String?): Pair<String, Boolean> {
            val prompt = candidate?.trim().orEmpty()
            if (prompt.isEmpty()) return SAFE_FALLBACK_PROMPT to true
            if (SPOILER_PATTERNS.any { it.containsMatchIn(prompt) }) {
                return SAFE_FALLBACK_PROMPT to true
            }
            return prompt to false
        }

        private fun buildIssueKey(questionId: String, rootNodeId: String, errorCode: String?): String {
            val base = "$rootNodeId:${errorCode ?: "GENERAL"}"
            return if (questionId.isNotBlank()) "$base:$questionId" else base
        }
    }
}
