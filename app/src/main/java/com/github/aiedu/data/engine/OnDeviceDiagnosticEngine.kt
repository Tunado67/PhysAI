package com.github.aiedu.data.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class NodeBktState(
    val nodeId: String,
    val chapter: String,
    val title: String,
    var pMastery: Double,
    val threshold: Double,
    var attempts: Int = 0,
    var correctCount: Int = 0,
    var lastUpdatedEpochMs: Long? = null
)

data class DiagnosisResult(
    val errorCode: String,
    val category: String, // CONCEPT_GAP | CONDITION_UNIT_SIGN | MATH_TRANSFORM
    val symptom: String,
    val socraticHintT2: String,
    val remedialPrompt: String,
    val matchedBy: String, // misconception_rule | category_heuristic
    val matchedNodeId: String
)

data class DiagnosticAttemptResult(
    val questionId: String,
    val askedNodeId: String,
    val isCorrect: Boolean,
    val pMasteryAfter: Double,
    val isMastered: Boolean,
    val rootCauseNodeId: String?,
    val rootCauseTitle: String?,
    val prerequisiteChain: List<String>,
    val diagnosis: DiagnosisResult?,
    val assessmentEligible: Boolean = true
)

/**
 * Exact Kotlin port of core/diagnostic_engine.py.
 */
