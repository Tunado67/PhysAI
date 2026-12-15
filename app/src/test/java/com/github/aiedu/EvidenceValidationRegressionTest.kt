package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.ResponseValidationContract
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.TurnLifecycle
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.TutorResponseValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EvidenceValidationRegressionTest {
    @Test fun oneEvidenceItemSupportsEquivalentAnswerWording() {
        val result = validate(
            "Nhiệt lượng là gì?",
            "Nhiệt lượng là năng lượng truyền giữa hai vật khi nhiệt độ của chúng khác nhau.",
            listOf("Nhiệt lượng là phần năng lượng truyền từ vật này sang vật khác do chênh lệch nhiệt độ.")
        )
        assertTrue(result.candidateAccepted)
        assertTrue(result.predicateResults["evidence_faithfulness"] == true)
    }

    @Test fun actualProductionRagPassageReachesAndSupportsTheValidator() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        val (_, corpus) = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        val question = "Nội năng của một vật gồm những dạng năng lượng vi mô nào?"
        val retrieval = corpus.retrieve(setOf("TH12_N1"), question, limit = 2, preferredNodeId = "TH12_N1")
        val evidence = retrieval.toPromptContext()
        val result = validate(
            question,
            "Nội năng U bằng tổng động năng chuyển động nhiệt của các phân tử và thế năng tương tác giữa chúng.",
            listOf(evidence)
        )
        assertTrue(retrieval.recordIds.contains("RC_TH12_N1_01"))
        assertTrue(evidence.contains("source_type") || evidence.contains("curriculum_aligned_summary"))
        assertTrue(result.candidateAccepted)
    }

    @Test fun multipleEvidenceItemsAreCombinedForSynthesis() {
        val result = validate(
            "Nêu nguyên lí I và độ biến thiên nội năng.",
            "Theo nguyên lí I, độ biến thiên nội năng bằng tổng công và nhiệt lượng mà hệ nhận.",
            listOf("Độ biến thiên nội năng của hệ bằng tổng công hệ nhận.", "Nhiệt lượng hệ nhận cũng làm nội năng tăng theo nguyên lí I.")
        )
        assertTrue(result.candidateAccepted)
    }

    @Test fun equivalentScientificTermsAreAcceptedWhenContextOverlaps() {
        val result = validate(
            "Mô tả chuyển động Brown.",
            "Hạt nhỏ lơ lửng trong chất lỏng chuyển động hỗn loạn vì phân tử môi trường va chạm không cân bằng.",
            listOf("Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí do phân tử môi trường va chạm không cân bằng.")
        )
        assertTrue(result.candidateAccepted)
    }

    @Test fun formulaPremisesCanBeCombinedAcrossRecords() {
        val result = validate(
            "Nêu hệ thức nguyên lí I và quy ước dấu.",
            "Với quy ước hệ nhận công và nhiệt, độ biến thiên nội năng ΔU = A + Q.",
            listOf("Độ biến thiên nội năng của hệ: ΔU = A + Q.", "A > 0 khi hệ nhận công; Q > 0 khi hệ nhận nhiệt.")
        )
        assertTrue(result.candidateAccepted)
    }

    @Test fun formulaValidityAndUnitsCanComeFromSeparateEvidenceRecords() {
        val result = validate(
            "Nêu công thức nhiệt lượng và đơn vị.",
            "Khi không chuyển thể, nhiệt lượng Q = mcΔt; m tính bằng kg, c bằng J/(kg·K), Δt bằng K và Q bằng J.",
            listOf("Khi không có chuyển thể, Q = mcΔt.", "m tính bằng kg; c có đơn vị J/(kg·K); Q tính bằng J và Δt bằng K.")
        )
        assertTrue(result.candidateAccepted)
    }

    @Test fun derivationFromRetrievedPremisesIsAccepted() {
        val result = validate(
            "Tính độ biến thiên nội năng từ công và nhiệt lượng.",
            "Áp dụng ΔU = A + Q, với A = 12 J và Q = 8 J, ta được ΔU = 20 J.",
            listOf("Theo nguyên lí I, ΔU = A + Q.", "Hệ nhận công A = 12 J và nhận nhiệt lượng Q = 8 J.")
        )
        assertTrue(result.candidateAccepted)
    }

    @Test fun unsupportedAdditionalClaimFailsEvidenceCoverage() {
        val result = validate(
            "Nhiệt lượng là gì?",
            "Nhiệt lượng là năng lượng truyền do chênh lệch nhiệt độ. Nhiệt lượng luôn truyền nhanh gấp đôi trong chân không.",
            listOf("Nhiệt lượng là năng lượng truyền giữa hai vật do chênh lệch nhiệt độ.")
        )
        assertTrue(result.candidateAccepted)
        assertTrue(result.predicateResults["evidence_partial_recovery"] == true)
        assertTrue(result.text.contains("chưa đủ căn cứ"))
        assertFalse(result.text.contains("nhanh gấp đôi"))
    }

    @Test fun missingEvidenceIsDifferentFromIrrelevantEvidence() {
        val answer = "Nhiệt lượng là năng lượng truyền giữa hai vật do chênh lệch nhiệt độ."
        val noEvidence = validate("Nhiệt lượng là gì?", answer, emptyList())
        val irrelevant = validate("Nhiệt lượng là gì?", answer, listOf("Từ thông Φ = BS cos α qua một vòng dây.") )
        assertEquals("insufficient_evidence", noEvidence.rejectionReason)
        assertTrue(noEvidence.text.contains("chưa đủ dữ kiện"))
        assertEquals("insufficient_evidence", irrelevant.rejectionReason)
    }

    @Test fun labeledSupplementIsAcceptedButDisclosureIsRecorded() {
        val result = validate(
            "Mô tả nhiệt lượng.",
            "Kiến thức mở rộng: Nhiệt lượng là năng lượng truyền giữa hai vật do chênh lệch nhiệt độ.",
            emptyList()
        )
        assertTrue(result.candidateAccepted)
        assertTrue(result.predicateResults["evidence_disclosure"] == true)
        assertFalse(result.predicateResults["evidence_faithfulness"] ?: true)
    }

    @Test fun currentTurnEvidenceDoesNotReusePreviousTurnEvidence() {
        val answer = "Từ thông qua vòng dây được tính bằng Φ = BS cos α."
        val result = validate("Từ thông là gì?", answer, emptyList(), transition = "NEW_TOPIC")
        assertEquals("insufficient_evidence", result.rejectionReason)
    }

    @Test fun resolvedFollowUpCanUseEvidenceForItsReferent() {
        val result = validate(
            "Vậy nội năng thay đổi thế nào?",
            "Độ biến thiên nội năng bằng tổng công và nhiệt lượng hệ nhận.",
            listOf("Độ biến thiên nội năng của hệ bằng tổng công hệ nhận.", "Nhiệt lượng hệ nhận làm nội năng tăng theo nguyên lí I."),
            transition = "FOLLOW_UP",
            referent = "Nguyên lí I nhiệt động lực học"
        )
        assertTrue(result.candidateAccepted)
    }

    @Test fun changingTopicWithNoRetrievedEvidenceCannotLeakOldSupport() {
        val oldTurn = context(listOf("Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong chất lỏng."))
        val currentTurn = oldTurn.copy(
            turnId = "new-topic-turn",
            currentUserMessage = "Từ thông là gì?",
            currentRagContext = emptyList(),
            currentEvidence = emptyList(),
            topicTransition = "NEW_TOPIC"
        )
        val result = TutorResponseValidator.validateWithProvenance(
            question = "Từ thông là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Từ thông qua vòng dây được tính bằng Φ = BS cos α.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Tài liệu hiện có chưa cung cấp đủ thông tin.",
            fallbackSource = ResponseSource.FALLBACK,
            turnContext = currentTurn
        )
        assertEquals("insufficient_evidence", result.rejectionReason)
    }

    private fun validate(
        question: String,
        candidate: String,
        evidence: List<String>,
        transition: String = "NEW_TOPIC",
        referent: String = question
    ) = TutorResponseValidator.validateWithProvenance(
        question = question,
        intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
        candidate = candidate,
        candidateSource = ResponseSource.LOCAL_LLM,
        previousAssistantReply = "",
        fallback = "Tài liệu hiện có chưa cung cấp đủ thông tin để xác nhận.",
        fallbackSource = ResponseSource.FALLBACK,
        turnContext = context(evidence, transition, question, referent)
    )

    private fun context(
        evidence: List<String>,
        transition: String = "NEW_TOPIC",
        question: String = "",
        referent: String = question
    ) = TurnExecutionContext(
        conversationId = "evidence-test",
        turnId = "turn-${transition.lowercase()}",
        turnIndex = 0,
        currentUserMessage = question,
        previousRelevantMessages = emptyList(),
        requestedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
        classifiedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
        resolvedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
        semanticTopicId = null,
        curriculumNodeId = "TEST_NODE",
        chapterId = null,
        topicTransition = transition,
        relevantTopicContext = referent,
        currentRagContext = evidence.indices.map { "evidence-$it" },
        currentEvidence = evidence,
        requestedProvider = "LOCAL_LLM",
        selectedProvider = "LOCAL_LLM",
        actualResponseSource = ResponseSource.LOCAL_LLM,
        validationContract = ResponseValidationContract.NEW_CONCEPT,
        lifecycle = TurnLifecycle.VALIDATING,
        isGrounded = evidence.isNotEmpty(),
        activeReferent = referent
    )
}
