package com.github.aiedu.data.engine

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.ResponseValidationContract
import com.github.aiedu.data.TutorResponseValidation
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.responseValidationContract

object TutorResponseValidator {
    fun validateFinalResponse(
        question: String,
        candidate: String?,
        fallback: String
    ): String = validateFinalResponseWithProvenance(
        question = question,
        candidate = candidate,
        candidateSource = ResponseSource.UNKNOWN,
        fallback = fallback,
        fallbackSource = ResponseSource.FALLBACK
    ).text

    fun validateFinalResponseWithProvenance(
        question: String,
        candidate: String?,
        candidateSource: ResponseSource,
        fallback: String,
        fallbackSource: ResponseSource,
        turnContext: TurnExecutionContext? = null
    ): TutorResponseValidation {
        val safeFallback = TutorResponseSanitizer.sanitize(
            fallback,
            OnDeviceSocraticEngine.SAFE_FALLBACK_PROMPT
        )
        val rawCandidate = TutorResponseSanitizer.stripReasoningBlocks(candidate)
            ?: return useFallback(
                safeFallback,
                fallbackSource,
                "empty_or_reasoning_only_output",
                predicates = mapOf("non_empty_output" to false)
            )
        if (!TutorResponseSanitizer.hasBalancedMathMarkup(rawCandidate)) {
            return useFallback(
                safeFallback,
                fallbackSource,
                "unbalanced_math_markup",
                predicates = mapOf(
                    "non_empty_output" to true,
                    "balanced_math_markup" to false
                )
            )
        }

        val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = rawCandidate,
            fallback = safeFallback,
            candidateSource = candidateSource,
            fallbackSource = fallbackSource
        )
        if (sanitized.fallbackActivated) {
            return sanitized.copy(
                predicateResults = mapOf(
                    "non_empty_output" to true,
                    "balanced_math_markup" to true,
                    "sanitizer_passed" to false
                )
            )
        }
        var reply = sanitized.text
        val contract = turnContext?.validationContract ?: ResponseValidationContract.NUMERICAL_PROBLEM
        val relevant = isSemanticallyRelevant(question, reply, turnContext, contract)
        val noContradiction = !hasPhysicsContradiction(reply) &&
            !PhysicsTermResolver.hasKelvinSemanticConfusion(question, reply)
        var evidence = turnContext?.let { assessEvidence(reply, it.currentEvidence) }
            ?: EvidenceAssessment(true, true)
        val partialEvidenceRecovery = evidence.supportedReply != null && !evidence.coverageComplete
        if (partialEvidenceRecovery) {
            reply = "${evidence.supportedReply} Tài liệu hiện có chưa đủ căn cứ cho phần còn lại."
            evidence = assessEvidence(reply.substringBefore(" Tài liệu hiện có chưa đủ căn cứ"), turnContext?.currentEvidence.orEmpty())
        }
        val evidenceFaithful = evidence.fullySupported
        val evidenceDisclosure = hasSupplementaryDisclosure(reply)
        val predicates = mapOf(
            "non_empty_output" to true,
            "balanced_math_markup" to true,
            "sanitizer_passed" to true,
            "semantic_relevance" to (relevant && noContradiction),
            "evidence_faithfulness" to evidenceFaithful,
            "evidence_disclosure" to evidenceDisclosure,
            "evidence_coverage" to evidence.coverageComplete,
            "evidence_partial_recovery" to partialEvidenceRecovery
        )
        val rejectionReason = when {
            !relevant -> "unrelated_content"
            !noContradiction -> "factual_incorrectness"
            !evidence.coverageComplete && !evidenceDisclosure && !partialEvidenceRecovery -> "insufficient_evidence"
            else -> null
        }
        return if (rejectionReason != null) {
            useFallback(
                if (rejectionReason == "insufficient_evidence") EVIDENCE_LIMITATION_REPLY else safeFallback,
                fallbackSource,
                rejectionReason,
                predicates = predicates
            )
        } else {
            TutorResponseValidation(
                text = reply,
                source = sanitized.source,
                candidateAccepted = sanitized.candidateAccepted,
                fallbackActivated = sanitized.fallbackActivated,
                predicateResults = predicates
            )
        }
    }

    fun validate(
        question: String,
        intent: SocraticReplyFormatter.ConversationIntent,
        candidate: String?,
        previousAssistantReply: String,
        fallback: String
    ): String = validateWithProvenance(
        question = question,
        intent = intent,
        candidate = candidate,
        candidateSource = ResponseSource.UNKNOWN,
        previousAssistantReply = previousAssistantReply,
        fallback = fallback,
        fallbackSource = ResponseSource.FALLBACK
    ).text

    fun validateWithProvenance(
        question: String,
        intent: SocraticReplyFormatter.ConversationIntent,
        candidate: String?,
        candidateSource: ResponseSource,
        previousAssistantReply: String,
        fallback: String,
        fallbackSource: ResponseSource,
        turnContext: TurnExecutionContext? = null
    ): TutorResponseValidation {
        val safeFallback = TutorResponseSanitizer.sanitize(
            fallback,
            OnDeviceSocraticEngine.SAFE_FALLBACK_PROMPT
        )
        val rawCandidate = TutorResponseSanitizer.stripReasoningBlocks(candidate)
            ?: return useFallback(
                safeFallback,
                fallbackSource,
                "empty_or_reasoning_only_output",
                predicates = mapOf("non_empty_output" to false)
            )
        if (!TutorResponseSanitizer.hasBalancedMathMarkup(rawCandidate)) {
            return useFallback(
                safeFallback,
                fallbackSource,
                "unbalanced_math_markup",
                predicates = mapOf(
                    "non_empty_output" to true,
                    "balanced_math_markup" to false
                )
            )
        }

        val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = rawCandidate,
            fallback = safeFallback,
            candidateSource = candidateSource,
            fallbackSource = fallbackSource
        )
        if (sanitized.fallbackActivated) {
            return sanitized.copy(
                predicateResults = mapOf(
                    "non_empty_output" to true,
                    "balanced_math_markup" to true,
                    "sanitizer_passed" to false
                )
            )
        }
        var reply = sanitized.text
        val resolvedIntent = turnContext?.resolvedIntent ?: intent
        val contract = turnContext?.validationContract ?: responseValidationContract(
            resolvedIntent,
            turnContext?.topicTransition.orEmpty()
        )
        val compatibility = IntentCompatibilityPolicy.classify(resolvedIntent, question, reply)
        val semanticRelevant = isSemanticallyRelevant(question, reply, turnContext, contract)
        val factualCorrect = !hasPhysicsFactualError(reply) &&
            !PhysicsTermResolver.hasKelvinSemanticConfusion(question, reply)
        var evidence = turnContext?.let { assessEvidence(reply, it.currentEvidence) }
            ?: EvidenceAssessment(true, true)
        val partialEvidenceRecovery = evidence.supportedReply != null && !evidence.coverageComplete
        if (partialEvidenceRecovery) {
            reply = "${evidence.supportedReply} Tài liệu hiện có chưa đủ căn cứ cho phần còn lại."
            evidence = assessEvidence(reply.substringBefore(" Tài liệu hiện có chưa đủ căn cứ"), turnContext?.currentEvidence.orEmpty())
        }
        val evidenceFaithful = evidence.fullySupported
        val evidenceDisclosure = hasSupplementaryDisclosure(reply)
        val nonRepetitive = isNonRepetitive(contract, reply, previousAssistantReply, turnContext)
        val contractSatisfied = matchesContract(
            contract = contract,
            question = question,
            resolvedIntent = resolvedIntent,
            reply = reply
        )
        val intentCompatible = compatibility.rejectionReason == null
        val predicates = mapOf(
            "non_empty_output" to true,
            "balanced_math_markup" to true,
            "sanitizer_passed" to true,
            "semantic_relevance" to semanticRelevant,
            "factual_correctness" to factualCorrect,
            "evidence_faithfulness" to evidenceFaithful,
            "evidence_disclosure" to evidenceDisclosure,
            "evidence_coverage" to evidence.coverageComplete,
            "evidence_partial_recovery" to partialEvidenceRecovery,
            "intent_compatibility" to intentCompatible,
            "contract_satisfied" to contractSatisfied,
            "non_repetitive" to nonRepetitive
        )
        val rejectionReason = when {
            !semanticRelevant -> "unrelated_content"
            !factualCorrect -> "factual_incorrectness"
            !evidence.coverageComplete && !evidenceDisclosure && !partialEvidenceRecovery -> "insufficient_evidence"
            !intentCompatible -> compatibility.rejectionReason
            !nonRepetitive || !contractSatisfied -> "intent_mismatch"
            else -> null
        }
        if (rejectionReason != null) {
            return useFallback(
                if (rejectionReason == "insufficient_evidence") EVIDENCE_LIMITATION_REPLY else safeFallback,
                fallbackSource,
                rejectionReason,
                compatibility,
                predicates
            )
        }
        return TutorResponseValidation(
            text = reply,
            source = sanitized.source,
            candidateAccepted = sanitized.candidateAccepted,
            fallbackActivated = sanitized.fallbackActivated,
            expectedIntent = compatibility.expectedIntent.name,
            predictedIntent = compatibility.predictedIntent.name,
            responseIntent = compatibility.responseIntent.name,
            compatibilityResult = compatibility.compatibility.name,
            predicateResults = predicates
        )
    }

    private fun useFallback(
        text: String,
        source: ResponseSource,
        reason: String,
        compatibility: IntentCompatibilityResult? = null,
        predicates: Map<String, Boolean> = emptyMap()
    ) = TutorResponseValidation(
        text = text,
        source = source,
        candidateAccepted = false,
        fallbackActivated = source == ResponseSource.FALLBACK,
        rejectionReason = reason,
        expectedIntent = compatibility?.expectedIntent?.name,
        predictedIntent = compatibility?.predictedIntent?.name,
        responseIntent = compatibility?.responseIntent?.name,
        compatibilityResult = compatibility?.compatibility?.name,
        predicateResults = predicates
    )

    private fun isSemanticallyRelevant(
        question: String,
        reply: String,
        turnContext: TurnExecutionContext?,
        contract: ResponseValidationContract
    ): Boolean {
        val questionTopics = ConversationTopicResolver.resolveSemanticTopics(
            listOfNotNull(
                question,
                turnContext?.relevantTopicContext,
                turnContext?.activeReferent
            ).joinToString(" ")
        ).ifEmpty {
            turnContext?.semanticTopicId
                ?.removePrefix("comparison:")
                ?.split('+')
                ?.filter(String::isNotBlank)
                ?.toSet()
                .orEmpty()
        }
        val replyTopics = ConversationTopicResolver.resolveSemanticTopics(reply)
        if (questionTopics.isNotEmpty() && replyTopics.isNotEmpty()) {
            return replyTopics.all { rTopic ->
                questionTopics.any { qTopic ->
                    ConversationTopicResolver.areTopicsRelated(setOf(qTopic), setOf(rTopic))
                }
            }
        }
        if (questionTopics.isEmpty() && replyTopics.isNotEmpty()) {
            val normalizedQuestion = SocraticReplyFormatter.normalizeForIntent(question)
            // Keep legacy Newton's 2nd law / Brownian guard for questions outside the 4 KG chapters
            if ("newton" in normalizedQuestion && "brownian_motion" in replyTopics) return false
        }
        if (contract == ResponseValidationContract.NUMERICAL_PROBLEM ||
            contract == ResponseValidationContract.GENERAL_FOLLOW_UP
        ) {
            return true
        }
        val questionTerms = meaningfulTerms(question)
        if (questionTerms.isEmpty()) return true
        val normalizedReply = SocraticReplyFormatter.normalizeForIntent(reply)
        return questionTerms.any(normalizedReply::contains) || replyTopics.isEmpty()
    }

    private fun hasPhysicsFactualError(reply: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(reply)
        val hasMalformedRadioactiveExponent =
            Regex("""2\s*\^\s*\(?[−-]t\s*/\s*λ\)?""").containsMatchIn(reply)
        val hasFabricatedCitation =
            Regex("""(?i)\b(?:theo\s+)?(?:sgk|sách\s+giáo\s+khoa)[^.\n]{0,30}\btrang\s+\d+""")
                .containsMatchIn(reply)
        return "luc tu thong" in normalized || hasMalformedRadioactiveExponent || hasFabricatedCitation
    }

    private fun hasPhysicsContradiction(reply: String): Boolean = hasPhysicsFactualError(reply)

    private fun hasSupplementaryDisclosure(reply: String): Boolean =
        Regex(
            """(?i)^\s*(?:kiến thức mở rộng|thông tin bổ sung|ngoài phạm vi tài liệu)\s*[:—-]"""
        ).containsMatchIn(reply)

    private data class EvidenceAssessment(
        val fullySupported: Boolean,
        val coverageComplete: Boolean,
        val supportedReply: String? = null
    )

    /** Compare each answer clause with the union of this turn's retrieved passages. */
    private fun assessEvidence(reply: String, passages: List<String>): EvidenceAssessment {
        if (passages.isEmpty()) return EvidenceAssessment(false, false)
        val evidenceText = passages.joinToString(" ")
        val evidenceTerms = meaningfulTerms(evidenceText)
        val claimTexts = reply.split(Regex("(?<=[.!?])\\s+|;"))
            .map(String::trim)
            .filter { meaningfulTerms(it).size >= MIN_EVIDENCE_TERMS }
        if (claimTexts.isEmpty()) return EvidenceAssessment(false, false)
        val support = claimTexts.map { claimText ->
            val claim = meaningfulTerms(claimText)
            val shared = claim.intersect(evidenceTerms).size
            shared >= MIN_EVIDENCE_TERMS && shared.toDouble() / claim.size >= MIN_EVIDENCE_COVERAGE
        }
        val complete = support.all { it }
        val supportedReply = claimTexts.zip(support).filter { it.second }.joinToString(" ")
            .takeIf { it.isNotBlank() && !complete }
        return EvidenceAssessment(
            fullySupported = complete,
            coverageComplete = complete,
            supportedReply = supportedReply
        )
    }

    private fun isNonRepetitive(
        contract: ResponseValidationContract,
        reply: String,
        previousAssistantReply: String,
        turnContext: TurnExecutionContext?
    ): Boolean {
        if (previousAssistantReply.isBlank()) return true
        if (turnContext?.topicTransition == "NEW_TOPIC" || turnContext?.topicTransition == "NEW_COMPARISON") {
            return true
        }
        if (contract != ResponseValidationContract.EXPLAIN_MORE) return true
        return !SocraticReplyFormatter.isRepeatedAssistantReply(reply, previousAssistantReply) &&
                novelContentWords(reply, previousAssistantReply) >= MIN_NOVEL_WORDS
    }

    private fun matchesContract(
        contract: ResponseValidationContract,
        question: String,
        resolvedIntent: SocraticReplyFormatter.ConversationIntent,
        reply: String
    ): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(reply)
        val normalizedQuestion = SocraticReplyFormatter.normalizeForIntent(question)
        return when (contract) {
            ResponseValidationContract.COMPARE ->
                listOf("giong", "khac", "phan biet", "so sanh", "trong khi", "con ", "nguoc lai")
                    .any(normalized::contains) && normalized.length >= MIN_DIRECT_ANSWER_LENGTH

            ResponseValidationContract.WHY ->
                hasCausalExplanation(normalized) && normalized.length >= MIN_DIRECT_ANSWER_LENGTH

            ResponseValidationContract.GIVE_EXAMPLE ->
                listOf("vi du", "tinh huong", "gia su", "minh hoa", "chang han").any(normalized::contains) ||
                        (Regex("""\d""").containsMatchIn(reply) && normalized.length >= MIN_DIRECT_ANSWER_LENGTH)

            ResponseValidationContract.EXPLAIN_MORE ->
                normalized.length >= MIN_DIRECT_ANSWER_LENGTH

            ResponseValidationContract.NUMERICAL_PROBLEM ->
                normalized.length >= 16

            ResponseValidationContract.NEW_CONCEPT ->
                normalized.length >= MIN_DIRECT_ANSWER_LENGTH &&
                        hasCompleteFirstLawConventionsIfStarted(normalizedQuestion, reply, normalized)

            ResponseValidationContract.GENERAL_FOLLOW_UP ->
                when (resolvedIntent) {
                    SocraticReplyFormatter.ConversationIntent.COMPARE ->
                        listOf("giong", "khac", "phan biet", "so sanh", "trong khi", "con ", "nguoc lai")
                            .any(normalized::contains) && normalized.length >= MIN_DIRECT_ANSWER_LENGTH

                    SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                        hasCausalExplanation(normalized) && normalized.length >= MIN_DIRECT_ANSWER_LENGTH

                    else -> normalized.length >= 16
                }
        }
    }

    private fun hasCompleteFirstLawConventionsIfStarted(
        normalizedQuestion: String,
        reply: String,
        normalizedReply: String
    ): Boolean {
        val isGeneralFirstLawDef = ("nguyen li 1" in normalizedQuestion || "nguyen ly 1" in normalizedQuestion ||
                "nguyen li i" in normalizedQuestion || "nguyen ly i" in normalizedQuestion) &&
                "la gi" in normalizedQuestion
        if (!isGeneralFirstLawDef) return true
        val hasPosA = Regex("""A\s*>\s*0""", RegexOption.IGNORE_CASE).containsMatchIn(reply) ||
                ("a duong" in normalizedReply && "nhan cong" in normalizedReply)
        val hasPosQ = Regex("""Q\s*>\s*0""", RegexOption.IGNORE_CASE).containsMatchIn(reply) ||
                ("q duong" in normalizedReply && "nhan nhiet" in normalizedReply)
        if (!(hasPosA && hasPosQ)) return true
        val hasNegA = Regex("""A\s*<\s*0""", RegexOption.IGNORE_CASE).containsMatchIn(reply) ||
                ("a am" in normalizedReply && "thuc hien cong" in normalizedReply)
        val hasNegQ = Regex("""Q\s*<\s*0""", RegexOption.IGNORE_CASE).containsMatchIn(reply) ||
                ("q am" in normalizedReply && ("truyen nhiet" in normalizedReply || "toa nhiet" in normalizedReply))
        return hasNegA && hasNegQ
    }

    private fun hasCausalExplanation(normalized: String): Boolean =
        listOf(
            "do ", "vi ", "nen ", "khien ", "nguyen nhan", "va cham",
            "boi vi", "vi vay", "do do", "dan den", "dan toi", "ket qua la",
            "tu do", "tai vi", "boi le", "nho ", "chinh vi", "gay ra",
            "tao ra", "lam cho", "de "
        ).any(normalized::contains)

    private fun meaningfulTerms(text: String): Set<String> {
        val words = SocraticReplyFormatter.normalizeForIntent(text)
            .split(' ')
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
        val formulaSymbols = Regex(
            "(?<![\\p{L}])[Δδ]?[UuTt](?![\\p{L}])|(?<![\\p{L}])[AQWMCJaqwmcjKk](?![\\p{L}])"
        ).findAll(text)
            .map { it.value.replace(Regex("\\s+"), "").lowercase() }
            .toSet()
        return words + formulaSymbols
    }

    private fun novelContentWords(candidate: String, previous: String): Int {
        val candidateWords = SocraticReplyFormatter.normalizeForIntent(candidate)
            .split(' ')
            .filter { it.length > 3 }
            .toSet()
        val previousWords = SocraticReplyFormatter.normalizeForIntent(previous)
            .split(' ')
            .filter { it.length > 3 }
            .toSet()
        return candidateWords.minus(previousWords).size
    }

    private val STOP_WORDS = setOf(
        "la", "gi", "the", "nao", "nhu", "cua", "cho", "voi", "mot", "cac",
        "duoc", "nay", "khi", "neu", "thi", "trong", "ngoai", "hay", "hoac",
        "tai", "sao", "giai", "thich", "them", "noi", "hon", "minh", "em",
        "anh", "chi", "ban", "thay", "co", "hoi", "cau", "ve", "bang", "tu",
        "den", "ra", "vao", "len", "xuong", "sao", "phai", "khong", "co"
    )
    private const val MIN_NOVEL_WORDS = 3
    private const val MIN_DIRECT_ANSWER_LENGTH = 20
    private const val MIN_EVIDENCE_TERMS = 2
    private const val MIN_EVIDENCE_COVERAGE = 0.45
    private const val EVIDENCE_LIMITATION_REPLY =
        "Tài liệu hiện có chưa đủ dữ kiện để xác nhận câu trả lời. Em có thể bổ sung điều kiện hoặc dữ kiện của bài không?"
}
