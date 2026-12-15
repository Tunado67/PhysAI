package com.github.aiedu.data.engine

enum class InferenceMode {
    AUTO,
    API,
    LOCAL
}

enum class Provider {
    API,
    LOCAL,
    RULE_BASED
}

data class ProviderFailure(
    val provider: Provider,
    val failureType: String,
    val statusCode: Int? = null,
    val message: String? = null,
    val nativeExceptionType: String? = null
)

data class InferenceResult(
    val reply: String,
    val provider: Provider,
    val fallback: Boolean = false,
    val failure: ProviderFailure? = null,
    val warning: String? = null
)

object ProviderHealthMonitor {
    private val apiFailures = java.util.concurrent.atomic.AtomicInteger()
    private val apiOpen = java.util.concurrent.atomic.AtomicBoolean(false)

    fun recordApiFailure() {
        if (apiFailures.incrementAndGet() >= 3) apiOpen.set(true)
    }

    fun recordApiSuccess() {
        apiFailures.set(0)
        apiOpen.set(false)
    }

    fun canTryApi(): Boolean = !apiOpen.get()

    fun resetForTests() {
        apiFailures.set(0)
        apiOpen.set(false)
    }
}

object LocalFirstInferencePolicy {
    fun precedence(
        requestedMode: InferenceMode,
        intent: SocraticReplyFormatter.ConversationIntent,
        isConceptualQuestion: Boolean,
        automaticFallback: Boolean = true
    ): InferenceMode {
        if (requestedMode == InferenceMode.LOCAL) return InferenceMode.LOCAL
        if (
            automaticFallback &&
            (isConceptualQuestion || intent == SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ||
                intent == SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ||
                intent == SocraticReplyFormatter.ConversationIntent.WHY_QUESTION)
        ) {
            return InferenceMode.LOCAL
        }
        return requestedMode
    }
}
