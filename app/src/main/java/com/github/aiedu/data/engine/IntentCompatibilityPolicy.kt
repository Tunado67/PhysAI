package com.github.aiedu.data.engine

enum class ResponseIntent {
    DIRECT_ANSWER,
    EXPLANATION,
    EXAMPLE,
    CAUSAL_EXPLANATION,
    QUESTION,
    OTHER
}

enum class IntentCompatibility {
    COMPATIBLE,
    COMPATIBLE_STYLE,
    INCOMPATIBLE,
    UNKNOWN
}

data class IntentCompatibilityResult(
    val expectedIntent: SocraticReplyFormatter.ConversationIntent,
    val predictedIntent: SocraticReplyFormatter.ConversationIntent,
    val responseIntent: ResponseIntent,
    val compatibility: IntentCompatibility,
    val rejectionReason: String? = null
)

object IntentCompatibilityPolicy {
    fun inferResponseIntent(reply: String): ResponseIntent {
        val trimmed = reply.trim()
        val bodyForIntent = if (trimmed.endsWith("?")) {
            val preceding = trimmed.substringBeforeLast('?', "").trim()
            val lastSentenceBreak = Regex("""(?:(?<!\d)\.|(?<=\d)\.(?!\d)|!)(?=\s|$)""")
                .findAll(preceding)
                .lastOrNull()
                ?.range
                ?.first
            val clauseBreak = Regex(""",\s*(?:vậy|nên|theo em|em thử|hãy|còn)\b""", RegexOption.IGNORE_CASE)
                .find(preceding)
                ?.range
                ?.first
            when {
                lastSentenceBreak != null && lastSentenceBreak >= 20 ->
                    preceding.substring(0, lastSentenceBreak + 1).trim()
                clauseBreak != null && clauseBreak >= 28 ->
                    preceding.substring(0, clauseBreak).trim()
                else -> return ResponseIntent.QUESTION
            }
        } else {
            trimmed
        }
        val normalized = SocraticReplyFormatter.normalizeForIntent(bodyForIntent)
        return when {
            listOf("vi du", "tinh huong", "gia su", "minh hoa", "chang han").any(normalized::contains) ->
                ResponseIntent.EXAMPLE
            listOf(
                "do ", "vi ", "nen ", "khien ", "nguyen nhan", "va cham",
                "boi vi", "vi vay", "do do", "dan den", "dan toi", "tai vi", "boi le", "de "
            ).any(normalized::contains) ->
                ResponseIntent.CAUSAL_EXPLANATION
            listOf(
                "nghia la", "la ", "bao gom", "phu thuoc", "bien doi",
                "cho biet", "dac trung", "the hien", "duoc tinh", "bang "
            ).any(normalized::contains) ->
                ResponseIntent.EXPLANATION
            else -> if (normalized.length >= 20) ResponseIntent.DIRECT_ANSWER else ResponseIntent.OTHER
        }
    }

    fun classify(expected: SocraticReplyFormatter.ConversationIntent, question: String, reply: String): IntentCompatibilityResult {
        val normalizedReply = SocraticReplyFormatter.normalizeForIntent(reply)
        val predicted = SocraticReplyFormatter.classifyConversationIntent(reply)
        val response = inferResponseIntent(reply)

        val compatible = when (expected) {
            SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            SocraticReplyFormatter.ConversationIntent.SOLVE_PROBLEM ->
                response != ResponseIntent.QUESTION && normalizedReply.length >= 20
            SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ->
                response == ResponseIntent.EXPLANATION ||
                    response == ResponseIntent.CAUSAL_EXPLANATION ||
                    response == ResponseIntent.DIRECT_ANSWER ||
                    (response == ResponseIntent.EXAMPLE && normalizedReply.length >= 24)
            SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
                response == ResponseIntent.EXAMPLE ||
                    response == ResponseIntent.DIRECT_ANSWER ||
                    response == ResponseIntent.EXPLANATION ||
                    (response == ResponseIntent.CAUSAL_EXPLANATION &&
                        (Regex("""\d""").containsMatchIn(reply) || "vi du" in normalizedReply))
            SocraticReplyFormatter.ConversationIntent.COMPARE ->
                response != ResponseIntent.QUESTION &&
                    response != ResponseIntent.OTHER &&
                    normalizedReply.length >= 24 &&
                    listOf("giong", "khac", "phan biet", "so sanh", "trong khi", "con ", "nguoc lai")
                        .any(normalizedReply::contains)
            SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                response == ResponseIntent.CAUSAL_EXPLANATION ||
                    response == ResponseIntent.EXPLANATION ||
                    response == ResponseIntent.DIRECT_ANSWER
            SocraticReplyFormatter.ConversationIntent.GIVE_HINT,
            SocraticReplyFormatter.ConversationIntent.CHECK_UNDERSTANDING,
            SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION,
            SocraticReplyFormatter.ConversationIntent.CLARIFY_PREVIOUS_ANSWER,
            SocraticReplyFormatter.ConversationIntent.CHECK_UNITS ->
                response != ResponseIntent.OTHER
        }

        val compatibility = if (compatible) {
            if (predicted == expected) IntentCompatibility.COMPATIBLE else IntentCompatibility.COMPATIBLE_STYLE
        } else {
            IntentCompatibility.INCOMPATIBLE
        }
        return IntentCompatibilityResult(
            expectedIntent = expected,
            predictedIntent = predicted,
            responseIntent = response,
            compatibility = compatibility,
            rejectionReason = if (compatible) null else "intent_mismatch"
        )
    }
}
