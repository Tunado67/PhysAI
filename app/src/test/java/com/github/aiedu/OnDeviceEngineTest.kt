package com.github.aiedu

import com.github.aiedu.data.engine.KgDocument
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.OnDeviceDiagnosticEngine
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.data.engine.RagCorpus
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.SocraticSessionState
import com.github.aiedu.data.engine.SocraticTurnMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class OnDeviceEngineTest {
    private lateinit var kg: KgDocument
    private lateinit var rag: RagCorpus
    private lateinit var diagnostic: OnDeviceDiagnosticEngine
    private lateinit var socratic: OnDeviceSocraticEngine

    @Before
    fun setUp() {
        val assetsDir = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        ).first { it.exists() }

        val (loadedKg, loadedRag) = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        kg = loadedKg
        rag = loadedRag
        diagnostic = OnDeviceDiagnosticEngine(kg)
        socratic = OnDeviceSocraticEngine(kg)
    }

    @Test
    fun bundledAssetsLoadAll17NodesAndRagCorpus() {
        assertEquals(17, kg.nodes.size)
        assertTrue(rag.ruleCardFor("TH12_N1") != null)
        assertTrue(rag.questionsFor("GAS12_N2").isNotEmpty())
    }

    @Test
    fun brownianThermalConceptFallsBackWhenSmallModelInvertsRagDefinitions() {
        val question = "phân biệt chuyển động brown và chuyển động nhiệt"
        val facts = ConceptualQuestionHandler.relevantFacts(question, rag.ruleCardFor("TH12_N1"))
        val fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        val invertedModelReply =
            "Chuyển động hỗn loạn của các phân tử gọi là chuyển động Brown. " +
                "Chuyển động hỗn loạn của các hạt nhỏ lơ lửng gọi là chuyển động nhiệt. " +
                "Câu hỏi: Bạn hiểu chưa?"

        assertEquals(2, facts.size)
        assertTrue(facts.any { it.contains("chuyển động Brown", ignoreCase = true) })
        assertTrue(facts.any { it.contains("chuyển động nhiệt", ignoreCase = true) })

        val reply = ConceptualQuestionHandler.sanitizeConceptualReply(
            question = question,
            generated = invertedModelReply,
            facts = facts,
            fallback = fallback
        )
        val normalized = SocraticReplyFormatter.normalizeForIntent(reply)

        assertTrue(normalized.contains("chuyen dong nhiet la chuyen dong hon loan khong ngung cua chinh cac phan tu"))
        assertTrue(normalized.contains("chuyen dong brown la chuyen dong hon loan cua cac hat nho lo lung"))
        assertTrue(normalized.contains("hat phan hoa lo lung trong giot nuoc"))
        assertTrue(normalized.contains("phan tu nuoc chuyen dong nhanh hon"))
        assertFalse(normalized.contains("cau hoi:"))
    }

    @Test
    fun conceptualQuickActionsPreserveModeAndStayOnBrownianTopic() {
        val question = "phân biệt chuyển động brown và chuyển động nhiệt"
        val actions = listOf(
            "Cho ví dụ" to SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            "Giải thích thêm" to SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
        )

        for ((actionText, intent) in actions) {
            val session = SocraticSessionState()
            ConceptualQuestionHandler.updateTurnMode(
                sessionState = session,
                message = question,
                latestNonQuickActionLearnerMessage = null,
                hasActiveNumericalProblem = false
            )
            ConceptualQuestionHandler.updateTurnMode(
                sessionState = session,
                message = actionText,
                latestNonQuickActionLearnerMessage = question,
                hasActiveNumericalProblem = false
            )

            val reply = SocraticReplyFormatter.quickActionReply(
                intent = intent,
                nodeId = "TH12_N1",
                nodeTitle = "Mô hình động học phân tử",
                concept = question,
                unitHint = "",
                activeProblemStatement = question
            )

            assertEquals(SocraticTurnMode.CONCEPTUAL_QA, session.turnMode)
            assertFalse(reply.contains("Trong bài này, em sẽ xét đại lượng nào tiếp theo?"))
            assertTrue(reply.contains("chuyển động Brown"))
            assertTrue(reply.contains("chuyển động nhiệt"))
            if (intent == SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE) {
                assertTrue(reply.contains("hạt phấn hoa lơ lửng trong giọt nước"))
                assertTrue(reply.contains("chính các phân tử nước chuyển động nhanh hơn"))
            }
        }
    }

    @Test
    fun bareLeftHandRuleAndFollowUpActionsStayConceptualAndOnTopic() {
        val question = "quy tắc bàn tay trái"
        val cards = rag.ruleCardsByNode.values
        val ruleCard = requireNotNull(rag.ruleCardFor("MAG12_N2"))
        val session = SocraticSessionState()

        ConceptualQuestionHandler.updateTurnMode(
            sessionState = session,
            message = question,
            latestNonQuickActionLearnerMessage = null,
            hasActiveNumericalProblem = false,
            ruleCards = cards
        )

        assertEquals(SocraticTurnMode.CONCEPTUAL_QA, session.turnMode)
        assertEquals(question, session.activeConceptTopic)
        assertEquals("MAG12_N2", session.activeConceptRuleCard?.nodeId)
        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, session.currentTier)
        assertEquals(0, session.hintsUsedOnIssue)
        assertEquals(0, diagnostic.stateNodes.getValue("MAG12_N2").attempts)

        val facts = ConceptualQuestionHandler.relevantFacts(question, ruleCard)
        val initialReply = ConceptualQuestionHandler.sanitizeConceptualReply(
            question = question,
            generated = ":* Quy tắc bàn tay trái giúp ta xác định chiều của lực từ.",
            facts = facts,
            fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        )
        assertFalse(initialReply.startsWith(":*"))
        assertTrue(initialReply.contains("quy tắc bàn tay trái", ignoreCase = true))

        val explanation = conceptualQuickActionReply(session, "Giải thích thêm")
        val example = conceptualQuickActionReply(session, "Cho ví dụ")

        assertTrue(explanation.contains("F = BIl·sinθ"))
        assertTrue(explanation.contains("góc giữa vectơ cảm ứng từ B và chiều dòng điện"))
        assertTrue(example.contains("l = 0,2 m"))
        assertTrue(example.contains("I = 2 A"))
        assertTrue(example.contains("B = 0,5 T"))
        assertEquals(1, example.count { it == '?' })
        for (reply in listOf(explanation, example)) {
            assertFalse(reply.contains("Mình tiếp tục từ ý vừa rồi nhé"))
            assertFalse(reply.contains("Trong bài này, em sẽ xét đại lượng nào tiếp theo?"))
            assertEquals(SocraticTurnMode.CONCEPTUAL_QA, session.turnMode)
            assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, session.currentTier)
            assertEquals(0, session.hintsUsedOnIssue)
        }
    }

    private fun conceptualQuickActionReply(
        session: SocraticSessionState,
        action: String
    ): String {
        ConceptualQuestionHandler.updateTurnMode(
            sessionState = session,
            message = action,
            latestNonQuickActionLearnerMessage = session.activeConceptTopic,
            hasActiveNumericalProblem = false,
            ruleCards = rag.ruleCardsByNode.values
        )
        return SocraticReplyFormatter.quickActionReply(
            intent = requireNotNull(SocraticReplyFormatter.quickActionIntent(action)),
            nodeId = requireNotNull(session.activeConceptRuleCard).nodeId,
            nodeTitle = kg.nodes.first { it.id == "MAG12_N2" }.title,
            concept = requireNotNull(session.activeConceptTopic),
            unitHint = "",
            activeProblemStatement = ""
        )
    }

    @Test
    fun weakAndMasteredPrerequisitesChangeRootCause() {
        diagnostic.stateNodes.getValue("TH12_N1").pMastery = 0.20
        val (weakRoot, weakChain) = diagnostic.findRootCause("TH12_N2")
        assertEquals("TH12_N1", weakRoot)
        assertEquals(listOf("TH12_N1", "TH12_N2"), weakChain)

        diagnostic.stateNodes.getValue("TH12_N1").pMastery = 0.90
        val (masteredRoot, masteredChain) = diagnostic.findRootCause("TH12_N2")
        assertEquals("TH12_N2", masteredRoot)
        assertEquals(listOf("TH12_N2"), masteredChain)
    }

    @Test
    fun errorCategoriesCoverUnitSignMathAndConcept() {
        val cases = listOf(
            Triple("GAS12_N2", "Quên cộng 273, không đổi °C sang K", "CONDITION_UNIT_SIGN"),
            Triple("GAS12_N3", "Em tính nhầm tỉ số mật độ", "MATH_TRANSFORM"),
            Triple("TH12_N1", "Em đồng nhất nội năng với nhiệt độ", "CONCEPT_GAP"),
            Triple("TH12_N1", "Khí nở nên em chọn dấu dương cho A", "CONDITION_UNIT_SIGN")
        )
        for ((nodeId, answer, expectedCategory) in cases) {
            val result = diagnostic.classifyError(nodeId, nodeId, answer)
            assertEquals("Failed for: $answer", expectedCategory, result.category)
        }
    }

    @Test
    fun classificationChecksAskedNodeBeforePrerequisite() {
        val result = diagnostic.classifyError("GAS12_N2", "GAS12_N1", "Em quên đổi °C sang K")
        assertEquals("GAS12_N2", result.matchedNodeId)
        assertEquals("CONDITION_UNIT_SIGN", result.category)
    }

    @Test
    fun hintAssistedCorrectAnswerIsDampenedAndCapped() {
        val prior = 0.35
        val updated = diagnostic.updateBkt("TH12_N1", isCorrect = true, hintsUsed = 2)
        assertTrue(updated <= prior + 0.08)
        assertTrue(updated > prior)

        val standardEngine = OnDeviceDiagnosticEngine(kg)
        val standardUpdated = standardEngine.updateBkt("TH12_N1", isCorrect = true, hintsUsed = 0)
        assertTrue(updated < standardUpdated)
    }

    @Test
    fun rootCauseTargetDrivesT2T3AndT4RecoveryFlow() {
        diagnostic.stateNodes.getValue("TH12_N1").pMastery = 0.10
        val diag = diagnostic.processAttempt(
            questionId = "Q_GAS_02",
            askedNodeId = "GAS12_N2",
            studentAnswer = "Em thay trực tiếp °C vào phương trình",
            isCorrect = false
        )
        assertEquals("TH12_N1", diag.rootCauseNodeId)

        val session = SocraticSessionState()
        val first = socratic.step(diag, isCorrect = false, sessionState = session)
        val second = socratic.step(diag, isCorrect = false, sessionState = session)
        val recovered = socratic.step(diag, isCorrect = true, sessionState = session)

        assertEquals(OnDeviceSocraticEngine.T2_CONDITION_COUNTEREXAMPLE, first.tier)
        assertEquals(OnDeviceSocraticEngine.T3_MICRO_STEP_REMEDIAL, second.tier)
        assertEquals("TH12_N1", first.targetNodeId)
        assertEquals(diag.rootCauseNodeId, second.targetNodeId)
        assertEquals(OnDeviceSocraticEngine.T4_GENERALIZE, recovered.tier)
        assertEquals(0, recovered.hintsUsedOnIssue)
        assertEquals(3, session.history.size)
    }

    @Test
    fun hintLimitStopsIncrementingOnFourthWrongAttempt() {
        val diag = diagnostic.processAttempt(
            questionId = "Q_GAS_02",
            askedNodeId = "GAS12_N2",
            studentAnswer = "Quên đổi °C sang K",
            isCorrect = false
        )
        val session = SocraticSessionState()
        val results = (1..(OnDeviceSocraticEngine.MAX_HINTS + 1)).map {
            socratic.step(diag, isCorrect = false, sessionState = session)
        }
        val capped = results.last()

        assertTrue(capped.reachedHintLimit)
        assertEquals(OnDeviceSocraticEngine.T3_MICRO_STEP_REMEDIAL, capped.tier)
        assertEquals(OnDeviceSocraticEngine.MAX_HINTS, capped.hintsUsedOnIssue)
        assertFalse(capped.spoilerBlocked)
    }

    @Test
    fun brownianExampleQuickActionStaysOnTheActiveQuestionEvenWhenNodeIsThermodynamics() {
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = "TH12_N1",
            nodeTitle = "Nội năng",
            concept = "chuyển động nhiệt khác chuyển động brown là gì?",
            unitHint = "",
            activeProblemStatement = "",
            latestUserQuestion = "chuyển động nhiệt khác chuyển động brown là gì?"
        )

        assertTrue(reply.contains("hạt phấn hoa", ignoreCase = true))
        assertTrue(reply.contains("chuyển động Brown", ignoreCase = true))
        assertFalse(reply.contains("nội năng", ignoreCase = true))
        assertFalse(reply.contains("khí lí tưởng", ignoreCase = true))
    }

    @Test
    fun freshFirstLawTopicIsConceptualAndClearsPreviousHintState() {
        val session = SocraticSessionState().apply {
            currentTier = OnDeviceSocraticEngine.T2_CONDITION_COUNTEREXAMPLE
            hintsUsedOnIssue = 2
            activeConceptTopic = "chuyển động Brown"
        }
        val question = "nguyên lí 1 nhiệt động lực học"

        ConceptualQuestionHandler.updateTurnMode(
            sessionState = session,
            message = question,
            latestNonQuickActionLearnerMessage = "chuyển động nhiệt khác chuyển động brown là gì?",
            hasActiveNumericalProblem = false
        )

        assertTrue(ConceptualQuestionHandler.isConceptualQuestion(question, false))
        assertEquals(question, session.activeConceptTopic)
        ConceptualQuestionHandler.resetSocraticAttempt(session)
        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, session.currentTier)
        assertEquals(0, session.hintsUsedOnIssue)
    }

    @Test
    fun persistedTutorStateRestoresTierAndCapsHints() {
        val session = SocraticSessionState()
        socratic.restoreSessionState(
            sessionState = session,
            tier = OnDeviceSocraticEngine.T3_MICRO_STEP_REMEDIAL,
            hintCount = OnDeviceSocraticEngine.MAX_HINTS + 2,
            questionId = "Q_TH12_N1_NB_01",
            targetNodeId = "TH12_N1",
            errorCode = "ERR_TH12_01_A"
        )

        assertEquals(OnDeviceSocraticEngine.T3_MICRO_STEP_REMEDIAL, session.currentTier)
        assertEquals(OnDeviceSocraticEngine.MAX_HINTS, session.hintsUsedOnIssue)
        assertTrue(session.activeIssueKey!!.contains("TH12_N1"))
    }

    @Test
    fun antiSpoilerGuardBlocksAnswerLeakage() {
        val (_, blocked1) = OnDeviceSocraticEngine.antiSpoilerGuard("Kết quả bằng 2 atm; em kiểm tra lại nhé")
        val (_, blocked2) = OnDeviceSocraticEngine.antiSpoilerGuard("The final answer is 150 J")
        assertTrue(blocked1)
        assertTrue(blocked2)
    }

    @Test
    fun firstLawPartialAnswersAdvanceWithoutConsumingHints() {
        val problem = "Người ta thực hiện công 120 J để nén một khối khí trong xi-lanh, " +
            "khí tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."
        val session = SocraticSessionState()
        val answers = listOf(
            "A nhận công nên dương, Q toả nhiệt nên âm?",
            "đề bài cho nhận công là 120j còn toả nhiệt là 40j"
        )

        answers.forEach { answer ->
            val isProgress = SocraticReplyFormatter.isFirstLawProgressAnswer(problem, answer, "TH12_N1")
            assertTrue(isProgress)
            val diagnosticResult = diagnostic.processAttempt(
                questionId = "Q_TH12_N1_NB_01",
                askedNodeId = "TH12_N1",
                studentAnswer = answer,
                isCorrect = isProgress,
                hintsUsed = session.hintsUsedOnIssue
            )
            val result = socratic.step(
                diagnosticResult = diagnosticResult,
                isCorrect = isProgress,
                sessionState = session,
                studentAnswer = answer,
                activeProblemStatement = problem
            )

            assertEquals(0, result.hintsUsedOnIssue)
            assertTrue(result.assistantMessage.contains("ΔU = A + Q"))
            assertFalse(result.assistantMessage.contains("80 J"))
            assertTrue(result.assistantMessage.trim().split(Regex("""(?<=[.!?])\s+""")).size <= 3)
        }
    }

    @Test
    fun firstLawFinalAnswersAreGradedAgainstTheActiveQuestionAndCompleteTheProblem() {
        val problem = "Người ta thực hiện công 120 J để nén một khối khí trong xi-lanh, " +
            "khí tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."

        for (finalAnswer in listOf("80?", "ΔU=80j")) {
            val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()
            val solveRequest = "giải?"
            val signQuestion = SocraticReplyFormatter.stepOneReply(solveRequest, problem, "TH12_N1")!!
            history += SocraticReplyFormatter.ConversationTurn(false, solveRequest)
            history += SocraticReplyFormatter.ConversationTurn(true, signQuestion)

            val signAnswer = "A dương Q âm?"
            val substitutionQuestion = SocraticReplyFormatter.firstLawProgressReply(
                problem,
                signAnswer,
                "TH12_N1",
                history
            )!!
            assertTrue(substitutionQuestion.contains("A = +120 J"))
            assertTrue(substitutionQuestion.contains("Q = -40 J"))
            history += SocraticReplyFormatter.ConversationTurn(false, signAnswer)
            history += SocraticReplyFormatter.ConversationTurn(true, substitutionQuestion)
            for (substitution in listOf("A = +120 J, Q = -40 J", "120 + (-40)", "120 - 40")) {
                assertTrue(
                    "Should accept signed substitution '$substitution'",
                    SocraticReplyFormatter.isFirstLawProgressAnswer(
                        problem,
                        substitution,
                        "TH12_N1",
                        history
                    )
                )
            }

            val finalQuestionHistory = history.toMutableList().apply {
                add(SocraticReplyFormatter.ConversationTurn(false, "A = +120 J, Q = -40 J"))
                add(
                    SocraticReplyFormatter.ConversationTurn(
                        true,
                        "Thay vào ΔU = A + Q rồi tự tính; em được bao nhiêu J?"
                    )
                )
            }
            for (answer in listOf(
                    "80j",
                    "80 J",
                    "+80 J",
                    "= 80",
                    "Em tính được 80 J",
                    "ΔU = 80 J",
                    "120 - 40 = 80"
                )
            ) {
                assertTrue(
                    "Should accept final result '$answer' when asked for the final value",
                    SocraticReplyFormatter.isFirstLawProgressAnswer(
                        problem,
                        answer,
                        "TH12_N1",
                        finalQuestionHistory
                    )
                )
            }
            for (incompleteSubstitution in listOf("120 - 40", "ΔU = 120 - 40")) {
                assertFalse(
                    "An unevaluated substitution must not complete the problem",
                    SocraticReplyFormatter.isFirstLawProgressAnswer(
                        problem,
                        incompleteSubstitution,
                        "TH12_N1",
                        finalQuestionHistory
                    )
                )
            }
            assertFalse(
                SocraticReplyFormatter.isFirstLawProgressAnswer(
                    problem,
                    "70 J",
                    "TH12_N1",
                    finalQuestionHistory
                )
            )
            assertFalse(
                SocraticReplyFormatter.firstLawProgressReply(
                    problem,
                    "70 J",
                    "TH12_N1",
                    finalQuestionHistory
                )!!.contains("Chưa đúng dấu")
            )

            assertTrue(
                "Should accept final result '$finalAnswer'",
                SocraticReplyFormatter.isFirstLawProgressAnswer(
                    problem,
                    finalAnswer,
                    "TH12_N1",
                    history
                )
            )

            val freshDiagnostic = OnDeviceDiagnosticEngine(kg)
            val masteryBefore = freshDiagnostic.getMastery("TH12_N1")
            val attempt = freshDiagnostic.processAttempt(
                questionId = "Q_TH12_N1_NB_01",
                askedNodeId = "TH12_N1",
                studentAnswer = finalAnswer,
                isCorrect = true,
                hintsUsed = 0
            )
            val session = SocraticSessionState()
            val reply = socratic.step(
                diagnosticResult = attempt,
                isCorrect = true,
                sessionState = session,
                studentAnswer = finalAnswer,
                activeProblemStatement = problem,
                recentConversation = history
            )

            assertTrue(attempt.isCorrect)
            assertTrue(attempt.pMasteryAfter > masteryBefore)
            assertEquals(0, reply.hintsUsedOnIssue)
            assertFalse(reply.assistantMessage, reply.assistantMessage.contains("Chưa đúng dấu"))
            assertTrue(reply.assistantMessage.contains("Chính xác!"))
            assertTrue(reply.assistantMessage.contains("80 J"))
            assertTrue(reply.assistantMessage.contains("thử bài khác"))
        }
    }
}
