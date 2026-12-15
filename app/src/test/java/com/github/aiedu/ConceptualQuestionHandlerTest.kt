package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.OnDeviceDiagnosticEngine
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.SocraticSessionState
import com.github.aiedu.data.engine.SmallLlmPromptBuilder
import com.github.aiedu.data.engine.TutorResponseSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ConceptualQuestionHandlerTest {
    private lateinit var diagnostic: OnDeviceDiagnosticEngine
    private lateinit var ruleCard: com.github.aiedu.data.engine.RagRuleCard
    private lateinit var rag: com.github.aiedu.data.engine.RagCorpus

    @Before
    fun setUp() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        val (kg, loadedRag) = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        rag = loadedRag
        diagnostic = OnDeviceDiagnosticEngine(kg)
        ruleCard = requireNotNull(rag.ruleCardFor("TH12_N1"))
    }

    @Test
    fun comparisonAndClarificationAreAnsweredAsConceptQuestionsWithoutGrading() {
        val conversation = listOf(
            "phân biệt chuyển động brown và chuyển động nhiệt",
            "phân biệt 2 chuyển động đấy"
        )
        val masteryBefore = diagnostic.getMastery("TH12_N1")

        conversation.forEach { question ->
            assertTrue(
                ConceptualQuestionHandler.isConceptualQuestion(
                    question,
                    SocraticReplyFormatter.hasActiveNumericalProblem(emptyList())
                )
            )
        }

        val facts = ConceptualQuestionHandler.relevantFacts(conversation.first(), ruleCard)
        val response = ConceptualQuestionHandler.fallbackReply(facts)
        val session = SocraticSessionState(
            currentTier = OnDeviceSocraticEngine.T2_CONDITION_COUNTEREXAMPLE,
            hintsUsedOnIssue = 1,
            lastWasStruggling = true
        )
        ConceptualQuestionHandler.resetSocraticAttempt(session)

        assertTrue(response.contains("Chuyển động nhiệt"))
        assertTrue(response.contains("Chuyển động Brown"))
        assertTrue(response.contains("phân tử"))
        assertTrue(response.contains("hạt nhỏ lơ lửng"))
        assertFalse(response.contains("Hệ đang xét là vật hay khối khí nào"))
        assertFalse(response.contains("nhiệt độ mô tả trạng thái nhiệt"))
        assertEquals(masteryBefore, diagnostic.getMastery("TH12_N1"), 0.0)
        assertEquals(0, diagnostic.stateNodes.getValue("TH12_N1").attempts)
        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, session.currentTier)
        assertEquals(0, session.hintsUsedOnIssue)
        assertFalse(session.lastWasStruggling)
    }

    @Test
    fun conceptualIntentDoesNotInterceptAnActiveNumericalProblem() {
        val priorMessages = listOf(
            "Khối khí nhận công 120 J và tỏa nhiệt 40 J. Tính độ biến thiên nội năng."
        )

        assertTrue(SocraticReplyFormatter.hasActiveNumericalProblem(priorMessages))
        assertFalse(
            ConceptualQuestionHandler.isConceptualQuestion(
                "tại sao nội năng lại thay đổi?",
                SocraticReplyFormatter.hasActiveNumericalProblem(priorMessages)
            )
        )
    }

    @Test
    fun radioactiveFormulaQuestionOverridesStaleThermodynamicsAndModelMixups() {
        val question = "công thức số hạt phóng xạ còn lại"
        val radioactiveCard = requireNotNull(rag.ruleCardFor("NUC12_N4"))
        val facts = ConceptualQuestionHandler.relevantFacts(question, radioactiveCard)
        val fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        val mixedModelReply =
            "Số hạt còn lại phụ thuộc vào nhiệt lượng Q > 0, công A > 0 và chuyển động Brown."

        assertEquals(
            "NUC12_N4",
            ConceptualQuestionHandler.matchRuleCard(question, rag.ruleCardsByNode.values)?.nodeId
        )
        assertTrue(
            ConceptualQuestionHandler.isConceptualQuestion(
                question,
                hasActiveNumericalProblem = true,
                ruleCards = rag.ruleCardsByNode.values
            )
        )
        assertTrue(facts.any { it.contains("N = N₀·2^(−t/T)") })

        val reply = ConceptualQuestionHandler.sanitizeConceptualReply(
            question = question,
            generated = mixedModelReply,
            facts = facts,
            fallback = fallback
        )

        assertTrue(reply.contains("N = N₀·2^(−t/T)"))
        assertTrue(reply.contains("N₀ là số hạt"))
        assertTrue(reply.contains("N là số hạt còn lại"))
        assertTrue(reply.contains("thời gian t"))
        assertTrue(reply.contains("T là chu kì bán rã"))
        assertTrue(reply.contains("λ = ln2/T"))
        assertFalse(reply.contains("Q > 0"))
        assertFalse(reply.contains("Brown", ignoreCase = true))
        assertFalse(reply.contains("nhiệt", ignoreCase = true))
    }

    @Test
    fun firstLawAnswerUsesOnlyItsDefinitionAndCorrectSignConvention() {
        val question = "Nguyên lí I nhiệt động lực học là gì?"
        val facts = ConceptualQuestionHandler.relevantFacts(question, ruleCard)
        val ragContext = rag.retrieve(
            nodeIds = setOf("TH12_N1"),
            query = question,
            limit = 2,
            preferredNodeId = "TH12_N1"
        ).toPromptContext()
        val asciiRagContext = rag.retrieve(
            nodeIds = setOf("TH12_N1"),
            query = "nguyen li 1 nhiet dong luc hoc la gi",
            limit = 2,
            preferredNodeId = "TH12_N1"
        ).toPromptContext()
        val fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        val contaminatedModelReply =
            "Nguyên lí I là ΔU = A + Q. Chuyển động nhiệt là chuyển động hỗn loạn của các phân tử."

        assertTrue(facts.isNotEmpty())
        assertTrue(facts.none { it.contains("Brown", ignoreCase = true) || it.contains("chuyển động nhiệt", true) })
        assertTrue(ragContext.contains("ΔU = A + Q"))
        assertFalse(ragContext.contains("Brown", ignoreCase = true))
        assertFalse(ragContext.contains("chuyển động nhiệt", ignoreCase = true))
        assertTrue(asciiRagContext.contains("ΔU = A + Q"))
        assertFalse(asciiRagContext.contains("Brown", ignoreCase = true))
        assertFalse(asciiRagContext.contains("chuyển động nhiệt", ignoreCase = true))
        assertTrue(fallback.contains("ΔU = A + Q"))
        assertTrue(fallback.contains("A > 0") && fallback.contains("A < 0"))
        assertTrue(fallback.contains("Q > 0") && fallback.contains("Q < 0"))
        assertFalse(fallback.contains("Brown", ignoreCase = true))
        assertFalse(fallback.contains("chuyển động nhiệt", ignoreCase = true))
        assertEquals(
            fallback,
            ConceptualQuestionHandler.sanitizeConceptualReply(
                question = question,
                generated = contaminatedModelReply,
                facts = facts,
                fallback = fallback
            )
        )
    }

    @Test
    fun basicBrownianQuestionGetsTheCollisionMechanismAndAnExample() {
        val question = "Chuyển động Brown là gì?"
        val facts = ConceptualQuestionHandler.relevantFacts(question, ruleCard)
        val reply = ConceptualQuestionHandler.fallbackReply(question, facts)
        val prompt = ConceptualQuestionHandler.buildPrompt(question, facts)

        assertEquals(1, facts.size)
        assertTrue(reply.contains("hạt nhỏ lơ lửng"))
        assertTrue(reply.contains("phân tử môi trường va chạm không cân bằng"))
        assertTrue(reply.contains("Ví dụ: hạt phấn hoa"))
        assertTrue(prompt.contains("va chạm không cân bằng"))
        assertTrue(prompt.contains("không chép lại chỉ dẫn này"))
        assertFalse(reply.contains("chuyển động nhiệt là", ignoreCase = true))
        assertEquals(
            reply,
            ConceptualQuestionHandler.sanitizeConceptualReply(
                question = question,
                generated = "Em nghĩ các phân tử nào đang chuyển động?",
                facts = facts,
                fallback = reply
            )
        )

        val generated = ConceptualQuestionHandler.sanitizeConceptualReplyWithProvenance(
            question = question,
            generated = "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong nước, " +
                "do các phân tử nước va chạm không cân bằng từ mọi phía làm hạt đổi hướng. " +
                "Ví dụ: hạt phấn hoa trong nước rung lắc liên tục.",
            facts = facts,
            fallback = reply,
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )
        assertEquals(ResponseSource.LOCAL_LLM, generated.source)
        assertTrue(generated.candidateAccepted)
    }

    @Test
    fun bareRuleAndConceptQueriesMatchTheirRagCardsWithoutAnActiveProblem() {
        val expectedNodes = mapOf(
            "quy tắc bàn tay trái" to "MAG12_N2",
            "quy tắc nắm tay phải" to "MAG12_N1",
            "định luật Len-xơ" to "MAG12_N5",
            "hiện tượng cảm ứng điện từ" to "MAG12_N4",
            "chuyển động Brown" to "TH12_N1"
        )

        for ((query, nodeId) in expectedNodes) {
            assertEquals(nodeId, ConceptualQuestionHandler.matchRuleCard(query, rag.ruleCardsByNode.values)?.nodeId)
            assertTrue(
                query,
                ConceptualQuestionHandler.isConceptualQuestion(
                    query,
                    hasActiveNumericalProblem = false,
                    ruleCards = rag.ruleCardsByNode.values
                )
            )
            assertFalse(
                query,
                ConceptualQuestionHandler.isConceptualQuestion(
                    query,
                    hasActiveNumericalProblem = true,
                    ruleCards = rag.ruleCardsByNode.values
                )
            )
        }

        assertEquals(
            null,
            ConceptualQuestionHandler.matchRuleCard("quy tắc bàn tay trái trong bài có 2 A", rag.ruleCardsByNode.values)
        )
    }

    @Test
    fun completedNumericalProblemDoesNotSuppressLaterConceptualQuestions() {
        val priorMessages = listOf(
            "Khối khí nhận công 120 J và tỏa nhiệt 40 J. Tính độ biến thiên nội năng.",
            "80 J"
        )
        val completedTutorPrompt = "Chính xác! Độ biến thiên nội năng là 80 J. Em muốn thử bài khác không?"

        assertFalse(
            SocraticReplyFormatter.hasActiveNumericalProblem(priorMessages, completedTutorPrompt)
        )
        assertTrue(
            ConceptualQuestionHandler.isConceptualQuestion(
                "tại sao nội năng lại thay đổi?",
                SocraticReplyFormatter.hasActiveNumericalProblem(priorMessages, completedTutorPrompt)
            )
        )
    }

    @Test
    fun conceptualUserPromptContainsRelevantFactsWithoutSystemInstructions() {
        val question = "phân biệt chuyển động brown và chuyển động nhiệt"
        val facts = ConceptualQuestionHandler.relevantFacts(question, ruleCard)
        val prompt = ConceptualQuestionHandler.buildPrompt(question, facts)

        assertTrue(prompt.contains("Câu hỏi mới nhất của em: $question"))
        assertTrue(prompt.contains("Chuyển động Brown"))
        assertTrue(prompt.contains("Chuyển động nhiệt"))
        assertFalse(prompt.contains("Viết bằng tiếng Việt tự nhiên trong 2–3 câu ngắn"))
        assertTrue(SmallLlmPromptBuilder.SYSTEM_INSTRUCTION.contains("Trả lời học sinh trực tiếp"))
        assertFalse(prompt.contains("<think>"))
        assertFalse(prompt.contains("Bài toán đang làm"))
        assertFalse(prompt.contains("Hệ đang xét là vật hay khối khí nào"))
        assertEquals(
            "• Chuyển động nhiệt là chuyển động hỗn loạn không ngừng của chính các phân tử, nguyên tử cấu tạo nên vật.\n" +
                "• Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí, " +
                "do va chạm không cân bằng của các phân tử môi trường từ mọi phía.",
            ConceptualQuestionHandler.fallbackReply(facts)
        )
    }

    @Test
    fun rightHandRuleReplyIsConciseAndFocusedOnTheRule() {
        val question = "quy tắc nắm tay phải"
        val facts = ConceptualQuestionHandler.relevantFacts(
            question,
            requireNotNull(rag.ruleCardFor("MAG12_N1"))
        )
        val generated = "Trong tài liệu học, từ trường là môi trường vật chất gây lực từ. " +
            "Quy tắc nắm tay phải xác định chiều đường sức từ quanh dây dẫn. " +
            "Quy tắc này xác định hướng từ trường. (Trả lời trực tiếp, không lặp lại câu hỏi, dựa trên thông tin đã cho."

        val reply = ConceptualQuestionHandler.sanitizeConceptualReply(
            question = question,
            generated = generated,
            facts = facts,
            fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        )

        assertEquals(
            "Với dây dẫn thẳng, đặt ngón cái theo chiều dòng điện quy ước I; các ngón tay khum quanh dây chỉ chiều đường sức từ B. " +
                "Với ống dây, khum các ngón theo chiều dòng điện qua các vòng dây; ngón cái chỉ cực Bắc và chiều của B bên trong ống dây.",
            reply
        )
        assertEquals(2, reply.split(Regex("""(?<=[.!?])\s+""")).size)
        assertFalse(reply.contains("Trong tài liệu học"))
        assertFalse(reply.contains("từ trường là môi trường"))
        assertFalse(reply.contains("Trả lời trực tiếp"))
        assertFalse(reply.contains("quy tắc này xác định"))
    }

    @Test
    fun magneticForceExplanationUsesTheForceLawAndRejectsConflatedTerminology() {
        val question = "quy tắc bàn tay trái"
        val magneticCard = requireNotNull(rag.ruleCardFor("MAG12_N2"))
        val facts = ConceptualQuestionHandler.relevantFacts(question, magneticCard)
        val fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        val prompt = ConceptualQuestionHandler.buildPrompt(question, facts)
        val sanitized = ConceptualQuestionHandler.sanitizeConceptualReply(
            question = question,
            generated = "Lực từ thông phụ thuộc vào độ vuông góc giữa hai yếu tố.",
            facts = facts,
            fallback = fallback
        )

        assertTrue(fallback.contains("F = BIl·sinθ"))
        assertTrue(fallback.contains("góc giữa vectơ cảm ứng từ B và chiều dòng điện"))
        assertTrue(fallback.contains("từ thông là đại lượng khác"))
        assertTrue(prompt.contains("θ là góc giữa vectơ cảm ứng từ B với chiều dòng điện"))
        assertTrue(prompt.contains("Φ = BS·cosα"))
        assertFalse(sanitized.contains("lực từ thông", ignoreCase = true))
        assertTrue(sanitized.contains("F = BIl·sinθ"))
    }

    @Test
    fun sanitizerKeepsAValidConceptualExplanationInsteadOfUsingProblemBoilerplate() {
        val explanation = "Chuyển động nhiệt là chuyển động hỗn loạn của các phân tử. " +
            "Chuyển động Brown là chuyển động của hạt nhỏ lơ lửng do các phân tử va chạm."

        val sanitized = TutorResponseSanitizer.sanitize(
            explanation,
            "Hệ đang xét là vật hay khối khí nào?"
        )

        assertEquals(explanation, sanitized)
        assertFalse(sanitized.contains("Hệ đang xét là vật hay khối khí nào"))
    }
}
