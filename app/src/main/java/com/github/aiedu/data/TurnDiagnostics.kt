package com.github.aiedu.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

data class TurnDiagnosticContext(
    val turnId: String,
    val userQuery: String,
    val detectedIntent: String,
    val conversationId: String? = null,
    val turnIndex: Int? = null,
    val newConversation: Boolean? = null,
    val quickActionIntent: String? = null,
    val activeNodeId: String,
    val activeTopic: String,
    val previousUserQuery: String? = null,
    val previousResponseIntent: String? = null,
    val requestedIntent: String? = null,
    val resolvedIntent: String? = null,
    val activeTopicBefore: String? = null,
    val resolvedTopic: String? = null,
    val resolvedReferent: String? = null,
    val activeBroadTopic: String? = null,
    val grounded: Boolean? = null,
    val effectiveRetrievalQuery: String? = null,
    val validatorMethod: String? = null,
    val previousTopicId: String? = null,
    val currentTopicId: String? = null,
    val previousTopicNodeId: String? = null,
    val currentTopicNodeId: String? = null,
    val topicTransition: String? = null,
    val preserveResponseRequirements: Boolean = false,
    val rawCandidate: String? = null,
    val parsedCandidate: String? = null,
    val lifecycle: String? = null,
    val expectedValidationContract: String? = null,
    val conversationHistoryCount: Int = 0,
    val retrievedChunkIds: List<String> = emptyList(),
    val retrievedChunkScores: Map<String, Double> = emptyMap(),
    val validatorEvidence: String? = null,
    val secretsToRedact: List<String> = emptyList(),
    val requestedMode: String? = null,
    val selectedProvider: String? = null,
    val actualProvider: String? = null,
    val fallbackTrigger: String? = null,
    val apiFailureType: String? = null,
    val apiStatusCode: Int? = null,
    val localRuntimeStatus: String? = null
)

data class TutorResponseValidation(
    val text: String,
    val source: ResponseSource,
    val candidateAccepted: Boolean,
    val fallbackActivated: Boolean,
    val rejectionReason: String? = null,
    val expectedIntent: String? = null,
    val predictedIntent: String? = null,
    val responseIntent: String? = null,
    val compatibilityResult: String? = null,
    val predicateResults: Map<String, Boolean> = emptyMap()
)

object TurnDiagnostics {
    private const val TAG = "TutorTurnDiag"

    fun logLifecycle(context: Context, turn: TurnDiagnosticContext, lifecycle: String) = log(
        context,
        "turn_lifecycle",
        turn,
        mapOf("lifecycle" to lifecycle)
    )

    fun logInferenceCandidates(
        context: Context,
        turn: TurnDiagnosticContext,
        rawCandidate: String?,
        parsedCandidate: String?
    ) = log(
        context,
        "inference_candidates",
        turn,
        mapOf(
            "raw_candidate" to rawCandidate?.let { redact(it, turn.secretsToRedact).take(3000) },
            "parsed_candidate" to parsedCandidate?.let { redact(it, turn.secretsToRedact).take(3000) }
        )
    )

    fun logTurnStarted(context: Context, turn: TurnDiagnosticContext) = log(
        context,
        "turn_started",
        turn,
        mapOf(
            "conversation_id" to turn.conversationId,
            "turn_index" to turn.turnIndex,
            "new_conversation" to turn.newConversation,
            "user_query" to redact(turn.userQuery, turn.secretsToRedact).take(1000),
            "previous_user_query" to turn.previousUserQuery?.let {
                redact(it, turn.secretsToRedact).take(1000)
            },
            "previous_response_intent" to turn.previousResponseIntent,
            "requested_intent" to turn.requestedIntent,
            "detected_intent" to turn.detectedIntent,
            "resolved_intent" to turn.resolvedIntent,
            "quick_action_intent" to turn.quickActionIntent,
            "expected_validation_contract" to turn.expectedValidationContract,
            "active_node" to turn.activeNodeId
        )
    )

    fun logTopicResolution(context: Context, turn: TurnDiagnosticContext) = log(
        context,
        "topic_resolution",
        turn,
        mapOf(
            "active_topic_before" to turn.activeTopicBefore?.let { safeText(it, turn) },
            "resolved_topic" to turn.resolvedTopic?.let { safeText(it, turn) },
            "previous_topic_id" to turn.previousTopicId,
            "current_topic_id" to turn.currentTopicId,
            "previous_topic_node_id" to turn.previousTopicNodeId,
            "current_topic_node_id" to turn.currentTopicNodeId,
            "follow_up_or_new_topic" to turn.topicTransition,
            "resolved_referent" to turn.resolvedReferent?.let { safeText(it, turn) },
            "active_broad_topic" to turn.activeBroadTopic,
            "grounded" to turn.grounded,
            "preserve_response_requirements" to turn.preserveResponseRequirements,
            "resolved_intent" to turn.resolvedIntent
        )
    )

