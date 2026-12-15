package com.github.aiedu

import com.github.aiedu.data.StudentAttemptEvaluator
import com.github.aiedu.data.engine.KgDocument
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.OnDeviceDiagnosticEngine
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.SocraticSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class SocraticEvaluationPipelineTest {
    private lateinit var kg: KgDocument
    private lateinit var diagnostic: OnDeviceDiagnosticEngine
    private lateinit var socratic: OnDeviceSocraticEngine

    private val problem = "Người ta thực hiện công 120 J để nén một khối khí trong xi-lanh, " +
        "khí tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."
    private val nodeId = "TH12_N1"
    private val questionId = "Q_TH12_N1_NB_01"

    @Before
    fun setUp() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        kg = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        ).first
        diagnostic = OnDeviceDiagnosticEngine(kg)
        socratic = OnDeviceSocraticEngine(kg)
    }

    @Test
    fun completeAnswerAfterSignsIsSolvedImmediatelyWithoutRepeatingSubstitutionPrompt() {
        val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()
        val session = SocraticSessionState()
        val initialPrompt = SocraticReplyFormatter.stepOneReply("giải?", problem, nodeId)!!
        history += turn(isTutor = true, content = initialPrompt)

        val signs = "A dương Q âm"
        val signsAttempt = evaluate(signs, history)
        assertTrue(signsAttempt.isCorrect)
        val signsStep = socratic.step(
            signsAttempt,
            isCorrect = true,
            sessionState = session,
            studentAnswer = signs,
            activeProblemStatement = problem,
            recentConversation = history
        )
        val substitutionPrompt = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = signsStep.assistantMessage,
            activeProblemStatement = problem,
            latestAnswer = signs,
            nodeId = nodeId,
            tier = signsStep.tier,
            hintCount = signsStep.hintsUsedOnIssue,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )
        assertFalse(substitutionPrompt.contains("80 J"))
        history += turn(isTutor = false, content = signs)
        history += turn(isTutor = true, content = substitutionPrompt)

        val completeAnswer = "A=120j Q=-40j => ΔU=120-40=80j"
        assertEquals(true, StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, completeAnswer, problem, history))
        val masteryBefore = diagnostic.getMastery(nodeId)
        val solvedAttempt = evaluate(completeAnswer, history)
        assertTrue(solvedAttempt.isCorrect)
        val solvedStep = socratic.step(
            solvedAttempt,
            isCorrect = true,
            sessionState = session,
            studentAnswer = completeAnswer,
            activeProblemStatement = problem,
            recentConversation = history
        )
        val finalReply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = solvedStep.assistantMessage,
            activeProblemStatement = problem,
            latestAnswer = completeAnswer,
            nodeId = nodeId,
            tier = solvedStep.tier,
            hintCount = solvedStep.hintsUsedOnIssue,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )

        assertTrue(finalReply.contains("Chính xác!"))
        assertTrue(finalReply.contains("80 J"))
        assertTrue(finalReply.contains("ΔU = 120 - 40 = 80 J"))
        assertFalse(finalReply.contains("Hãy gắn dấu"))
        assertFalse(finalReply.contains("viết phép thay"))
        assertFalse(OnDeviceSocraticEngine.antiSpoilerGuard(finalReply).second)
        assertEquals(0, solvedStep.hintsUsedOnIssue)
        assertTrue(solvedAttempt.pMasteryAfter > masteryBefore)
        history += turn(isTutor = false, content = completeAnswer)
        history += turn(isTutor = true, content = finalReply)
        assertEquals(
            null,
            SocraticReplyFormatter.firstLawProgressReply(
                problem,
                "Vì sao nội năng tăng khi khí nhận công?",
                nodeId,
                history
            )
        )
    }

    @Test
    fun lowercaseCasualSignAnswerStaysAtT1AndAdvancesToSignedSubstitution() {
        val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()
        val session = SocraticSessionState()
        val initialPrompt = SocraticReplyFormatter.stepOneReply("giải?", problem, nodeId)!!
        history += turn(isTutor = true, content = initialPrompt)

        val acceptedSignAnswers = listOf(
            "a dương q âm",
            "A dương Q âm",
            "a dương còn q âm",
            "A > 0, Q < 0",
            "A mang dấu dương, Q mang dấu âm"
        )
        acceptedSignAnswers.forEach { answer ->
            assertTrue(
                "Should accept sign answer '$answer'",
                SocraticReplyFormatter.isFirstLawProgressAnswer(problem, answer, nodeId, history)
            )
        }

        val signs = "a dương q âm"
        val masteryBefore = diagnostic.getMastery(nodeId)
        val signsAttempt = evaluate(signs, history)
        assertTrue(signsAttempt.isCorrect)
        val signsStep = socratic.step(
            signsAttempt,
            isCorrect = true,
            sessionState = session,
            studentAnswer = signs,
            activeProblemStatement = problem,
            recentConversation = history
        )

        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, signsStep.tier)
        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, session.currentTier)
        assertEquals(0, signsStep.hintsUsedOnIssue)
        assertTrue(signsStep.assistantMessage.startsWith("Đúng rồi: khí bị nén nên A > 0, tỏa nhiệt nên Q < 0."))
        assertTrue(signsStep.assistantMessage.contains("A = +120 J"))
        assertTrue(signsStep.assistantMessage.contains("Q = -40 J"))
        assertTrue(signsStep.assistantMessage.contains("ΔU = A + Q"))
        assertTrue(signsAttempt.pMasteryAfter > masteryBefore)

        history += turn(isTutor = false, content = signs)
        history += turn(isTutor = true, content = signsStep.assistantMessage)
        val substitution = "a=120j q=-40j => delta u = 80j"
        val substitutionAttempt = evaluate(substitution, history)
        assertTrue(substitutionAttempt.isCorrect)
        val completedStep = socratic.step(
            substitutionAttempt,
            isCorrect = true,
            sessionState = session,
            studentAnswer = substitution,
            activeProblemStatement = problem,
            recentConversation = history
        )
        val completedReply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = completedStep.assistantMessage,
            activeProblemStatement = problem,
            latestAnswer = substitution,
            nodeId = nodeId,
            tier = completedStep.tier,
            hintCount = completedStep.hintsUsedOnIssue,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )

        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, completedStep.tier)
        assertEquals(0, completedStep.hintsUsedOnIssue)
        assertTrue(completedReply.contains("Chính xác!"))
        assertTrue(completedReply.contains("80 J"))
    }

    @Test
    fun screenshotProblemRecognizesSignsAndAsksForSubstitutionWithoutEscalating() {
        val screenshotProblem = "Người ta thực hiện một công 120 J để nén một khối khí trong xi-lanh, " +
            "khi đó khối khí truyền ra bên ngoài một nhiệt lượng 40 J. " +
            "Độ biến thiên nội năng của khối khí là..."
        val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()
        val session = SocraticSessionState()
        history += turn(
            isTutor = true,
            content = SocraticReplyFormatter.stepOneReply("giải?", screenshotProblem, nodeId)!!
        )

        listOf(
            "a dương q âm",
            "a duong q am",
            "A > 0, Q < 0",
            "nhận công, tỏa nhiệt"
        ).forEach { answer ->
            assertEquals(
                "Expected '$answer' to be recognized for the screenshot problem",
                true,
                StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, answer, screenshotProblem, history)
            )
        }

        val signs = "a dương q âm"
        val isCorrect = StudentAttemptEvaluator.evaluateFirstLawAttempt(
            nodeId,
            signs,
            screenshotProblem,
            history
        ) == true
        val masteryBefore = diagnostic.getMastery(nodeId)
        val attempt = diagnostic.processAttempt(
            questionId = questionId,
            askedNodeId = nodeId,
            studentAnswer = signs,
            isCorrect = isCorrect
        )
        assertTrue(attempt.isCorrect)
        val step = socratic.step(
            diagnosticResult = attempt,
            isCorrect = isCorrect,
            sessionState = session,
            studentAnswer = signs,
            activeProblemStatement = screenshotProblem,
            recentConversation = history
        )
        val nextPrompt = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = step.assistantMessage,
            activeProblemStatement = screenshotProblem,
            latestAnswer = signs,
            nodeId = nodeId,
            tier = step.tier,
            hintCount = step.hintsUsedOnIssue,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )

        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, step.tier)
        assertEquals(OnDeviceSocraticEngine.T1_ORIENTATION, session.currentTier)
        assertEquals(0, step.hintsUsedOnIssue)
        assertTrue(nextPrompt.startsWith("Đúng rồi: khí bị nén nên A > 0, tỏa nhiệt nên Q < 0."))
        assertTrue(nextPrompt.contains("A = +120 J"))
        assertTrue(nextPrompt.contains("Q = -40 J"))
        assertTrue(nextPrompt.contains("ΔU = A + Q"))
        assertFalse(nextPrompt.contains("Đề chưa cho biết chiều trao đổi năng lượng"))
        assertFalse(nextPrompt.contains("80 J"))
        assertFalse(step.reachedHintLimit)
        assertTrue(attempt.pMasteryAfter > masteryBefore)
    }

    @Test
    fun screenshotSequenceKeepsFirstLawContextAndAdvancesFromSignsToCalculation() {
        val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()
        val initialQuestion = SocraticReplyFormatter.stepOneReply("giải?", problem, nodeId)!!
        assertTrue(initialQuestion.contains("A, Q"))
        assertFalse(initialQuestion.contains("80 J"))
        history += turn(isTutor = true, content = initialQuestion)

        val signs = "a dương q âm"
        assertTrue(SocraticReplyFormatter.isFirstLawProgressAnswer(problem, signs, nodeId, history))
        val signsReply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = "Hệ đang xét là vật hay khối khí nào?",
            activeProblemStatement = problem,
            latestAnswer = signs,
            nodeId = nodeId,
            tier = OnDeviceSocraticEngine.T1_ORIENTATION,
            hintCount = 0,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )
        assertTrue(signsReply.contains("A = +120 J"))
        assertTrue(signsReply.contains("Q = -40 J"))
        assertTrue(signsReply.contains("ΔU = A + Q"))
        assertFalse(signsReply.contains("80 J"))
        assertTrue(signsReply.trim().split(Regex("""(?<=[.!?])\s+""")).size <= 3)
        history += turn(isTutor = false, content = signs)
        history += turn(isTutor = true, content = signsReply)

        val directions = "nhận công toả nhiệt"
        assertTrue(SocraticReplyFormatter.isFirstLawProgressAnswer(problem, directions, nodeId, history))
        val calculationQuestion = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = "Đề chưa cho biết chiều trao đổi năng lượng.",
            activeProblemStatement = problem,
            latestAnswer = directions,
            nodeId = nodeId,
            tier = OnDeviceSocraticEngine.T1_ORIENTATION,
            hintCount = 0,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )
        assertTrue(calculationQuestion.contains("A = +120 J"))
        assertTrue(calculationQuestion.contains("Q = -40 J"))
        assertTrue(calculationQuestion.contains("ΔU = A + Q"))
        assertFalse(calculationQuestion.contains("chiều trao đổi năng lượng"))
        assertFalse(calculationQuestion.contains("80 J"))
        assertTrue(calculationQuestion.trim().split(Regex("""(?<=[.!?])\s+""")).size <= 3)
        history += turn(isTutor = false, content = directions)
        history += turn(isTutor = true, content = calculationQuestion)

        val answer = "80 J"
        assertEquals(true, StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, answer, problem, history))
        val completion = SocraticReplyFormatter.firstLawProgressReply(problem, answer, nodeId, history)!!
        assertTrue(completion.contains("ΔU = 120 - 40 = 80 J"))
        assertFalse(OnDeviceSocraticEngine.antiSpoilerGuard(completion).second)
    }

    @Test
    fun signedSubstitutionAsksForArithmeticThenCompleteEquationSolves() {
        val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()
        val session = SocraticSessionState()
        val initialPrompt = SocraticReplyFormatter.stepOneReply("giải?", problem, nodeId)!!
        history += turn(isTutor = true, content = initialPrompt)
        val signs = "A dương Q âm"
        val signsPrompt = SocraticReplyFormatter.firstLawProgressReply(problem, signs, nodeId, history)!!
        history += turn(isTutor = false, content = signs)
        history += turn(isTutor = true, content = signsPrompt)

        val substitution = "A = +120 J, Q = -40 J"
        assertEquals(true, StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, substitution, problem, history))
        val substitutionPrompt = SocraticReplyFormatter.firstLawProgressReply(problem, substitution, nodeId, history)!!
        assertTrue(substitutionPrompt.contains("bao nhiêu J"))
        assertFalse(substitutionPrompt.contains("80 J"))
        history += turn(isTutor = false, content = substitution)
        history += turn(isTutor = true, content = substitutionPrompt)

        val completeAnswer = "ΔU=A+Q=120-40=80"
        val solvedAttempt = evaluate(completeAnswer, history)
        assertTrue(
            "Expected full substitution to solve; recognized progress=" +
                SocraticReplyFormatter.isFirstLawProgressAnswer(problem, completeAnswer, nodeId, history),
            solvedAttempt.isCorrect
        )
        val solvedStep = socratic.step(
            solvedAttempt,
            isCorrect = true,
            sessionState = session,
            studentAnswer = completeAnswer,
            activeProblemStatement = problem,
            recentConversation = history
        )
        val finalReply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = solvedStep.assistantMessage,
            activeProblemStatement = problem,
            latestAnswer = completeAnswer,
            nodeId = nodeId,
            tier = solvedStep.tier,
            hintCount = solvedStep.hintsUsedOnIssue,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )

        assertTrue(finalReply.contains("Chính xác!"))
        assertTrue(finalReply.contains("80 J"))
        assertEquals(0, solvedStep.hintsUsedOnIssue)
    }

    @Test
    fun consistentButPhysicallyWrongPositiveSumIsLoggedAsSignError() {
        val history = listOf(
            turn(
                isTutor = true,
                content = SocraticReplyFormatter.stepOneReply("giải?", problem, nodeId)!!
            )
        )
        val wrongAnswer = "ΔU = 120 + 40 = 160"

        assertTrue(StudentAttemptEvaluator.hasConsistentArithmeticEquation(wrongAnswer))
        assertEquals(false, StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, wrongAnswer, problem, history))
        assertEquals(
            "CONDITION_UNIT_SIGN",
            StudentAttemptEvaluator.firstLawSignErrorCategory(nodeId, wrongAnswer, problem, history)
        )
        val attempt = evaluate(wrongAnswer, history)
        assertFalse(attempt.isCorrect)
        val signMisconception = kg.nodes.first { it.id == nodeId }
            .misconceptions.first { it.category == "CONDITION_UNIT_SIGN" }
        assertEquals("CONDITION_UNIT_SIGN", signMisconception.category)
        assertEquals("ERR_TH12_01_B", signMisconception.code)
        assertEquals(
            "CONDITION_UNIT_SIGN",
            StudentAttemptEvaluator.firstLawSignErrorCategory(
                nodeId,
                "A = -120 J, Q = +40 J",
                problem,
                history
            )
        )
    }

    @Test
    fun numericSubstitutionWithoutResultIsNotMarkedSolvedAndCheckChipIsRecognized() {
        val history = listOf(
            turn(
                isTutor = true,
                content = "A và Q mang dấu nào?"
            )
        )
        val substitution = "ΔU = 120 - 40"

        assertEquals(true, StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, substitution, problem, history))
        val nextStep = SocraticReplyFormatter.firstLawProgressReply(problem, substitution, nodeId, history)!!
        assertTrue(nextStep.contains("bao nhiêu J"))
        assertFalse(nextStep.contains("80 J"))
        assertTrue(
            SocraticReplyFormatter.quickActionIntent("Kiểm tra") ==
                SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS
        )
    }

    @Test
    fun equalMagnitudesRemainDistinctAndZeroChangeIsConfirmedAccurately() {
        val equalMagnitudeProblem = "Khí nhận công 40 J khi bị nén và tỏa nhiệt lượng 40 J ra môi trường. " +
            "Tính độ biến thiên nội năng."
        val answer = "A = +40 J, Q = -40 J, ΔU = 0 J"

        assertTrue(SocraticReplyFormatter.isFirstLawProgressAnswer(equalMagnitudeProblem, answer, nodeId))
        val reply = SocraticReplyFormatter.firstLawProgressReply(equalMagnitudeProblem, answer, nodeId)!!
        assertTrue(reply.contains("ΔU = 40 - 40 = 0 J"))
        assertTrue(reply.contains("nội năng không đổi"))
    }

    private fun evaluate(
        answer: String,
        history: List<SocraticReplyFormatter.ConversationTurn>
    ) = diagnostic.processAttempt(
        questionId = questionId,
        askedNodeId = nodeId,
        studentAnswer = answer,
        isCorrect = StudentAttemptEvaluator.evaluateFirstLawAttempt(nodeId, answer, problem, history) == true
    )

    private fun turn(isTutor: Boolean, content: String) =
        SocraticReplyFormatter.ConversationTurn(isTutor = isTutor, content = content)
}
