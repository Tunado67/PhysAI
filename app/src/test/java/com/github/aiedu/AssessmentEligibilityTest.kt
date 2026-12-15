package com.github.aiedu

import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.NodeBktState
import com.github.aiedu.data.engine.OnDeviceDiagnosticEngine
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.data.engine.SocraticSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AssessmentEligibilityTest {
    @Test
    fun insufficientEvidenceDoesNotChangeBktOrInventDiagnosis() {
        val kgFile = listOf(
            File("src/main/assets/knowledge_graph_vatli12.json"),
            File("app/src/main/assets/knowledge_graph_vatli12.json")
        ).first { it.exists() }
        val kg = KnowledgeAssetLoader.parseKg(kgFile.readText())
        val prior = NodeBktState(
            nodeId = "GAS12_N1",
            chapter = "GAS",
            title = "Isoprocesses",
            pMastery = 0.61,
            threshold = 0.75,
            attempts = 4,
            correctCount = 2
        )
        val diagnostic = OnDeviceDiagnosticEngine(kg, mapOf(prior.nodeId to prior))
        val attempt = diagnostic.processAttempt(
            questionId = "Q_UNCLEAR",
            askedNodeId = prior.nodeId,
            studentAnswer = "Em không biết vì sao đại lượng đó đổi.",
            isCorrect = false,
            assessmentEligible = false
        )

        assertFalse(attempt.assessmentEligible)
        assertNull(attempt.diagnosis)
        assertEquals(0.61, attempt.pMasteryAfter, 0.0)
        assertEquals(4, diagnostic.stateNodes.getValue(prior.nodeId).attempts)

        val step = OnDeviceSocraticEngine(kg).step(
            diagnosticResult = attempt,
            isCorrect = false,
            sessionState = SocraticSessionState()
        )
        assertTrue(step.assistantMessage.contains("chưa đủ dữ kiện", ignoreCase = true))
        assertEquals(0, step.hintsUsedOnIssue)
    }
}