    fun logRoutingPolicy(
        context: Context,
        turn: TurnDiagnosticContext,
        localFirst: Boolean,
        byokRoutingEnabled: Boolean
    ) = log(
        context,
        "routing_policy",
        turn,
        mapOf(
            "local_first" to localFirst,
            "byok_routing_enabled" to byokRoutingEnabled
        )
    )

    fun logNodeRouted(context: Context, turn: TurnDiagnosticContext) = log(
        context,
        "node_routed",
        turn,
        mapOf("active_node" to turn.activeNodeId, "active_topic" to safeTopic(turn))
    )

    fun logPromptSummary(context: Context, turn: TurnDiagnosticContext, prompt: String) = log(
        context,
        "prompt_summary",
        turn,
        mapOf(
            "latest_user_query" to redact(turn.userQuery, turn.secretsToRedact).take(1000),
            "conversation_history_count" to turn.conversationHistoryCount,
            "conversation_history_included" to (turn.conversationHistoryCount > 0),
            "retrieved_chunk_ids" to JSONArray(turn.retrievedChunkIds),
            "retrieved_chunk_scores" to JSONObject(turn.retrievedChunkScores),
            "evidence_item_count" to evidenceItemCount(turn),
            "effective_retrieval_query" to turn.effectiveRetrievalQuery?.let {
                redact(it, turn.secretsToRedact).take(1500)
            },
            "active_topic" to safeTopic(turn),
            "prompt_chars" to prompt.length,
            "assembled_prompt" to redact(prompt, turn.secretsToRedact).take(6000),
            "prompt_tokens" to JSONObject.NULL
        )
    )

    fun logModelSkipped(context: Context, turn: TurnDiagnosticContext, reason: String) = log(
        context,
        "local_model_skipped",
        turn,
        mapOf("reason" to redact(reason, turn.secretsToRedact))
    )

    fun logModelInitialization(
        context: Context,
        turn: TurnDiagnosticContext,
        modelId: String,
        state: String,
        durationMs: Long? = null,
        error: Throwable? = null
    ) = log(
        context,
        "model_initialization",
        turn,
        buildMap {
            put("model_id", modelId)
            put("state", state)
            durationMs?.let { put("duration_ms", it) }
            error?.let { put("exception", it.javaClass.simpleName) }
            error?.message?.let { put("failure_reason", redact(it, turn.secretsToRedact)) }
            error?.let {
                put("native_error_type", it.javaClass.simpleName)
                put("native_error_message", redact(it.message ?: "", turn.secretsToRedact).take(1000))
                put(
                    "native_stack_trace",
                    redact(it.stackTraceToString(), turn.secretsToRedact).take(3000)
                )
            }
        }
    )

    fun logModelInvocation(
        context: Context,
        turn: TurnDiagnosticContext,
        state: String,
        durationMs: Long? = null,
        outputChars: Int? = null,
        error: Throwable? = null
    ) = log(
        context,
        "local_model_invocation",
        turn,
        buildMap {
            put("state", state)
            durationMs?.let { put("duration_ms", it) }
            outputChars?.let { put("output_chars", it) }
            if (state == "completed") put("output_tokens", JSONObject.NULL)
            error?.let { put("exception", it.javaClass.simpleName) }
            error?.message?.let { put("failure_reason", redact(it, turn.secretsToRedact)) }
            error?.let {
                put("native_error_type", it.javaClass.simpleName)
                put("native_error_message", redact(it.message ?: "", turn.secretsToRedact).take(1000))
                put(
                    "native_stack_trace",
                    redact(it.stackTraceToString(), turn.secretsToRedact).take(3000)
                )
            }
        }
    )

    fun logFallback(
        context: Context,
        turn: TurnDiagnosticContext,
        reason: String
    ) = log(
        context,
        "fallback_activated",
        turn,
        mapOf("reason" to redact(reason, turn.secretsToRedact))
    )

    fun logLocalFirstFailure(
        context: Context,
        turn: TurnDiagnosticContext,
        stage: String,
        reason: String
    ) = log(
        context,
        "local_first_failure",
        turn,
        mapOf(
            "stage" to stage,
            "reason" to redact(reason, turn.secretsToRedact)
        )
    )

    fun logByokInvocation(
        context: Context,
        turn: TurnDiagnosticContext,
        state: String,
        outputChars: Int? = null,
        failureReason: String? = null
    ) = log(
        context,
        "byok_invocation",
        turn,
        buildMap {
            put("state", state)
            outputChars?.let { put("output_chars", it) }
            failureReason?.let { put("failure_reason", redact(it, turn.secretsToRedact)) }
        }
    )

