package com.github.aiedu.data.engine

object LocalFirstTutoringPolicy {
    fun requiresLocalModel(
        enabled: Boolean,
        intent: SocraticReplyFormatter.ConversationIntent,
            isConceptualQuestion: Boolean,
            hasDeterministicConceptualResponse: Boolean = false
    ): Boolean = enabled && (
            (isConceptualQuestion && !hasDeterministicConceptualResponse) ||
            intent == SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ||
            intent == SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ||
            intent == SocraticReplyFormatter.ConversationIntent.WHY_QUESTION
        )

    fun shouldRouteByok(apiKey: String, localModelRequired: Boolean): Boolean =
        apiKey.isNotBlank() && !localModelRequired
}
