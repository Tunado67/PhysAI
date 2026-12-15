package com.github.aiedu

import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.OnDeviceDiagnosticEngine
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.SocraticSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ConversationIntentTest {
    private lateinit var kg: com.github.aiedu.data.engine.KgDocument
    private lateinit var rag: com.github.aiedu.data.engine.RagCorpus

    @Before
    fun setUp() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        val assets = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        kg = assets.first
        rag = assets.second
    }

    @Test
    fun classifiesVietnameseEnglishAndShortFollowUpsDeterministically() {
        val cases = mapOf(
            "Giải thích thêm" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Nói rõ hơn" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Explain more" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Give me more details" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Cho ví dụ" to SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
            "Give an example" to SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
            "Why?" to SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Tại sao?" to SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Vì sao hạt phấn hoa chuyển động?" to SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Vi sao hat phan hoa chuyen dong?" to SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Tại sao khí nóng lại nở ra?" to SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Nguyên nhân của hiện tượng này là gì?" to SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Giải thích thêm vì sao khí nóng lại nở ra?" to
                SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            "Giải thích thêm về hiện tượng này" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Nói rõ hơn" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Cho mình gợi ý" to SocraticReplyFormatter.ConversationIntent.GIVE_HINT,
            "Kiểm tra mình" to SocraticReplyFormatter.ConversationIntent.CHECK_UNDERSTANDING,
            "More?" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Example?" to SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
            "Again?" to SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Lặp lại giúp mình" to SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION,
            "Can you clarify?" to SocraticReplyFormatter.ConversationIntent.CLARIFY_PREVIOUS_ANSWER,
            "Solve this problem" to SocraticReplyFormatter.ConversationIntent.SOLVE_PROBLEM,
            "Tính độ biến thiên nội năng khi khí nhận công" to
                SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
        )

        cases.forEach { (message, expected) ->
            assertEquals(message, expected, SocraticReplyFormatter.classifyConversationIntent(message))
        }
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            SocraticReplyFormatter.quickActionIntent("Explain more")
        )
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            SocraticReplyFormatter.quickActionIntent("Give an example")
        )
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS,
            SocraticReplyFormatter.quickActionIntent("Kiểm tra")
        )
        assertTrue(SocraticReplyFormatter.isContextualFollowUp("Why?"))
        assertTrue(SocraticReplyFormatter.isContextualFollowUp("Nguyên nhân của hiện tượng này là gì?"))
        assertTrue(SocraticReplyFormatter.isContextualFollowUp("Give an example"))
        assertFalse(SocraticReplyFormatter.isContextualFollowUp("Why does Brownian motion happen?"))
    }

    @Test
    fun conversationalCommandsNeverEnterTheBktAttemptPipeline() {
        val diagnostic = OnDeviceDiagnosticEngine(kg)
        val nodeId = "TH12_N1"
        val masteryBefore = diagnostic.getMastery(nodeId)
        val attemptsBefore = diagnostic.stateNodes.getValue(nodeId).attempts
        val commands = listOf(
            "Giải thích thêm", "Cho ví dụ", "Tại sao?", "Explain more", "Give an example",
            "Cho mình gợi ý", "Kiểm tra mình", "Lặp lại", "Can you clarify?", "Solve this problem"
        )

        commands.forEach { message ->
            assertFalse(message, SocraticReplyFormatter.shouldAssessStudentAttempt(message))
            if (SocraticReplyFormatter.shouldAssessStudentAttempt(message)) {
                diagnostic.processAttempt("Q_TEST", nodeId, message, isCorrect = false)
            }
        }

        assertEquals(masteryBefore, diagnostic.getMastery(nodeId), 0.0)
        assertEquals(attemptsBefore, diagnostic.stateNodes.getValue(nodeId).attempts)
        assertTrue(SocraticReplyFormatter.shouldAssessStudentAttempt("80 J"))
    }

    @Test
    fun brownianConversationResolvesExplainExampleAndWhyAgainstTheActiveTopic() {
        val topic = "Chuyển động nhiệt khác gì chuyển động Brown?"
        val state = SocraticSessionState()
        ConceptualQuestionHandler.updateTurnMode(
            state, topic, null, false, rag.ruleCardsByNode.values
        )
        val previousReplies = mutableListOf<String>()

        val explain = followUp(state, topic, "Giải thích thêm", previousReplies)
        val example = followUp(state, topic, "Cho ví dụ", previousReplies)
        val why = followUp(state, topic, "Tại sao?", previousReplies)

        assertTrue(explain.contains("chuyển động Brown"))
        assertTrue(explain.contains("phân tử nước"))
        assertTrue(example.contains("hạt phấn"))
        assertTrue(example.contains("chuyển động Brown"))
        assertTrue(example.contains("chuyển động nhiệt"))
        assertTrue(why.contains("va chạm"))
        assertTrue(why.contains("không cân bằng"))
        assertEquals(topic, state.activeConceptTopic)
    }

    @Test
    fun explicitNewQuestionReplacesActiveTopicBeforeFollowingExample() {
        val state = SocraticSessionState()
        val topicA = "Chuyển động nhiệt khác gì chuyển động Brown?"
        val topicB = "Quy tắc bàn tay trái"
        ConceptualQuestionHandler.updateTurnMode(
            state, topicA, null, false, rag.ruleCardsByNode.values
        )
        ConceptualQuestionHandler.updateTurnMode(
            state, "Giải thích thêm", topicA, false, rag.ruleCardsByNode.values
        )
        ConceptualQuestionHandler.updateTurnMode(
            state, topicB, topicA, false, rag.ruleCardsByNode.values
        )

        assertEquals(topicB, state.activeConceptTopic)
        assertEquals("MAG12_N2", state.activeConceptRuleCard?.nodeId)
        val example = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = "MAG12_N2",
            nodeTitle = state.activeConceptRuleCard!!.title,
            concept = state.activeConceptTopic!!,
            unitHint = "",
            activeProblemStatement = topicB,
            latestUserQuestion = topicB
        )

        assertTrue(example.contains("l = 0,2 m"))
        assertFalse(example.contains("hạt phấn"))
        assertFalse(example.contains("chuyển động nhiệt"))
    }

    @Test
    fun topicBearingWhyRequestUpdatesTheActiveTopicButRemainsUnassessed() {
        val state = SocraticSessionState()
        val priorTopic = "Chuyển động nhiệt khác gì chuyển động Brown?"
        val explicitWhy = "Why does Brownian motion happen?"
        ConceptualQuestionHandler.updateTurnMode(
            state, priorTopic, null, false, rag.ruleCardsByNode.values
        )
        ConceptualQuestionHandler.updateTurnMode(
            state, explicitWhy, priorTopic, false, rag.ruleCardsByNode.values
        )

        assertEquals(SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
            SocraticReplyFormatter.classifyConversationIntent(explicitWhy))
        assertFalse(SocraticReplyFormatter.shouldAssessStudentAttempt(explicitWhy))
        assertFalse(SocraticReplyFormatter.isContextualFollowUp(explicitWhy))
        assertEquals(explicitWhy, state.activeConceptTopic)
    }

    @Test
    fun newTopicThenFollowUpReplacesEarlierTopicAndFirstLawExampleUsesCorrectSigns() {
        val state = SocraticSessionState()
        val topicA = "Chuyển động nhiệt khác gì chuyển động Brown?"
        val topicB = "Nguyên lí thứ nhất nhiệt động lực học là gì?"
        ConceptualQuestionHandler.updateTurnMode(
            state, topicA, null, false, rag.ruleCardsByNode.values
        )
        ConceptualQuestionHandler.updateTurnMode(
            state, "Giải thích thêm", topicA, false, rag.ruleCardsByNode.values
        )
        ConceptualQuestionHandler.updateTurnMode(
            state, topicB, topicA, false, rag.ruleCardsByNode.values
        )
        val example = followUp(state, topicB, "Give an example", mutableListOf())

        assertEquals(topicB, state.activeConceptTopic)
        assertTrue(example.contains("ΔU = A + Q"))
        assertTrue(example.contains("A = +120 J"))
        assertTrue(example.contains("Q = −40 J"))
        assertTrue(example.contains("nội năng của khí tăng 80 J"))
        assertFalse(example.contains("chuyển động nhiệt"))
        assertFalse(example.contains("phân tử"))
    }

    @Test
    fun repeatedConceptualReplyIsReplacedInsteadOfRetainedWithGenericQuestion() {
        val topic = "Chuyển động nhiệt khác gì chuyển động Brown?"
        val repeated = "Chuyển động Brown là chuyển động của hạt nhỏ lơ lửng do phân tử nước va chạm."
        val replacement = ConceptualQuestionHandler.avoidRepeatedReply(
            question = topic,
            reply = repeated,
            previousAssistantReply = repeated,
            intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE
        )

        assertNotEquals(repeated, replacement)
        assertFalse(replacement.startsWith(repeated))
        assertTrue(replacement.contains("va chạm"))
    }

    private fun followUp(
        state: SocraticSessionState,
        topic: String,
        message: String,
        previousReplies: MutableList<String>
    ): String {
        ConceptualQuestionHandler.updateTurnMode(
            state,
            message,
            latestNonQuickActionLearnerMessage = topic,
            hasActiveNumericalProblem = false,
            ruleCards = rag.ruleCardsByNode.values
        )
        val conversationIntent = SocraticReplyFormatter.classifyConversationIntent(message)
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = requireNotNull(SocraticReplyFormatter.quickActionIntent(conversationIntent)),
            nodeId = state.activeConceptRuleCard?.nodeId ?: "TH12_N1",
            nodeTitle = state.activeConceptRuleCard?.title.orEmpty(),
            concept = state.activeConceptTopic ?: topic,
            unitHint = "",
            activeProblemStatement = state.activeConceptTopic ?: topic,
            latestUserQuestion = state.activeConceptTopic ?: topic,
            immediatelyPrecedingAssistantResponse = previousReplies.lastOrNull().orEmpty(),
            recentAssistantMessages = previousReplies,
            conversationIntent = conversationIntent
        )
        previousReplies += reply
        return reply
    }
}
