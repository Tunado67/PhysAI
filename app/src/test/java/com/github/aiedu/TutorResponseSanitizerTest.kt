package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.engine.TutorResponseSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorResponseSanitizerTest {
    @Test
    fun sanitizerKeepsLocalSourceOnlyWhenNonEmptyCompleteOutputSurvives() {
        val fallback = "Câu trả lời dự phòng hoàn chỉnh."
        val accepted = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = "Lực tổng hợp làm vật thay đổi vận tốc.",
            fallback = fallback,
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )
        val rejected = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = "<think>Let me think.",
            fallback = fallback,
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertEquals(ResponseSource.LOCAL_LLM, accepted.source)
        assertEquals(ResponseSource.FALLBACK, rejected.source)
        assertEquals(fallback, rejected.text)
        assertTrue(rejected.fallbackActivated)
    }

    @Test
    fun stripsClosedThinkBlockAndKeepsVietnameseTutorResponse() {
        val result = TutorResponseSanitizer.sanitize(
            raw = "<ThInK>\nOkay, let's tackle this problem.\n</think>\nEm hãy xác định dấu của công mà khí nhận nhé.",
            fallback = "Câu hỏi dự phòng không nên dùng."
        )

        assertEquals("Em hãy xác định dấu của công mà khí nhận nhé.", result)
        assertFalse(result.contains("<think", ignoreCase = true))
    }

    @Test
    fun dropsUnclosedThinkTailAndKeepsCompleteVietnameseResponse() {
        val result = TutorResponseSanitizer.sanitize(
            raw = "Em đã nêu đúng dữ kiện.\n<think>Okay, let's tackle this problem.",
            fallback = "Trong bài này, em hãy xác định dấu của công mà khí nhận nhé?"
        )

        assertEquals("Em đã nêu đúng dữ kiện.", result)
        assertFalse(result.contains("<think", ignoreCase = true))
    }

    @Test
    fun emptyOrEnglishReasoningOnlyOutputFallsBackToVietnameseTutorPrompt() {
        val fallback = "Trong bài này, em hãy xác định dấu của công mà khí nhận nhé?"
        val result = TutorResponseSanitizer.sanitize(
            raw = "<think>Okay, let's tackle this problem. The student is working on energy change.</think>",
            fallback = fallback
        )

        assertEquals(fallback, result)
        assertTrue(result.contains("em hãy"))
        assertFalse(result.contains("<think", ignoreCase = true))
    }

    @Test
    fun emptyPostStripOutputFallsBackToVietnameseTutorPrompt() {
        val fallback = "Trong bài này, em hãy xác định dấu của công mà khí nhận nhé?"
        val result = TutorResponseSanitizer.sanitize(
            raw = "<think>Chỉ có phần suy nghĩ nội bộ.</think>",
            fallback = fallback
        )

        assertEquals(fallback, result)
        assertTrue(result.contains("em hãy"))
    }

    @Test
    fun stripsLeakedMetaHeadersAndTrailingInstructions() {
        val result = TutorResponseSanitizer.sanitize(
            raw = "Gợi ý: Câu trả lời mới nhất: Chuyển động Brown là chuyển động hỗn loạn của hạt phấn. " +
                "Hỏi thêm: Chiều hướng của thế năng tương tác? Nếu thiếu dữ kiện, hãy hỏi một câu ngắn.",
            fallback = "Mình sẽ giải thích tiếp về chuyển động Brown nhé."
        )

        assertEquals("Chuyển động Brown là chuyển động hỗn loạn của hạt phấn.", result)
        assertFalse(result.contains("Câu trả lời mới nhất"))
        assertFalse(result.contains("Hỏi thêm"))
        assertFalse(result.contains("Nếu thiếu dữ kiện"))
    }

    @Test
    fun rejectsTheExactLeakedGenerationDirective() {
        val result = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ. " +
                "Viết bằng tiếng Việt tự nhiên trong 2–3 câu ngắn",
            fallback = "Chuyển động Brown do các phân tử môi trường va chạm với hạt nhỏ.",
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertEquals(ResponseSource.FALLBACK, result.source)
        assertFalse(result.candidateAccepted)
        assertEquals("prompt_leakage", result.rejectionReason)
        assertFalse(result.text.contains("Viết bằng tiếng Việt tự nhiên"))
    }

    @Test
    fun keepsOrdinaryVietnameseExplanatoryLanguage() {
        val sentence = "Hãy giải thích bằng tiếng Việt tự nhiên vì các phân tử nước va chạm vào hạt phấn."
        val result = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = sentence,
            fallback = "Câu trả lời dự phòng.",
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertEquals(sentence, result.text)
        assertEquals(ResponseSource.LOCAL_LLM, result.source)
        assertTrue(result.candidateAccepted)
    }

    @Test
    fun stripsEchoedParentheticalInstructionsAndRoboticDocumentOpenings() {
        val result = TutorResponseSanitizer.sanitize(
            raw = "Trong tài liệu học, quy tắc nắm tay phải xác định chiều của B. " +
                "(Trả lời trực tiếp, không lặp lại câu hỏi, dựa trên thông tin đã cho.",
            fallback = "Câu trả lời dự phòng."
        )

        assertEquals("quy tắc nắm tay phải xác định chiều của B.", result)
        assertFalse(result.contains("Trả lời trực tiếp"))
        assertFalse(result.contains("dựa trên thông tin đã cho"))

        val accordingToResult = TutorResponseSanitizer.sanitize(
            raw = "Theo tài liệu, quy tắc này xác định chiều của từ trường.",
            fallback = "Câu trả lời dự phòng."
        )
        assertEquals("quy tắc này xác định chiều của từ trường.", accordingToResult)
    }

    @Test
    fun stripsLeadingPunctuationAndOrphanedMarkdownMarkers() {
        val artifacts = listOf(":* ", "*: ", ": ", "- ", "* ")

        for (artifact in artifacts) {
            val result = TutorResponseSanitizer.sanitize(
                raw = "${artifact}Quy tắc bàn tay trái xác định chiều lực từ.",
                fallback = "Câu trả lời dự phòng."
            )

            assertEquals("Quy tắc bàn tay trái xác định chiều lực từ.", result)
        }
    }

    @Test
    fun trimsIncompleteTrailingFragmentToLastCompleteSentence() {
        val result = TutorResponseSanitizer.sanitize(
            raw = "Các phân tử nước luôn chuyển động. Hạt phấn rung lắc vì các hạt n",
            fallback = "Mình sẽ giải thích chuyển động Brown bằng ví dụ nhé."
        )

        assertEquals("Các phân tử nước luôn chuyển động.", result)
        assertFalse(result.endsWith("hạt n"))
    }

    @Test
    fun keepsDecimalNumbersAndFormulaTextWhileTrimmingOnlyAnIncompleteTail() {
        val result = TutorResponseSanitizer.sanitize(
            raw = "Mẫu có 2.5 J năng lượng. Dùng N = N₀·2^(−t/T). Phần cuối chưa hoàn",
            fallback = "Câu dự phòng hoàn chỉnh."
        )

        assertEquals("Mẫu có 2.5 J năng lượng. Dùng N = N₀·2^(−t/T).", result)
    }

    @Test
    fun incompleteOnlyOutputSafelyUsesFallback() {
        val fallback = "Mình sẽ giải thích chuyển động Brown bằng ví dụ nhé."
        val result = TutorResponseSanitizer.sanitize(
            raw = "- Chuyển động Brown là chuyển động hỗn loạn của các hạt n",
            fallback = fallback
        )

        assertEquals(fallback, result)
    }

    @Test
    fun repeatedTeacherOpeningIsRemovedOnlyWhenPreviousTurnUsedIt() {
        val previous = "Thầy nói đơn giản nhé: Công thức lực từ là F = BIl·sinθ."
        val current = "Thầy nói đơn giản nhé: Góc θ nằm giữa B và chiều dòng điện."

        val withoutRepeat = TutorResponseSanitizer.avoidRepeatedOpening(current, previous)
        val firstUse = TutorResponseSanitizer.avoidRepeatedOpening(current, "Công thức lực từ là F = BIl·sinθ.")

        assertEquals("Góc θ nằm giữa B và chiều dòng điện.", withoutRepeat)
        assertEquals(current, firstUse)
        assertFalse(withoutRepeat.startsWith("Thầy nói đơn giản nhé:"))
    }
}
