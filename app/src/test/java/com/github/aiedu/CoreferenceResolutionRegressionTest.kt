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
import com.github.aiedu.data.engine.TopicTransition
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.responseValidationContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoreferenceResolutionRegressionTest {

    private fun loadAssets() = KnowledgeAssetLoader.loadFromStreams(
        File("src/main/assets/knowledge_graph_vatli12.json").inputStream(),
        File("src/main/assets/rag_corpus_vatli12.jsonl").inputStream()
    )

    private fun resolveFollowUp(
        previous: String,
        followUp: String,
        activeTopicBefore: String = previous
    ) = ConversationTopicResolver.resolve(
        message = followUp,
        previousUserMessage = previous,
        activeTopicBefore = activeTopicBefore,
        intent = SocraticReplyFormatter.classifyConversationIntent(followUp)
    )

    // Sequence A: Isoprocesses -> "Nêu tên và biểu thức của chúng."
    @Test
    fun sequenceA_isoprocessesFollowUpPreservesIsoprocessReferentAndRejectsSpecificHeatDrift() {
        val (kg, rag) = loadAssets()
        val router = ProblemNodeRouter(kg)

        val q1 = "Các đẳng quá trình trong nhiệt học là gì?"
        val r1 = ConversationTopicResolver.resolve(
            message = q1,
            previousUserMessage = null,
            activeTopicBefore = null,
            intent = SocraticReplyFormatter.classifyConversationIntent(q1)
        )
        assertEquals("isoprocess", r1.currentTopicId)

        val q2 = "Nêu tên và biểu thức của chúng."
        val r2 = resolveFollowUp(q1, q2, r1.resolvedTopic)
        assertEquals(TopicTransition.FOLLOW_UP, r2.transition)
        assertTrue(r2.isCoreferenceFollowUp)
        assertEquals(q1, r2.resolvedTopic)
        assertEquals(q1, r2.resolvedReferent)
        assertTrue("isoprocess" in r2.resolvedTopicIds)
        assertEquals("IDEAL_GAS", r2.broadTopic)

        // Retrieval must use resolved referent -> GAS12_N1 (not specific heat TH12_N2)
        val nodeId = router.matchOrNull(r2.resolvedTopic)!!
        assertEquals("GAS12_N1", nodeId)
        val retrieval = rag.retrieve(setOf(nodeId), "${r2.resolvedReferent}\n$q2", limit = 1, preferredNodeId = nodeId)
        assertTrue(retrieval.ruleCards.all { it.nodeId == "GAS12_N1" })

        // Prompt includes structured referent block
        val prompt = ConceptualQuestionHandler.buildPrompt(
            question = q2,
            facts = ConceptualQuestionHandler.relevantFacts(r2.resolvedTopic, retrieval.ruleCards.first()),
            retrievedKnowledge = retrieval.toPromptContext(),
            broadTopic = r2.broadTopic,
            semanticConceptId = "isoprocess",
            activeReferent = r2.resolvedReferent,
            previousQuestion = q1,
            previousAssistantExplanation = "Các đẳng quá trình gồm đẳng nhiệt, đẳng áp và đẳng tích.",
            latestUserQuestion = q2
        )
        assertTrue(prompt.contains("CURRENT TOPIC: IDEAL_GAS"))
        assertTrue(prompt.contains("CURRENT CONCEPT: ISOPROCESS"))
        assertTrue(prompt.contains("CURRENT REFERENT: $q1"))
        assertTrue(prompt.contains("CURRENT QUESTION: $q2"))

        // Validator rejects specific heat drift and accepts isoprocess expressions
        val turnContext = TurnExecutionContext(
            conversationId = "seq-a",
            turnId = "t2",
            turnIndex = 1,
            currentUserMessage = q2,
            previousRelevantMessages = listOf(q1),
            requestedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            classifiedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            resolvedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            semanticTopicId = "isoprocess",
            curriculumNodeId = "GAS12_N1",
            chapterId = "GAS",
            topicTransition = r2.transition.name,
            relevantTopicContext = r2.resolvedTopic,
            currentRagContext = retrieval.recordIds,
            currentEvidence = listOf(retrieval.toPromptContext()),
            requestedProvider = "LOCAL_LLM",
            selectedProvider = "LOCAL_LLM",
            actualResponseSource = ResponseSource.LOCAL_LLM,
            validationContract = ResponseValidationContract.GENERAL_FOLLOW_UP,
            lifecycle = TurnLifecycle.VALIDATING,
            activeReferent = r2.resolvedReferent,
            broadTopic = r2.broadTopic,
            isCoreferenceFollowUp = true
        )
        val drifted = TutorResponseValidator.validateWithProvenance(
            question = q2,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Nhiệt dung riêng c có công thức Q = mcΔt và đơn vị J/(kg·K).",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK,
            turnContext = turnContext
        )
        assertFalse(drifted.candidateAccepted)
        assertEquals("unrelated_content", drifted.rejectionReason)

        val valid = TutorResponseValidator.validateWithProvenance(
            question = q2,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Ba đẳng quá trình gồm: đẳng nhiệt (pV = hằng số), đẳng áp (V/T = hằng số) và đẳng tích (p/T = hằng số).",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK,
            turnContext = turnContext
        )
        assertTrue(valid.candidateAccepted)
    }

    // Sequence B: First Law -> "Viết biểu thức của nó."
    @Test
    fun sequenceB_firstLawFollowUpPreservesFirstLaw() {
        val q1 = "Nguyên lý I nhiệt động lực học là gì?"
        val q2 = "Viết biểu thức của nó."
        val r2 = resolveFollowUp(q1, q2)
        assertEquals(TopicTransition.FOLLOW_UP, r2.transition)
        assertTrue(r2.isCoreferenceFollowUp)
        assertEquals(q1, r2.resolvedTopic)
        assertTrue("thermodynamics_first_law" in r2.resolvedTopicIds)
        assertEquals("THERMODYNAMICS", r2.broadTopic)
    }

    // Sequence C: Specific Heat -> "Đơn vị và biểu thức của nó?"
    @Test
    fun sequenceC_specificHeatFollowUpPreservesSpecificHeat() {
        val q1 = "Nhiệt dung riêng là gì?"
        val q2 = "Đơn vị và biểu thức của nó?"
        val r2 = resolveFollowUp(q1, q2)
        assertEquals(TopicTransition.FOLLOW_UP, r2.transition)
        assertTrue(r2.isCoreferenceFollowUp)
        assertEquals(q1, r2.resolvedTopic)
        assertTrue("specific_heat" in r2.resolvedTopicIds)
        assertEquals("THERMODYNAMICS", r2.broadTopic)
    }

    // Sequence D: Magnetic Flux -> "Biểu thức của nó?"
    @Test
    fun sequenceD_magneticFluxFollowUpPreservesMagneticFlux() {
        val q1 = "Từ thông là gì?"
        val q2 = "Biểu thức của nó?"
        val r2 = resolveFollowUp(q1, q2)
        assertEquals(TopicTransition.FOLLOW_UP, r2.transition)
        assertTrue(r2.isCoreferenceFollowUp)
        assertEquals(q1, r2.resolvedTopic)
        assertTrue("magnetic_flux" in r2.resolvedTopicIds)
        assertEquals("ELECTROMAGNETISM", r2.broadTopic)
    }

    // Sequence E: Isoprocesses -> Specific Heat -> "Đơn vị của nó?"
    @Test
    fun sequenceE_topicSwitchUpdatesReferentToSpecificHeat() {
        val q1 = "Các đẳng quá trình là gì?"
        val r1 = ConversationTopicResolver.resolve(q1, null, null, SocraticReplyFormatter.classifyConversationIntent(q1))

        val q2 = "Nhiệt dung riêng là gì?"
        val r2 = ConversationTopicResolver.resolve(q2, q1, r1.resolvedTopic, SocraticReplyFormatter.classifyConversationIntent(q2))
        assertEquals(TopicTransition.NEW_TOPIC, r2.transition)
        assertEquals("specific_heat", r2.currentTopicId)
        assertEquals(q2, r2.resolvedReferent)

        val q3 = "Đơn vị của nó?"
        val r3 = ConversationTopicResolver.resolve(q3, q2, r2.resolvedTopic, SocraticReplyFormatter.classifyConversationIntent(q3))
        assertEquals(TopicTransition.FOLLOW_UP, r3.transition)
        assertTrue(r3.isCoreferenceFollowUp)
        assertEquals(q2, r3.resolvedTopic)
        assertTrue("specific_heat" in r3.resolvedTopicIds)
        assertFalse("isoprocess" in r3.resolvedTopicIds)
    }

    // Sequence F: Comparison ("So sánh đẳng nhiệt và đẳng áp.") -> "Biểu thức của chúng?"
    @Test
    fun sequenceF_comparisonFollowUpPreservesBothReferents() {
        val q1 = "So sánh đẳng nhiệt và đẳng áp."
        val r1 = ConversationTopicResolver.resolve(q1, null, null, SocraticReplyFormatter.classifyConversationIntent(q1))
        assertEquals(q1, r1.resolvedTopic)

        val q2 = "Biểu thức của chúng?"
        val r2 = resolveFollowUp(q1, q2, r1.resolvedTopic)
        assertEquals(TopicTransition.FOLLOW_UP, r2.transition)
        assertTrue(r2.isCoreferenceFollowUp)
        assertEquals(q1, r2.resolvedReferent)
        assertTrue("isoprocess" in r2.resolvedTopicIds)

        // Multi-topic comparison with distinct IDs also preserves both
        val comp1 = "So sánh nguyên lí I và nguyên lí II nhiệt động lực học."
        val cr1 = ConversationTopicResolver.resolve(comp1, null, null, SocraticReplyFormatter.classifyConversationIntent(comp1))
        assertEquals(TopicTransition.NEW_COMPARISON, cr1.transition)
        val cr2 = resolveFollowUp(comp1, "Biểu thức của chúng?", cr1.resolvedTopic)
        assertEquals(TopicTransition.FOLLOW_UP, cr2.transition)
        assertTrue("thermodynamics_first_law" in cr2.resolvedTopicIds)
        assertTrue("thermodynamics_second_law" in cr2.resolvedTopicIds)
    }

    // Sequence G: Isoprocesses -> Magnetic Flux -> "Biểu thức của nó?"
    @Test
    fun sequenceG_explicitSwitchToMagneticFluxClearsStaleThermodynamics() {
        val q1 = "Các đẳng quá trình là gì?"
        val r1 = ConversationTopicResolver.resolve(q1, null, null, SocraticReplyFormatter.classifyConversationIntent(q1))

        val q2 = "Từ thông là gì?"
        val r2 = ConversationTopicResolver.resolve(q2, q1, r1.resolvedTopic, SocraticReplyFormatter.classifyConversationIntent(q2))
        assertEquals(TopicTransition.NEW_TOPIC, r2.transition)
        assertEquals("magnetic_flux", r2.currentTopicId)
        assertFalse(r2.shouldPreserveTopicHistory)

        val q3 = "Biểu thức của nó?"
        val r3 = ConversationTopicResolver.resolve(q3, q2, r2.resolvedTopic, SocraticReplyFormatter.classifyConversationIntent(q3))
        assertEquals(TopicTransition.FOLLOW_UP, r3.transition)
        assertTrue(r3.isCoreferenceFollowUp)
        assertEquals(q2, r3.resolvedTopic)
        assertEquals("ELECTROMAGNETISM", r3.broadTopic)
        assertTrue("magnetic_flux" in r3.resolvedTopicIds)
        assertFalse("isoprocess" in r3.resolvedTopicIds)
    }

    @Test
    fun ambiguousCoreferenceWithoutPriorTopicIsFlaggedForClarification() {
        val res = ConversationTopicResolver.resolve(
            message = "Biểu thức của nó là gì?",
            previousUserMessage = null,
            activeTopicBefore = null,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
        )
        assertTrue(res.isAmbiguousReferent)
    }
}
