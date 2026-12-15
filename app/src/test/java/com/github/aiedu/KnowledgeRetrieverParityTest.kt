package com.github.aiedu

import com.github.aiedu.data.engine.LegacyCorpusRetriever
import com.github.aiedu.data.engine.RagRetrieval
import com.github.aiedu.data.engine.RagCorpus
import com.github.aiedu.data.engine.RagQuestion
import com.github.aiedu.data.engine.RagRuleCard
import com.github.aiedu.data.engine.RetrievalRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeRetrieverParityTest {
    @Test
    fun adapterDelegatesAndPreservesRecordOrderScoresMetadataAndScope() {
        val corpus = corpus()
        val request = RetrievalRequest(
            nodeIds = linkedSetOf("TH12_N1", "MAG12_N1"),
            query = "Nguyên lí I nhiệt động lực học",
            limit = 2,
            preferredNodeId = "TH12_N1"
        )
        val direct = corpus.retrieve(request.nodeIds, request.query, request.limit, request.preferredNodeId)
        val adapted = LegacyCorpusRetriever(corpus).retrieve(request)
        val legacy = requireNotNull(adapted.legacyRetrieval)

        assertEquals(listOf("RC_TH12_N1_01", "RC_MAG12_N1_01", "Q_TH12_N1_01"), direct.recordIds)
        assertEquals(direct.recordIds, legacy.recordIds)
        assertEquals(direct.recordScores, legacy.recordScores)
        assertEquals(direct.toPromptContext(), legacy.toPromptContext())
        assertEquals(direct.ruleCards, legacy.ruleCards)
        assertEquals(direct.questions, legacy.questions)
        assertEquals(direct.recordIds, adapted.evidence.map { it.evidenceId })
        assertEquals(listOf("THERM", "MAG", "THERM"), adapted.evidence.map { it.chapterId })
        assertEquals(
            direct.recordIds.map { direct.recordScores[it] },
            adapted.evidence.map { it.retrievalScore }
        )
        assertTrue(adapted.evidence.all { it.pageStart == null && it.pageEnd == null && it.verified == null })
    }

    @Test
    fun unknownNodesAndEmptyOrBlankQueriesPreserveLegacyEmptyBehavior() {
        val corpus = corpus()
        val adapter = LegacyCorpusRetriever(corpus)
        for (request in listOf(
            RetrievalRequest(setOf("UNKNOWN"), "thermodynamics"),
            RetrievalRequest(setOf("TH12_N1"), ""),
            RetrievalRequest(setOf("TH12_N1"), "   ")
        )) {
            val direct = corpus.retrieve(request.nodeIds, request.query, request.limit, request.preferredNodeId)
            val result = adapter.retrieve(request)
            assertEquals(direct.recordIds, result.legacyRetrieval?.recordIds)
            assertEquals(direct.recordIds, result.evidence.map { it.evidenceId })
            assertEquals(direct.recordIds.map { direct.recordScores[it] }, result.evidence.map { it.retrievalScore })
        }
        assertTrue(adapter.retrieve(RetrievalRequest(setOf("UNKNOWN"), "thermodynamics")).evidence.isEmpty())
        val blankQueryResult = adapter.retrieve(RetrievalRequest(setOf("TH12_N1"), ""))
        assertEquals(listOf("RC_TH12_N1_01", "Q_TH12_N1_01"), blankQueryResult.evidence.map { it.evidenceId })
        assertTrue(blankQueryResult.evidence.all { it.retrievalScore == 0.0 })
    }

    @Test
    fun emptyCorpusProducesEmptyLegacyPayloadWithoutInventedEvidence() {
        val empty = RagCorpus(emptyMap(), emptyMap())
        val result = LegacyCorpusRetriever(empty).retrieve(RetrievalRequest(setOf("TH12_N1"), "heat"))
        assertNotNull(result.legacyRetrieval)
        assertTrue(result.evidence.isEmpty())
        assertTrue(result.legacyRetrieval!!.recordIds.isEmpty())
    }

    @Test
    fun missingOptionalSourceLocationStaysAbsentAndDistinctSourceIdentityIsRetained() {
        val first = card("R1", "TH12_N1", "Thermodynamics", "Heat work internal energy")
        val corpus = RagCorpus(mapOf("TH12_N1" to first), mapOf("TH12_N1" to listOf(question("R2", "TH12_N1"))))
        val result = LegacyCorpusRetriever(corpus).retrieve(RetrievalRequest(setOf("TH12_N1"), "heat work"))
        assertEquals(listOf("R1", "R2"), result.evidence.map { it.evidenceId })
        assertEquals(listOf("R1", "R2"), result.evidence.map { it.sourceId })
        assertTrue(result.evidence.all { it.sectionTitle == null })
    }

    @Test
    fun adapterExceptionsAreNotConvertedIntoEmptyEvidence() {
        val failure = IllegalStateException("retrieval failure")
        val failing = LegacyCorpusRetriever(corpus()) { throw failure }
        val thrown = runCatching {
            failing.retrieve(RetrievalRequest(emptySet(), "query"))
        }.exceptionOrNull()
        assertSame(failure, thrown)
    }

    @Test
    fun variedScopesLimitsAndPreferredNodesAreForwardedWithoutTransformation() {
        val corpus = corpus()
        val requests = listOf(
            RetrievalRequest(linkedSetOf("MAG12_N1", "TH12_N1"), "heat", limit = 1, preferredNodeId = "MAG12_N1"),
            RetrievalRequest(setOf("TH12_N1"), "unrelated query", limit = 0, preferredNodeId = "MAG12_N1"),
            RetrievalRequest(setOf("UNKNOWN", "TH12_N1"), "", limit = 3, preferredNodeId = null)
        )
        requests.forEach { request ->
            var received: RetrievalRequest? = null
            val adapter = LegacyCorpusRetriever(corpus) { forwarded ->
                received = forwarded
                corpus.retrieve(
                    forwarded.nodeIds,
                    forwarded.query,
                    forwarded.limit,
                    forwarded.preferredNodeId
                )
            }
            val direct = corpus.retrieve(request.nodeIds, request.query, request.limit, request.preferredNodeId)
            val result = adapter.retrieve(request)
            val legacy = requireNotNull(result.legacyRetrieval)

            assertEquals(request, received)
            assertEquals(direct.recordIds, legacy.recordIds)
            assertEquals(direct.recordScores, legacy.recordScores)
            assertEquals(direct.ruleCards, legacy.ruleCards)
            assertEquals(direct.questions, legacy.questions)
            assertEquals(direct.recordIds, result.evidence.map { it.evidenceId })
            assertEquals(direct.recordIds.map { direct.recordScores[it] }, result.evidence.map { it.retrievalScore })
        }
    }

    private fun corpus() = RagCorpus(
        ruleCardsByNode = mapOf(
            "TH12_N1" to card("RC_TH12_N1_01", "TH12_N1", "Nguyên lí I nhiệt động lực học", "ΔU = A + Q"),
            "MAG12_N1" to card("RC_MAG12_N1_01", "MAG12_N1", "Từ thông", "Φ = BS cos α")
        ),
        questionsByNode = mapOf("TH12_N1" to listOf(question("Q_TH12_N1_01", "TH12_N1")))
    )

    private fun card(id: String, nodeId: String, title: String, summary: String) = RagRuleCard(
        id = id, nodeId = nodeId, chapter = if (nodeId.startsWith("TH")) "THERM" else "MAG",
        title = title, summaryGdpt2018 = summary, formulasAndUnits = emptyList(),
        validityConditions = emptyList(), commonTraps = emptyList(), sourceLocation = null
    )

    private fun question(id: String, nodeId: String) = RagQuestion(
        id = id, nodeId = nodeId, chapter = if (nodeId.startsWith("TH")) "THERM" else "MAG",
        difficulty = "basic", stem = "Heat and work", keySteps = listOf("Use the first law"),
        sourceLocation = null
    )
}