class OnDeviceDiagnosticEngine(
    val kg: KgDocument,
    initialStates: Map<String, NodeBktState> = emptyMap()
) {
    private val defaults = kg.metadata.bktDefaults
    val pInit: Double = defaults.pInit
    val pTransit: Double = defaults.pTransit
    val pGuess: Double = defaults.pGuess
    val pSlip: Double = defaults.pSlip
    val defaultThreshold: Double = defaults.masteryThreshold

    val nodes: Map<String, KgNode> = kg.nodes.associateBy { it.id }
    val stateNodes: MutableMap<String, NodeBktState> = mutableMapOf()

    init {
        for ((nodeId, node) in nodes) {
            val existing = initialStates[nodeId]
            stateNodes[nodeId] = existing?.copy() ?: NodeBktState(
                nodeId = nodeId,
                chapter = node.chapter,
                title = node.title,
                pMastery = pInit,
                threshold = node.masteryThreshold ?: defaultThreshold
            )
        }
    }

    private fun requireNode(nodeId: String): KgNode =
        nodes[nodeId] ?: throw IllegalArgumentException("Unknown node_id: $nodeId")

    fun getMastery(nodeId: String): Double {
        requireNode(nodeId)
        return stateNodes.getValue(nodeId).pMastery
    }

    fun getThreshold(nodeId: String): Double {
        requireNode(nodeId)
        return stateNodes.getValue(nodeId).threshold
    }

    fun isMastered(nodeId: String): Boolean =
        getMastery(nodeId) >= getThreshold(nodeId)

    fun updateBkt(nodeId: String, isCorrect: Boolean, hintsUsed: Int = 0): Double {
        requireNode(nodeId)
        require(hintsUsed >= 0) { "hints_used cannot be negative." }

        val state = stateNodes.getValue(nodeId)
        val prior = state.pMastery
        var transit = pTransit
        if (isCorrect && hintsUsed >= 2) {
            transit *= 0.5
        }

        val numerator: Double
        val denominator: Double
        if (isCorrect) {
            numerator = prior * (1.0 - pSlip)
            denominator = numerator + (1.0 - prior) * pGuess
        } else {
            numerator = prior * pSlip
            denominator = numerator + (1.0 - prior) * (1.0 - pGuess)
        }

        val posterior = if (denominator != 0.0) numerator / denominator else prior
        var updated = posterior + (1.0 - posterior) * transit
        if (isCorrect && hintsUsed >= 2) {
            updated = min(updated, prior + 0.08)
        }
        val clamped = max(0.01, min(0.99, updated))
        val rounded = (clamped * 10_000.0).roundToInt() / 10_000.0

        state.pMastery = rounded
        state.attempts += 1
        if (isCorrect) {
            state.correctCount += 1
        }
        state.lastUpdatedEpochMs = System.currentTimeMillis()
        return rounded
    }

    fun findRootCause(targetNodeId: String): Pair<String, List<String>> {
        requireNode(targetNodeId)
        val queue = ArrayDeque<Pair<String, List<String>>>()
        queue.addLast(targetNodeId to listOf(targetNodeId))
        val visited = hashSetOf(targetNodeId)
        val candidates = mutableListOf<Pair<String, List<String>>>()

        while (queue.isNotEmpty()) {
            val (current, path) = queue.removeFirst()
            for (prerequisite in nodes.getValue(current).prerequisites) {
                if (prerequisite in visited || prerequisite !in nodes) continue
                visited.add(prerequisite)
                val prerequisitePath = path + prerequisite
                queue.addLast(prerequisite to prerequisitePath)
                if (!isMastered(prerequisite)) {
                    candidates.add(prerequisite to prerequisitePath)
                }
            }
        }

        if (candidates.isEmpty()) {
            return targetNodeId to listOf(targetNodeId)
        }

        val best = candidates.minWith(
            compareBy<Pair<String, List<String>>>(
                { getMastery(it.first) },
                { -nodes.getValue(it.first).difficultyWeight }
            )
        )
        return best.first to best.second.reversed()
    }

    fun classifyError(
        askedNodeId: String,
        rootCauseNodeId: String,
        studentAnswer: String
    ): DiagnosisResult {
        requireNode(askedNodeId)
        requireNode(rootCauseNodeId)
        val answer = studentAnswer.lowercase().trim()

        var matched = matchMisconception(nodes.getValue(askedNodeId), answer)
        val matchedNodeId: String
        if (matched == null && rootCauseNodeId != askedNodeId) {
            matched = matchMisconception(nodes.getValue(rootCauseNodeId), answer)
            matchedNodeId = if (matched != null) rootCauseNodeId else rootCauseNodeId
        } else {
            matchedNodeId = if (matched != null) askedNodeId else rootCauseNodeId
        }
        val matchedNode = nodes.getValue(matchedNodeId)

        if (matched != null) {
            return DiagnosisResult(
                errorCode = matched.code.ifBlank { "ERR_${matchedNodeId}_GEN" },
                category = matched.category.ifBlank { "CONCEPT_GAP" },
                symptom = matched.symptom,
                socraticHintT2 = matched.socraticHintT2,
                remedialPrompt = matched.remedialPrompt,
                matchedBy = "misconception_rule",
                matchedNodeId = matchedNodeId
            )
        }

        val unitSignPatterns = listOf(
            Regex("""\b(?:cm|mm|km|gram|grams|kg|°c|kelvin|atm|pa|kpa)\b"""),
            Regex("""\b(?:đơn vị|đổi đơn vị|dấu|âm|dương|chiều|góc|độ c)\b"""),
            Regex("""\b(?:quên cộng|không đổi|chưa đổi)\b""")
        )
        val mathPatterns = listOf(
            Regex("""\b(?:bình phương|căn|tỉ số|tỷ số|chia|nhân|chuyển vế|biến đổi|lượng giác)\b"""),
            Regex("""\b(?:tính nhầm|sai phép tính|rút gọn|đảo tỉ lệ)\b"""),
            Regex("""(?:\^2|sqrt|[×*/])""")
        )

        val category = when {
            unitSignPatterns.any { it.containsMatchIn(answer) } -> "CONDITION_UNIT_SIGN"
            mathPatterns.any { it.containsMatchIn(answer) } -> "MATH_TRANSFORM"
            else -> "CONCEPT_GAP"
        }

        val fallback = matchedNode.misconceptions.firstOrNull { it.category == category }
        return DiagnosisResult(
            errorCode = fallback?.code?.ifBlank { null } ?: "ERR_${matchedNodeId}_${category.take(4)}",
            category = category,
            symptom = fallback?.symptom?.ifBlank { null } ?: "No specific misconception pattern matched.",
            socraticHintT2 = fallback?.socraticHintT2?.ifBlank { null }
                ?: "Which condition, unit, or sign should you check before continuing?",
            remedialPrompt = fallback?.remedialPrompt?.ifBlank { null }
                ?: "Can you identify one smaller step to verify first?",
            matchedBy = "category_heuristic",
            matchedNodeId = matchedNodeId
        )
    }

    fun processAttempt(
        questionId: String,
        askedNodeId: String,
        studentAnswer: String,
        isCorrect: Boolean,
        hintsUsed: Int = 0,
        assessmentEligible: Boolean = true
    ): DiagnosticAttemptResult {
        requireNode(askedNodeId)
        if (!assessmentEligible) {
            val current = stateNodes.getValue(askedNodeId)
            return DiagnosticAttemptResult(
                questionId = questionId,
                askedNodeId = askedNodeId,
                isCorrect = false,
                pMasteryAfter = current.pMastery,
                isMastered = isMastered(askedNodeId),
                rootCauseNodeId = null,
                rootCauseTitle = null,
                prerequisiteChain = emptyList(),
                diagnosis = null,
                assessmentEligible = false
            )
        }
        val pAfter = updateBkt(askedNodeId, isCorrect = isCorrect, hintsUsed = hintsUsed)
        if (!isCorrect) {
            val (rootId, chain) = findRootCause(askedNodeId)
            val diagnosis = classifyError(askedNodeId, rootId, studentAnswer)
            return DiagnosticAttemptResult(
                questionId = questionId,
                askedNodeId = askedNodeId,
                isCorrect = false,
                pMasteryAfter = pAfter,
                isMastered = isMastered(askedNodeId),
                rootCauseNodeId = rootId,
                rootCauseTitle = nodes.getValue(rootId).title.ifBlank { rootId },
                prerequisiteChain = chain,
                diagnosis = diagnosis
            )
        }
        return DiagnosticAttemptResult(
            questionId = questionId,
            askedNodeId = askedNodeId,
            isCorrect = true,
            pMasteryAfter = pAfter,
            isMastered = isMastered(askedNodeId),
            rootCauseNodeId = null,
            rootCauseTitle = null,
            prerequisiteChain = emptyList(),
            diagnosis = null
        )
    }

    companion object {
        private val WORD_REGEX = Regex("""[\p{L}\p{N}_]+""")

        internal fun matchMisconception(node: KgNode, answer: String): KgMisconception? {
            var bestMatch: KgMisconception? = null
            var bestScore = 0
            val answerLower = answer.lowercase()
            val answerTokens = WORD_REGEX.findAll(answerLower).map { it.value }.toHashSet()

            for (misconception in node.misconceptions) {
                var score = 0
                for (keyword in misconception.keywords) {
                    val cleanedKeyword = keyword.lowercase().trim()
                    if (cleanedKeyword.isNotEmpty() && cleanedKeyword in answerLower) {
                        score += 2
                    }
                }
                val symptomTokens = WORD_REGEX.findAll(misconception.symptom.lowercase())
                    .map { it.value }
                    .filter { it.length >= 4 }
                    .take(12)
                    .toSet()
                score += symptomTokens.count { it in answerTokens }

                if (score > bestScore) {
                    bestScore = score
                    bestMatch = misconception
                }
            }
            return if (bestScore >= 2) bestMatch else null
        }
    }
}
