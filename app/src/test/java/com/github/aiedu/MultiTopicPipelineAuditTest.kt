package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.ResponseValidationContract
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.TurnLifecycle
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.ProblemNodeRouter
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.SocraticSessionState
import com.github.aiedu.data.engine.TopicTransition
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.responseValidationContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiTopicPipelineAuditTest {
    private data class TurnSpec(
        val message: String,
        val candidate: String,
        val expectedTopic: String?,
        val expectedTransition: TopicTransition,
        val expectedAccepted: Boolean = true
    )

    private fun runConversation(turns: List<TurnSpec>) {
        var previousUser: String? = null
        var activeTopicBefore: String? = null
        var previousReply = ""
        var prevPreserve = false
        turns.forEachIndexed { idx, spec ->
            val intent = SocraticReplyFormatter.classifyConversationIntent(spec.message)
            val res = ConversationTopicResolver.resolve(
                message = spec.message,
                previousUserMessage = previousUser,
                activeTopicBefore = activeTopicBefore,
                intent = intent
            )
            val semanticTopic = res.currentTopicId
                ?: if (res.isFollowUp) res.previousTopicId else null
            assertEquals("Turn $idx topic (${spec.message})", spec.expectedTopic, semanticTopic)
            assertEquals("Turn $idx transition (${spec.message})", spec.expectedTransition, res.transition)

            val contract = responseValidationContract(intent, res.transition.name)
            val turnContext = TurnExecutionContext(
                conversationId = "mt-session",
                turnId = "mt-$idx",
                turnIndex = idx,
                currentUserMessage = spec.message,
                previousRelevantMessages = listOfNotNull(previousUser),
                requestedIntent = intent,
                classifiedIntent = intent,
                resolvedIntent = intent,
                semanticTopicId = semanticTopic,
                curriculumNodeId = "AUTO",
                chapterId = null,
                topicTransition = res.transition.name,
                relevantTopicContext = res.resolvedTopic,
                currentRagContext = emptyList(),
                currentEvidence = listOf(spec.candidate),
                requestedProvider = "LOCAL_LLM",
                selectedProvider = "LOCAL_LLM",
                actualResponseSource = ResponseSource.LOCAL_LLM,
                validationContract = contract,
                lifecycle = TurnLifecycle.VALIDATING
            )
            val effectiveQuestion = if (res.isFollowUp) res.resolvedTopic else spec.message
            val validation = TutorResponseValidator.validateWithProvenance(
                question = effectiveQuestion,
                intent = intent,
                candidate = spec.candidate,
                candidateSource = ResponseSource.LOCAL_LLM,
                previousAssistantReply = if (res.preserveResponseRequirements) previousReply else "",
                fallback = "Fallback",
                fallbackSource = ResponseSource.FALLBACK,
                turnContext = turnContext
            )
            assertEquals(
                "Turn $idx accepted (${spec.message}, reason=${validation.rejectionReason})",
                spec.expectedAccepted,
                validation.candidateAccepted
            )
            previousUser = spec.message
            activeTopicBefore = res.resolvedTopic
            previousReply = validation.text
            prevPreserve = res.preserveResponseRequirements
        }
    }

    @Test
    fun scenarioA_brownianToFirstLawToMagnetismToNuclear() {
        runConversation(
            listOf(
                TurnSpec(
                    "Chuyển động Brown là gì?",
                    "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong chất lỏng do phân tử môi trường va chạm không cân bằng.",
                    "brownian_motion", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Nguyên lí I nhiệt động lực học là gì?",
                    "Nguyên lí I nhiệt động lực học là ΔU = A + Q, cho biết độ biến thiên nội năng bằng tổng công và nhiệt lượng hệ nhận.",
                    "thermodynamics_first_law", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Từ thông là gì?",
                    "Từ thông qua diện tích S là Φ = BS·cosα, với α là góc giữa vectơ cảm ứng từ B và pháp tuyến.",
                    "magnetic_flux", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Chu kì bán rã là gì?",
                    "Chu kì bán rã T là khoảng thời gian để một nửa số hạt nhân ban đầu của mẫu phóng xạ bị phân rã.",
                    "radioactivity", TopicTransition.NEW_TOPIC
                )
            )
        )
    }

    @Test
    fun scenarioB_firstLawToBrownianToFirstLaw() {
        runConversation(
            listOf(
                TurnSpec(
                    "Nguyên lí I nhiệt động lực học là gì?",
                    "Nguyên lí I có biểu thức ΔU = A + Q.",
                    "thermodynamics_first_law", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Chuyển động Brown là gì?",
                    "Chuyển động Brown là chuyển động giật cục của hạt phấn hoa trong nước do va chạm phân tử.",
                    "brownian_motion", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Nguyên lí I nhiệt động lực học là gì?",
                    "Độ biến thiên nội năng ΔU bằng tổng công A và nhiệt lượng Q mà hệ nhận được.",
                    "thermodynamics_first_law", TopicTransition.NEW_TOPIC
                )
            )
        )
    }

    @Test
    fun scenarioC_newUnrelatedQuestionWithoutNewConversation() {
        runConversation(
            listOf(
                TurnSpec(
                    "Cho ví dụ về chuyển động Brown",
                    "Ví dụ: hạt phấn hoa lơ lửng trong nước chuyển động hỗn loạn dưới kính hiển vi.",
                    "brownian_motion", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Độ hụt khối là gì?",
                    "Độ hụt khối là hiệu giữa tổng khối lượng các nucleon riêng rẽ và khối lượng hạt nhân.",
                    "nuclear_structure", TopicTransition.NEW_TOPIC
                )
            )
        )
    }

    @Test
    fun scenarioD_followUpDependingOnPreviousAnswer() {
        runConversation(
            listOf(
                TurnSpec(
                    "Định luật Charles là gì?",
                    "Trong quá trình đẳng áp, thể tích tỉ lệ thuận với nhiệt độ tuyệt đối: V/T = hằng số.",
                    "isoprocess", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    "Vậy nếu tăng gấp đôi nhiệt độ tuyệt đối thì sao?",
                    "Khi áp suất không đổi, nếu nhiệt độ tuyệt đối T tăng gấp đôi thì thể tích khí cũng tăng gấp đôi.",
                    "isoprocess", TopicTransition.FOLLOW_UP
                )
            )
        )
    }

    @Test
    fun scenarioE_comparisonBetweenTwoDifferentTopics() {
        runConversation(
            listOf(
                TurnSpec(
                    "So sánh lực từ lên dây dẫn và lực Lorentz",
                    "Cả hai đều do từ trường tác dụng; khác nhau ở chỗ lực từ tác dụng lên dây dẫn mang dòng điện, còn lực Lorentz tác dụng lên từng điện tích chuyển động.",
                    "comparison:lorentz_force+magnetic_force", TopicTransition.NEW_COMPARISON
                )
            )
        )
    }

    @Test
    fun scenarioF_sameKgNodeTh12N1DifferentSemanticTopics() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        val (kg, rag) = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        val router = ProblemNodeRouter(kg)
        val q1 = "Chuyển động Brown là gì?"
        val q2 = "Nguyên lí I nhiệt động lực học là gì?"
        assertEquals("TH12_N1", router.match(q1, "TH12_N1"))
        assertEquals("TH12_N1", router.match(q2, "TH12_N1"))
        assertNotEquals(
            ConversationTopicResolver.resolveSemanticTopics(q1),
            ConversationTopicResolver.resolveSemanticTopics(q2)
        )
        runConversation(
            listOf(
                TurnSpec(
                    q1,
                    "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong chất lỏng do phân tử va chạm không cân bằng.",
                    "brownian_motion", TopicTransition.NEW_TOPIC
                ),
                TurnSpec(
                    q2,
                    "Nguyên lí I nhiệt động lực học là ΔU = A + Q.",
                    "thermodynamics_first_law", TopicTransition.NEW_TOPIC
                )
            )
        )
    }

    @Test
    fun singleSentenceAnswerWithTrailingSocraticQuestionIsAccepted() {
        val validation = TutorResponseValidator.validateWithProvenance(
            question = "Từ thông là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Từ thông đo số đường sức từ xuyên qua diện tích S theo Φ = BS·cosα, vậy khi mặt khung song song với B thì Φ bằng bao nhiêu?",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertTrue(validation.rejectionReason.orEmpty(), validation.candidateAccepted)
    }

    @Test
    fun finalizeNextPromptProvidesExplicitRejectionReasonWhenReplacingLocalOutput() {
        val repeated = "Em hãy xác định dấu của công A trước nhé?"
        val finalized = SocraticReplyFormatter.finalizeNextPromptWithProvenance(
            candidate = repeated,
            activeProblemStatement = "Khối khí nhận công 120 J.",
            latestAnswer = "A > 0",
            nodeId = "TH12_N1",
            tier = "T1",
            hintCount = 0,
            recentTutorPrompts = listOf(repeated),
            applyFirstLawProgress = false,
            candidateSource = ResponseSource.LOCAL_LLM
        )
        assertFalse(finalized.candidateAccepted)
        assertEquals(ResponseSource.RULE_BASED, finalized.source)
        assertEquals("repeated_tutor_question", finalized.rejectionReason)
    }
}
