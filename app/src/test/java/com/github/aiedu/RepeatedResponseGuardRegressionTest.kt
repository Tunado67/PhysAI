package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TopicTransition
import com.github.aiedu.data.engine.TutorResponseValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatedResponseGuardRegressionTest {

    // A. Same deterministic response repeated in consecutive turns -> correctly detected
    @Test
    fun caseA_sameDeterministicResponseInConsecutiveTurnsIsDetected() {
        val reply = "Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí do phân tử môi trường va chạm không cân bằng."
        val res = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
            question = "Giải thích thêm",
            reply = reply,
            previousAssistantReply = reply,
            intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            facts = listOf(
                "Chuyển động nhiệt là chuyển động hỗn loạn không ngừng của chính các phân tử, nguyên tử cấu tạo nên vật.",
                reply
            ),
            responseSource = ResponseSource.RULE_BASED
        )
        assertFalse(res.candidateAccepted)
        assertEquals("repeated_assistant_reply_recovered", res.rejectionReason)
        assertNotEquals(reply, res.text)
    }

    // B. Different deterministic responses in consecutive turns -> both accepted
    @Test
    fun caseB_differentDeterministicResponsesInConsecutiveTurnsAreBothAccepted() {
        val turn1 = "Nguyên lí I nhiệt động lực học: ΔU = A + Q, trong đó A là công hệ nhận và Q là nhiệt lượng hệ nhận."
        val turn2 = "Theo quy ước dấu, A > 0 khi hệ nhận công và A < 0 khi hệ thực hiện công; Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt."

        val r1 = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
            question = "Nguyên lí I nhiệt động lực học là gì?",
            reply = turn1,
            previousAssistantReply = null,
            responseSource = ResponseSource.RULE_BASED
        )
        val r2 = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
            question = "Giải thích thêm",
            reply = turn2,
            previousAssistantReply = r1.text,
            responseSource = ResponseSource.RULE_BASED
        )
        assertTrue(r1.candidateAccepted)
        assertEquals(ResponseSource.RULE_BASED, r1.source)
        assertTrue(r2.candidateAccepted)
        assertEquals(ResponseSource.RULE_BASED, r2.source)
    }

    // C. Same response for different questions -> determined by semantic relevance, not source label alone
    @Test
    fun caseC_sameResponseForDifferentQuestionsCheckedBySemanticRelevance() {
        val reply = "Từ thông qua diện tích S là Φ = BS·cosα, đơn vị weber (Wb)."
        val onTopic = TutorResponseValidator.validateWithProvenance(
            question = "Từ thông là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = reply,
            candidateSource = ResponseSource.RULE_BASED,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertTrue(onTopic.candidateAccepted)

        val offTopic = TutorResponseValidator.validateWithProvenance(
            question = "Chu kì bán rã phóng xạ là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = reply,
            candidateSource = ResponseSource.RULE_BASED,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertFalse(offTopic.candidateAccepted)
        assertEquals("unrelated_content", offTopic.rejectionReason)
    }

    // D. LLM rejection followed by deterministic fallback -> no infinite retry/fallback loop
    @Test
    fun caseD_llmRejectionFollowedByDeterministicRecoveryDoesNotLoop() {
        val previous = "Nguyên nhân là quá trình vật lí làm thay đổi đại lượng trong câu hỏi; hãy lần theo tác động trực tiếp trước khi xét hệ quả."
        val res = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
            question = "Tại sao?",
            reply = previous,
            previousAssistantReply = previous,
            intent = SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            facts = emptyList(),
            responseSource = ResponseSource.LOCAL_LLM
        )
        assertFalse(res.candidateAccepted)
        assertNotEquals(previous, res.text)
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(res.text, previous))
    }

    // E. Same turn retried internally -> not counted as a new conversation response
    @Test
    fun caseE_sameTurnRetryDoesNotCompareAgainstItself() {
        val priorTurnReply = "Định luật Boyle cho quá trình đẳng nhiệt của một lượng khí xác định: pV = hằng số."
        val retriedReply = "Trong quá trình đẳng áp của một lượng khí xác định, thể tích tỉ lệ thuận với nhiệt độ tuyệt đối: V/T = hằng số."

        // Retrying the same turn compares only against the prior turn's persisted reply, never against the rejected attempt of the same turn
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(retriedReply, priorTurnReply))
        val validated = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
            question = "Giải thích thêm",
            reply = retriedReply,
            previousAssistantReply = priorTurnReply,
            intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            responseSource = ResponseSource.LOCAL_LLM
        )
        assertTrue(validated.candidateAccepted)
        assertEquals(ResponseSource.LOCAL_LLM, validated.source)
    }

    // F. Different sessions -> duplicate history does not leak between sessions
    @Test
    fun caseF_differentSessionsDoNotLeakDuplicateHistory() {
        val session1Reply = "Nhiệt dung riêng c có đơn vị J/(kg·K), đặc trưng cho nhiệt lượng cần làm thay đổi 1 kg chất thêm 1 K."
        // In a new session, previousAssistantReply is null/empty (no cross-session leakage)
        val newSessionRes = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
            question = "Nhiệt dung riêng là gì?",
            reply = session1Reply,
            previousAssistantReply = null,
            responseSource = ResponseSource.RULE_BASED
        )
        assertTrue(newSessionRes.candidateAccepted)

        // Even within one session, switching to a NEW_TOPIC clears preserveResponseRequirements
        val topicSwitch = ConversationTopicResolver.resolve(
            message = "Từ thông là gì?",
            previousUserMessage = "Nhiệt dung riêng là gì?",
            activeTopicBefore = "Nhiệt dung riêng là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
        )
        assertEquals(TopicTransition.NEW_TOPIC, topicSwitch.transition)
        assertFalse(topicSwitch.preserveResponseRequirements)
    }

    // G. Formula responses with different values, units, or conditions -> not classified as duplicates
    @Test
    fun caseG_formulaResponsesWithDifferentValuesUnitsOrConditionsAreNotDuplicates() {
        val positiveWork = "Theo quy ước dấu của nguyên lí I nhiệt động lực học, hệ nhận công nên A > 0 và nhận nhiệt nên Q > 0, suy ra ΔU = A + Q."
        val negativeWork = "Theo quy ước dấu của nguyên lí I nhiệt động lực học, hệ thực hiện công nên A < 0 và tỏa nhiệt nên Q < 0, suy ra ΔU = A + Q."
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(negativeWork, positiveWork))

        val calc1 = "Áp dụng công thức Q = mcΔt với m = 0,5 kg, c = 4200 J/(kg·K) và Δt = 20 K, ta tính được nhiệt lượng Q = 42000 J."
        val calc2 = "Áp dụng công thức Q = mcΔt với m = 1,5 kg, c = 4200 J/(kg·K) và Δt = 30 K, ta tính được nhiệt lượng Q = 189000 J."
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(calc2, calc1))

        val decayBase2 = "Theo định luật phóng xạ, số hạt nhân chưa phân rã còn lại tại thời điểm t được tính theo công thức N = N₀·2^(−t/T)."
        val decayExp = "Theo định luật phóng xạ, số hạt nhân chưa phân rã còn lại tại thời điểm t được tính theo công thức N = N₀·e^(−λt)."
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(decayExp, decayBase2))
    }
}
