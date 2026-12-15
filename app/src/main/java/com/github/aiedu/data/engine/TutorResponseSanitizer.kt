package com.github.aiedu.data.engine

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.TutorResponseValidation

object TutorResponseSanitizer {
    private val reasoningBlockRegex = Regex(
        """<(?:think|reasoning)\b[^>]*>[\s\S]*?(?:</(?:think|reasoning)\s*>|$)""",
        RegexOption.IGNORE_CASE
    )
    private val reasoningTagRegex = Regex("""</?(?:think|reasoning)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val answerHeaderRegex = Regex("""Câu trả lời mới nhất\s*:\s*""", RegexOption.IGNORE_CASE)
    private val suggestionHeaderRegex = Regex("""Gợi ý\s*:\s*""", RegexOption.IGNORE_CASE)
    private val leadingArtifactRegex = Regex("""^\s*(?:(?:[:*]+|[-•]+|>+)\s*)+""")
    private val leakedSuffixRegex = Regex(
        """(?:Hỏi thêm\s*:|Nếu thiếu dữ kiện\b)[\s\S]*$""",
        RegexOption.IGNORE_CASE
    )
    private val leakedInstructionRegex = Regex(
        """(?im)(?:^|\s)\(?\s*(?:trả lời trực tiếp\b|không lặp lại câu hỏi\b|dựa trên thông tin đã cho\b)[^\r\n]*\)?\s*$"""
    )
    private val roboticOpeningRegex = Regex(
        """^\s*(?:(?:trong\s+tài\s+liệu(?:\s+học)?(?:\s+có\s+thông\s+tin\s+này)?|theo\s+tài\s+liệu)\s*[,:\-]\s*)+""",
        RegexOption.IGNORE_CASE
    )
    private val internalReasoningMarkers = listOf(
        "okay, let's tackle",
        "the student is working",
        "the question is about",
        "let me think",
        "let's reason",
        "i should",
        "we need to"
    )
    private val promptLeakMarkers = listOf(
        "viet bang tieng viet tu nhien trong 2 3 cau ngan",
        "chi giai thich trong tam duoc hoi",
        "tra loi truc tiep bang dinh nghia giai thich truoc",
        "chi dat cau hoi kiem tra neu that su can sau khi da tra loi",
        "thao tac nhanh dang can xu ly",
        "tin nhan moi nhat cua em",
        "thong thuong toi da ba cau",
        "requested response intent",
        "system prompt constraints",
        "developer prompt"
    )
    private val roleLabelRegex = Regex(
        """(?im)^\s*(?:system|developer|assistant|user)\s*:\s*\S"""
    )

    fun stripReasoningBlocks(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return reasoningTagRegex.replace(reasoningBlockRegex.replace(raw, ""), "").trim()
            .ifBlank { null }
    }

    fun isInternalReasoningDraft(text: String): Boolean {
        val normalized = text.lowercase()
        return internalReasoningMarkers.any(normalized::contains)
    }

    fun containsPromptLeakage(text: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(text)
        return roleLabelRegex.containsMatchIn(text) ||
                promptLeakMarkers.any(normalized::contains)
    }

    fun hasBalancedMathMarkup(text: String): Boolean =
        MathExpressionValidator.isValid(text)

    fun sanitize(raw: String?, fallback: String): String {
        return sanitizeWithProvenance(
            raw = raw,
            fallback = fallback,
            candidateSource = ResponseSource.UNKNOWN,
            fallbackSource = ResponseSource.FALLBACK
        ).text
    }

    fun sanitizeWithProvenance(
        raw: String?,
        fallback: String,
        candidateSource: ResponseSource,
        fallbackSource: ResponseSource
    ): TutorResponseValidation {
        val stripped = stripReasoningBlocks(raw)
        val promptLeaked = stripped?.let(::containsPromptLeakage) == true
        val cleaned = if (promptLeaked) null else stripMetaScaffolding(stripped)
        val mathValidation = cleaned?.let(MathExpressionValidator::validate)
        val mathValid = mathValidation == null || mathValidation.isValid
        val complete = cleaned
            ?.takeUnless(::isInternalReasoningDraft)
            ?.takeIf { mathValid }
            ?.let(::lastCompleteSentence)
            ?.takeIf(MathExpressionValidator::isValid)
        val rejectionReason = when {
            raw.isNullOrBlank() -> "empty_output"
            stripped.isNullOrBlank() -> "empty_after_reasoning_strip"
            promptLeaked -> "prompt_leakage"
            cleaned.isNullOrBlank() -> "sanitizer_removed_output"
            isInternalReasoningDraft(cleaned) -> "internal_reasoning_draft"
            !mathValid -> mathValidation.reason ?: "incomplete_math_expression"
            complete == null -> "incomplete_output"
            else -> null
        }
        val preparedFallback = stripMetaScaffolding(stripReasoningBlocks(fallback))
            ?: OnDeviceSocraticEngine.SAFE_FALLBACK_PROMPT
        val (guardedFallback, _) = OnDeviceSocraticEngine.antiSpoilerGuard(preparedFallback)
        val safeFallback = stripMetaScaffolding(stripReasoningBlocks(guardedFallback))
            ?: OnDeviceSocraticEngine.SAFE_FALLBACK_PROMPT
        if (complete == null) {
            return TutorResponseValidation(
                text = safeFallback,
                source = fallbackSource,
                candidateAccepted = false,
                fallbackActivated = fallbackSource == ResponseSource.FALLBACK,
                rejectionReason = rejectionReason
            )
        }
        val (guarded, _) = OnDeviceSocraticEngine.antiSpoilerGuard(complete)
        val sanitized = stripMetaScaffolding(stripReasoningBlocks(guarded))
        return if (sanitized == null) {
            TutorResponseValidation(
                text = safeFallback,
                source = fallbackSource,
                candidateAccepted = false,
                fallbackActivated = fallbackSource == ResponseSource.FALLBACK,
                rejectionReason = "safety_guard_removed_output"
            )
        } else {
            TutorResponseValidation(
                text = sanitized,
                source = candidateSource,
                candidateAccepted = candidateSource != ResponseSource.FALLBACK,
                fallbackActivated = candidateSource == ResponseSource.FALLBACK,
                rejectionReason = null
            )
        }
    }

    fun avoidRepeatedOpening(currentReply: String, previousAssistantReply: String?): String {
        val opening = "Thầy nói đơn giản nhé:"
        if (!previousAssistantReply.orEmpty().trimStart().startsWith(opening, ignoreCase = true)) {
            return currentReply
        }
        val trimmedReply = currentReply.trimStart()
        return if (trimmedReply.startsWith(opening, ignoreCase = true)) {
            trimmedReply.substring(opening.length).trimStart()
        } else {
            currentReply
        }
    }

    private fun stripMetaScaffolding(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val withoutInstructions = leakedInstructionRegex.replace(text, "")
        val withoutSuffix = leakedSuffixRegex.replace(withoutInstructions, "")
        val withoutHeaders = suggestionHeaderRegex.replace(
            answerHeaderRegex.replace(withoutSuffix, ""),
            ""
        )
        val withoutRoboticOpening = roboticOpeningRegex.replace(withoutHeaders, "")
        return leadingArtifactRegex.replace(withoutRoboticOpening, "").trim().ifBlank { null }
    }

    private fun lastCompleteSentence(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val end = Regex("""(?:(?<!\d)\.|(?<=\d)\.(?!\d)|[!?])(?=\s|$)""")
            .findAll(trimmed)
            .lastOrNull()
            ?.range
            ?.first
        if (end != null) {
            return trimmed.substring(0, end + 1).trim().ifBlank { null }
        }
        return if (looksLikeCompleteSingleStatement(trimmed)) trimmed else null
    }

    private fun looksLikeCompleteSingleStatement(text: String): Boolean {
        if (text.length < 12) return false
        val trimmed = text.trimEnd()
        if (trimmed.lastOrNull() in setOf(',', ':', ';', '-', '(', '[', '{', '=', '+', '*', '/', '\\')) {
            return false
        }
        val lastToken = trimmed.split(Regex("""\s+""")).lastOrNull().orEmpty()
        if (lastToken.length == 1 && lastToken[0].isLowerCase()) return false
        val lastWord = SocraticReplyFormatter.normalizeForIntent(trimmed)
            .split(' ')
            .lastOrNull()
            .orEmpty()
        return lastWord.isNotEmpty() && lastWord !in INCOMPLETE_TRAILING_WORDS
    }

    private val INCOMPLETE_TRAILING_WORDS = setOf(
        "va", "hoac", "nen", "thi", "la", "cua", "vi", "do", "khi", "neu", "de",
        "trong", "voi", "nhu", "bang", "tu", "den", "cho", "theo", "boi"
    )
}
