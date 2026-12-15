package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.ResponseValidationContract
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.TurnLifecycle
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.SocraticReplyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnrelatedContentRootCauseTest {
    private val answer =
        "Đó là nhiệt lượng: năng lượng truyền giữa hai vật do chênh lệch nhiệt độ."

    @Test
    fun newUngroundedQuestionIsClassifiedAsRelevantButInsufficientEvidence() {
        val question = "Sự trao đổi năng lượng khi hai vật có nhiệt độ chênh lệch được gọi là gì?"
        val result = validate(
            question = question,
            transition = "NEW_TOPIC",
            referent = question,
            turnId = "new-1"
        )

        assertFalse(result.candidateAccepted)
        assertTrue(ConversationTopicResolver.resolveSemanticTopics(question).isEmpty())
        assertTrue(ConversationTopicResolver.resolveSemanticTopics(answer).isNotEmpty())
        assertEquals("insufficient_evidence", result.rejectionReason)
        assertTrue(result.predicateResults["semantic_relevance"] == true)
        assertTrue(result.predicateResults["evidence_faithfulness"] == false)
    }

    @Test
    fun continuingUngroundedFollowUpDoesNotBecomeUnrelatedContent() {
        val referent = "Sự trao đổi năng lượng giữa hai vật do chênh lệch nhiệt độ"
        val result = validate(
            question = "Vậy đại lượng truyền đi được gọi là gì?",
            transition = "FOLLOW_UP",
            referent = referent,
            turnId = "follow-up-2"
        )

        assertFalse(result.candidateAccepted)
        assertTrue(ConversationTopicResolver.resolveSemanticTopics(referent).isEmpty())
        assertTrue(ConversationTopicResolver.resolveSemanticTopics(answer).isNotEmpty())
        assertEquals("insufficient_evidence", result.rejectionReason)
        assertTrue(result.predicateResults["semantic_relevance"] == true)
        assertTrue(result.predicateResults["evidence_faithfulness"] == false)
    }

    @Test
    fun ungroundedAnswerAboutDifferentPhysicsTopicRemainsUnrelated() {
        val result = validate(
            question = "Sự trao đổi năng lượng khi hai vật có nhiệt độ chênh lệch được gọi là gì?",
            transition = "NEW_TOPIC",
            referent = "Sự trao đổi năng lượng khi hai vật có nhiệt độ chênh lệch",
            answer = "Từ thông qua một vòng dây là Φ = BS cos α.",
            turnId = "new-unrelated"
        )

        assertEquals("unrelated_content", result.rejectionReason)
        assertTrue(result.predicateResults["semantic_relevance"] == false)
    }

    @Test
    fun groundedParaphraseIsAcceptedEvenWhenItUsesDifferentTerms() {
        val question = "Sự trao đổi năng lượng khi hai vật có nhiệt độ chênh lệch được gọi là gì?"
        val result = validate(
            question = question,
            transition = "NEW_TOPIC",
            referent = question,
            grounded = true,
            ragIds = listOf("RC_TH12_N1_01"),
            evidence = listOf("Nhiệt lượng là năng lượng truyền giữa hai vật do chênh lệch nhiệt độ."),
            turnId = "grounded-paraphrase"
        )

        assertTrue(result.candidateAccepted)
    }

    private fun validate(
        question: String,
        transition: String,
        referent: String,
        answer: String = this.answer,
        grounded: Boolean = false,
        ragIds: List<String> = emptyList(),
        evidence: List<String> = emptyList(),
        turnId: String
    ) = ConceptualQuestionHandler.sanitizeConceptualReplyWithProvenance(
        question = question,
        intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
        generated = answer,
        facts = emptyList(),
        fallback = "Tài liệu hiện có chưa cung cấp đủ thông tin để xác nhận.",
        candidateSource = ResponseSource.LOCAL_LLM,
        fallbackSource = ResponseSource.FALLBACK,
        turnContext = TurnExecutionContext(
            conversationId = if (transition == "NEW_TOPIC") "new-conversation" else "continuing-conversation",
            turnId = turnId,
            turnIndex = if (transition == "NEW_TOPIC") 0 else 2,
            currentUserMessage = question,
            previousRelevantMessages = if (transition == "NEW_TOPIC") emptyList() else listOf(referent),
            requestedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            classifiedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            resolvedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            semanticTopicId = null,
            curriculumNodeId = if (grounded) "TH12_N1" else "NO_GROUNDING",
            chapterId = if (grounded) "THER" else null,
            topicTransition = transition,
            relevantTopicContext = referent,
            currentRagContext = ragIds,
            currentEvidence = evidence,
            requestedProvider = "LOCAL_LLM",
            selectedProvider = "LOCAL_LLM",
            actualResponseSource = ResponseSource.LOCAL_LLM,
            validationContract = if (transition == "FOLLOW_UP") {
                ResponseValidationContract.GENERAL_FOLLOW_UP
            } else ResponseValidationContract.NEW_CONCEPT,
            lifecycle = TurnLifecycle.VALIDATING,
            isGrounded = grounded,
            activeReferent = referent
        )
    )
}