    fun logValidation(
        context: Context,
        turn: TurnDiagnosticContext,
        validation: TutorResponseValidation
    ) = log(
        context,
        "response_validation",
        turn,
        buildMap {
            put("user_message", redact(turn.userQuery, turn.secretsToRedact).take(1000))
            put("resolved_intent", turn.resolvedIntent ?: turn.detectedIntent)
            put("semantic_topic_id", turn.currentTopicId ?: turn.previousTopicId)
            put("topic_transition", turn.topicTransition)
            put("validation_contract", turn.expectedValidationContract)
            put("conversation_id", turn.conversationId)
            put("turn_index", turn.turnIndex)
            put("active_referent", turn.resolvedReferent?.let { safeText(it, turn) })
            put("active_broad_topic", turn.activeBroadTopic)
            put("grounded", turn.grounded)
            put("retrieved_chunk_ids", JSONArray(turn.retrievedChunkIds))
            put("retrieved_chunk_scores", JSONObject(turn.retrievedChunkScores))
            put("evidence_item_count", evidenceItemCount(turn))
            put("validator_evidence_input", turn.validatorEvidence?.let { safeText(it, turn).take(3000) })
            put("validator_method", turn.validatorMethod)
            put("expected_intent", validation.expectedIntent)
            put("predicted_intent", validation.predictedIntent)
            put("response_intent", validation.responseIntent)
            put("compatibility_result", validation.compatibilityResult)
            put("validation_result", if (validation.candidateAccepted) "accepted" else "rejected")
            put("response_source", validation.source.name)
            put("raw_model_output", turn.rawCandidate?.let { redact(it, turn.secretsToRedact).take(3000) })
            put("parsed_model_output", turn.parsedCandidate?.let { redact(it, turn.secretsToRedact).take(3000) })
            if (validation.predicateResults.isNotEmpty()) {
                put("predicate_results", JSONObject(validation.predicateResults))
            }
            validation.rejectionReason?.let { put("rejection_reason", it) }
        }
    )

    fun logFinalResponse(
        context: Context,
        turn: TurnDiagnosticContext,
        source: ResponseSource,
        response: String,
        fallbackActivated: Boolean,
        failureReason: String? = null
    ) = log(
        context,
        "response_final",
        turn,
        buildMap {
            put("source", source.name)
            put("response_chars", response.length)
            put("final_response", redact(response, turn.secretsToRedact).take(2000))
            put("fallback_activated", fallbackActivated)
            failureReason?.let {
                put("failure_reason", redact(it, turn.secretsToRedact))
            }
        }
    )

    fun elapsedMs(startedAtMs: Long): Long =
        (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(0L)

    private fun safeTopic(turn: TurnDiagnosticContext): String =
        redact(turn.activeTopic, turn.secretsToRedact).take(500)

    private fun evidenceItemCount(turn: TurnDiagnosticContext): Int =
        turn.validatorEvidence.orEmpty().lineSequence().count { it.trimStart().startsWith("[") }

    private fun safeText(value: String, turn: TurnDiagnosticContext): String =
        redact(value, turn.secretsToRedact).take(500)

    private fun log(
        context: Context,
        event: String,
        turn: TurnDiagnosticContext,
        values: Map<String, Any?>
    ) {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val record = JSONObject()
            .put("event", event)
            .put("turn_id", turn.turnId)
            .put("detected_intent", turn.detectedIntent)
            .put("active_node", turn.activeNodeId)
            .put("timestamp_ms", System.currentTimeMillis())
        turn.requestedMode?.let { record.put("requested_mode", it) }
        turn.selectedProvider?.let { record.put("selected_provider", it) }
        turn.actualProvider?.let { record.put("actual_provider", it) }
        turn.fallbackTrigger?.let { record.put("fallback_trigger", it) }
        turn.apiFailureType?.let { record.put("api_failure_type", it) }
        turn.apiStatusCode?.let { record.put("api_status_code", it) }
        turn.localRuntimeStatus?.let { record.put("local_runtime_status", it) }
        values.forEach { (key, value) -> record.put(key, value) }
        Log.i(TAG, record.toString())
    }

    private fun redact(value: String, secrets: List<String>): String {
        var result = value
        secrets.filter { it.length >= MIN_SECRET_LENGTH }.forEach { secret ->
            result = result.replace(secret, REDACTED, ignoreCase = false)
        }
        result = API_KEY_PATTERN.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = BEARER_PATTERN.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = EMAIL_PATTERN.replace(result, REDACTED)
        result = PHONE_PATTERN.replace(result, REDACTED)
        return result
    }

    private val API_KEY_PATTERN = Regex(
        """(?i)(api[_ -]?key\s*[:=]\s*|[?&]key=)[^\s&,;]+"""
    )
    private val BEARER_PATTERN = Regex("""(?i)(bearer\s+)[^\s,;"']+""")
    private val EMAIL_PATTERN = Regex("""\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b""", RegexOption.IGNORE_CASE)
    private val PHONE_PATTERN = Regex("""(?<!\w)\+?\d[\d ().-]{8,}\d(?!\w)""")
    private const val REDACTED = "[REDACTED]"
    private const val MIN_SECRET_LENGTH = 4
}
