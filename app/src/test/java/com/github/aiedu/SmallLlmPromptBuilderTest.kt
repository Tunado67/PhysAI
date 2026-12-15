package com.github.aiedu

import com.github.aiedu.data.engine.SmallLlmPromptBuilder
import com.github.aiedu.data.engine.SocraticReplyFormatter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallLlmPromptBuilderTest {
    private val activeTopic =
        "Phân biệt chuyển động Brown và chuyển động nhiệt của các phân tử."
    private val previousExplanation =
        "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong chất lỏng."

    @Test
    fun explainMorePromptUsesActiveTopicAndPriorExplanationWithoutMetaHeaders() {
        val prompt = SmallLlmPromptBuilder.quickActionPrompt(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            activeTopicQuestion = activeTopic,
            previousAssistantExplanation = previousExplanation
        )

        assertTrue(prompt.contains(activeTopic))
        assertTrue(prompt.contains(previousExplanation))
        assertTrue(prompt.contains("lặp lại nội dung"))
        assertFalse(prompt.contains("nội năng", ignoreCase = true))
        assertFalse(prompt.contains("Câu trả lời mới nhất:"))
        assertFalse(prompt.contains("Hỏi thêm:"))
    }

    @Test
    fun examplePromptRequestsOneOnTopicExampleAndOneCheckQuestion() {
        val prompt = SmallLlmPromptBuilder.quickActionPrompt(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            activeTopicQuestion = activeTopic,
            previousAssistantExplanation = previousExplanation
        )

        assertTrue(prompt.contains(activeTopic))
        assertTrue(prompt.contains("một ví dụ cụ thể"))
        assertTrue(prompt.contains("đúng một câu hỏi tự nhiên để kiểm tra"))
        assertFalse(prompt.contains("nội năng", ignoreCase = true))
    }

    @Test
    fun radioactiveFollowUpPromptLocksTheOriginalQuestionAndAssistantFormula() {
        val topic = "công thức tính số hạt còn lại phóng xạ"
        val explanation = "N = N₀·2^(−t/T) = N₀·e^(−λt), với λ = ln2/T."
        val prompt = SmallLlmPromptBuilder.quickActionPrompt(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            activeTopicQuestion = topic,
            previousAssistantExplanation = explanation
        )

        assertTrue(prompt.contains(topic))
        assertTrue(prompt.contains(explanation))
        assertTrue(prompt.contains("Giữ đúng chủ đề"))
        assertFalse(prompt.contains("Brown", ignoreCase = true))
        assertFalse(prompt.contains("chuyển động nhiệt", ignoreCase = true))
    }

    @Test
    fun quickActionPromptIncludesCurrentTurnContextAndForbidsReplayingHistory() {
        val problem = "Một khí bị nén và tỏa nhiệt; hãy xác định dấu của độ biến thiên nội năng."
        val question = "Vì sao nội năng lại giảm trong tình huống này?"
        val previous = "Khí bị nén nên nhận công; khí tỏa nhiệt nên Q âm."
        val recent = listOf(previous, "Ta đã xác định A dương và Q âm.")
        val prompt = SmallLlmPromptBuilder.quickActionPrompt(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            activeTopicQuestion = "Giải thích thêm",
            previousAssistantExplanation = previous,
            sessionId = "active-session",
            recentAssistantMessages = recent,
            activeProblemStatement = problem,
            latestUserQuestion = question,
            latestUserInput = "Giải thích thêm"
        )

        assertTrue(prompt.contains(problem))
        assertTrue(prompt.contains(question))
        assertTrue(prompt.contains("Tin nhắn mới nhất của em: Giải thích thêm"))
        assertTrue(prompt.contains(previous))
        assertTrue(recent.all(prompt::contains))
        assertTrue(prompt.contains("tuyệt đối không được lặp lại"))
        assertTrue(prompt.contains("đang hoạt động"))
    }

    @Test
    fun magneticExamplePromptIncludesAccurateLawConcreteSetupAndNaturalOpeningGuidance() {
        val prompt = SmallLlmPromptBuilder.quickActionPrompt(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            activeTopicQuestion = "quy tắc bàn tay trái",
            previousAssistantExplanation = "Thầy nói đơn giản nhé: lực từ tác dụng lên dây dẫn."
        )

        assertTrue(prompt.contains("F = BIl·sinθ"))
        assertTrue(prompt.contains("θ là góc giữa vectơ B và chiều dòng điện"))
        assertTrue(prompt.contains("l = 0,2 m"))
        assertTrue(prompt.contains("I = 2 A"))
        assertTrue(prompt.contains("B = 0,5 T"))
        assertTrue(prompt.contains("Tránh lặp lại cách mở đầu"))
        assertFalse(SmallLlmPromptBuilder.SYSTEM_INSTRUCTION.contains("Thầy nói đơn giản nhé:"))
    }

    @Test
    fun systemInstructionKeepsOrdinaryAnswersConcise() {
        assertTrue(SmallLlmPromptBuilder.SYSTEM_INSTRUCTION.contains("thông thường tối đa ba câu"))
        assertFalse(
            SmallLlmPromptBuilder.SYSTEM_INSTRUCTION.contains(
                "Viết bằng tiếng Việt tự nhiên trong 2–3 câu ngắn"
            )
        )
    }
}
