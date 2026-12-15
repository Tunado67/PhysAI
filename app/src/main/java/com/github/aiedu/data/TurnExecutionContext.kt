package com.github.aiedu.data

import com.github.aiedu.data.engine.SocraticReplyFormatter

enum class TurnLifecycle {
    CREATED,
    RESOLVED,
    CONTEXT_BUILT,
    INFERENCING,
    VALIDATING,
    ACCEPTED,
    REJECTED,
    PERSISTED
}

enum class ResponseValidationContract {
    NEW_CONCEPT,
    EXPLAIN_MORE,
    WHY,
    GIVE_EXAMPLE,
    COMPARE,
    NUMERICAL_PROBLEM,
    GENERAL_FOLLOW_UP
}

data class TurnExecutionContext(
    val conversationId: String,
    val turnId: String,
    val turnIndex: Int,
    val currentUserMessage: String,
    val previousRelevantMessages: List<String>,
    val requestedIntent: SocraticReplyFormatter.ConversationIntent,
    val classifiedIntent: SocraticReplyFormatter.ConversationIntent,
    val resolvedIntent: SocraticReplyFormatter.ConversationIntent,
    val semanticTopicId: String?,
    val curriculumNodeId: String,
    val chapterId: String?,
    val topicTransition: String,
    val relevantTopicContext: String,
    val currentRagContext: List<String>,
    /** Exact passages assembled from the current turn's retrieval, never prior-turn evidence. */
    val currentEvidence: List<String> = emptyList(),
    val requestedProvider: String,
    val selectedProvider: String,
    val actualResponseSource: ResponseSource,
    val validationContract: ResponseValidationContract,
    val lifecycle: TurnLifecycle,
    val isGrounded: Boolean = true,
    val activeReferent: String? = null,
    val broadTopic: String? = null,
    val isCoreferenceFollowUp: Boolean = false
) {
    fun isNewIndependentQuestion(): Boolean =
        topicTransition == "NEW_TOPIC" ||
                topicTransition == "NEW_COMPARISON" ||
                topicTransition == "SAME_TOPIC_NEW_QUESTION"
}

fun responseValidationContract(
    intent: SocraticReplyFormatter.ConversationIntent,
    transition: String
): ResponseValidationContract = when {
    transition == "NEW_COMPARISON" || intent == SocraticReplyFormatter.ConversationIntent.COMPARE ->
        ResponseValidationContract.COMPARE

    intent == SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ->
        ResponseValidationContract.EXPLAIN_MORE

    intent == SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
        ResponseValidationContract.WHY

    intent == SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
        ResponseValidationContract.GIVE_EXAMPLE

    intent == SocraticReplyFormatter.ConversationIntent.SOLVE_PROBLEM ->
        ResponseValidationContract.NUMERICAL_PROBLEM

    transition == "NEW_TOPIC" || transition == "SAME_TOPIC_NEW_QUESTION" ||
            intent == SocraticReplyFormatter.ConversationIntent.NEW_QUESTION ->
        ResponseValidationContract.NEW_CONCEPT

    else -> ResponseValidationContract.GENERAL_FOLLOW_UP
}
