package com.github.aiedu.data

enum class ConnectionMode(val label: String) {
    ON_DEVICE("On-Device Offline"),
    BYOK_DIRECT("BYOK Direct")
}

enum class ResponseSource {
    LOCAL_LLM,
    RULE_BASED,
    QUICK_ACTION_TEMPLATE,
    FALLBACK,
    BYOK_LLM,
    UNKNOWN
}

data class ConnectionStatus(
    val mode: ConnectionMode = ConnectionMode.ON_DEVICE,
    val detail: String = "Động cơ BKT & Socratic cục bộ (100% offline)"
)

data class Mastery(
    val nodeId: String,
    val title: String = "",
    val chapter: String = "",
    val level: String = "core",
    val probability: Double = 0.35,
    val threshold: Double = 0.75,
    val attempts: Int = 0,
    val correctCount: Int = 0,
    val hintsUsed: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isMastered: Boolean get() = probability >= threshold
}

data class ErrorEntry(
    val id: Long = 0,
    val nodeId: String,
    val classification: String,
    val errorCode: String? = null,
    val message: String,
    val rootCauseNodeId: String? = null,
    val resolved: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class ChatMessage(
    val id: Long = 0,
    val sessionId: String,
    val nodeId: String,
    val role: String, // "learner" or "tutor"
    val content: String,
    val tier: String? = null,
    val targetNodeId: String? = null,
    val rootCauseNodeId: String? = null,
    val hintCount: Int = 0,
    val hintCap: Int = 3,
    val spoilerSafe: Boolean = true,
    val errorCode: String? = null,
    val errorCategory: String? = null,
    val attachmentUri: String? = null,
    val sourceMode: String? = null,
    val ragFormulaRefs: List<RagFormulaReference> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

enum class ChatMessageSpeaker {
    LEARNER,
    TUTOR
}

fun chatMessageSpeaker(role: String): ChatMessageSpeaker =
    if (role == "tutor") ChatMessageSpeaker.TUTOR else ChatMessageSpeaker.LEARNER

fun chronologicalChatMessages(messages: List<ChatMessage>): List<ChatMessage> =
    messages.sortedWith(compareBy<ChatMessage> { it.createdAt }.thenBy { it.id })

fun chatMessagesForSession(messages: List<ChatMessage>, sessionId: String): List<ChatMessage> =
    messages.filter { it.sessionId == sessionId }

data class RagFormulaReference(
    val formula: String,
    val nodeId: String,
    val sourceId: String
)

data class SavedFormula(
    val formula: String,
    val nodeId: String,
    val sourceId: String,
    val savedAt: Long,
    val turnMessageId: Long = 0
) {
    val canonicalKey: String get() = FormulaMatcher.canonicalFormulaKey(formula)
    val key: String get() = "$nodeId|$canonicalKey"

    fun matches(reference: RagFormulaReference, messageId: Long): Boolean =
        turnMessageId == messageId &&
                nodeId == reference.nodeId &&
                sourceId == reference.sourceId &&
                FormulaMatcher.canonicalFormulaKey(formula) ==
                FormulaMatcher.canonicalFormulaKey(reference.formula)
}

data class ConversationSummary(
    val sessionId: String,
    val nodeId: String,
    val preview: String,
    val updatedAt: Long
)

data class ByokConfig(
    val provider: String = "OpenAI-compatible",
    val baseUrl: String = "https://api.openai.com/v1/",
    val model: String = "gpt-4o-mini",
    val apiKey: String = ""
)

fun normalizeByokBaseUrl(provider: String, rawBaseUrl: String): String {
    val trimmed = rawBaseUrl.trim()
    val geminiHost = Regex(
        """^https?://generativelanguage\.googleapis(?:\.com)?\.?(?:/(.*))?$""",
        RegexOption.IGNORE_CASE
    ).matchEntire(trimmed)

    if (geminiHost != null) {
        val path = geminiHost.groupValues[1].trim('/')
        return "https://generativelanguage.googleapis.com/${path.ifBlank { "v1beta" }}/"
    }

    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        return trimmed.trimEnd('/') + "/"
    }

    return if (provider.contains("gemini", ignoreCase = true)) {
        "https://generativelanguage.googleapis.com/v1beta/"
    } else {
        "https://api.openai.com/v1/"
    }
}

data class InterruptedLectureContext(
    val interruptedSentence: String,
    val spokenSoFar: String,
    val remainingText: String
)

data class LearningTurnRequest(
    val sessionId: String,
    val nodeId: String,
    val turnId: String = "",
    val questionId: String = "Q_CHAT",
    val message: String,
    val tier: String = "T1_ORIENTATION",
    val hintCount: Int = 0,
    val topicFocus: String? = null,
    val attachmentUri: String? = null,
    val interruptedContext: InterruptedLectureContext? = null
)

data class LearningTurnResponse(
    val prompt: String,
    val tier: String,
    val targetNodeId: String,
    val matchedNodeId: String = targetNodeId,
    val rootCauseNodeId: String?,
    val rootCauseTitle: String? = null,
    val updatedMastery: Double,
    val isMastered: Boolean = false,
    val classification: String?,
    val errorCode: String?,
    val hintCount: Int,
    val hintCap: Int,
    val spoilerSafe: Boolean = true,
    val sourceMode: ConnectionMode = ConnectionMode.ON_DEVICE,
    val ragRecordIds: List<String> = emptyList(),
    val fallbackReason: String? = null,
    val turnId: String = "",
    val responseSource: ResponseSource = ResponseSource.UNKNOWN
)

sealed interface ResultState<out T> {
    data class Success<T>(val value: T) : ResultState<T>
    data class Failure(val message: String) : ResultState<Nothing>
}
