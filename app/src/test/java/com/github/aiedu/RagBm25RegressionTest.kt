package com.github.aiedu

import com.github.aiedu.data.engine.RagCorpus
import com.github.aiedu.data.engine.RagRuleCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RagBm25RegressionTest {
    @Test
    fun lexicalRankingPrefersRelevantRecordAcrossAllowedNodes() {
        val corpus = RagCorpus(
            ruleCardsByNode = mapOf(
                "TH12_N1" to card("RC_TH12_N1", "Nguyên lí I nhiệt động lực học", "ΔU = A + Q; A là công hệ nhận."),
                "MAG12_N1" to card("RC_MAG12_N1", "Từ thông", "Φ = BS cos α trong từ trường."),
                "GAS12_N1" to card("RC_GAS12_N1", "Đẳng quá trình", "Đẳng nhiệt pV không đổi; đẳng áp V/T không đổi.")
            ),
            questionsByNode = emptyMap()
        )

        val result = corpus.retrieve(
            nodeIds = setOf("TH12_N1", "MAG12_N1", "GAS12_N1"),
            query = "Viết biểu thức nguyên lí I nhiệt động lực học",
            limit = 2
        )

        assertEquals("TH12_N1", result.ruleCards.first().nodeId)
        assertTrue(result.recordIds.contains("RC_TH12_N1"))
    }

    @Test
    fun promptEvidenceCarriesTraceableIdAndSourceType() {
        val card = card("RC_GAS12_N1", "Các đẳng quá trình", "Đẳng nhiệt: pV = hằng số.")
        val retrieval = RagCorpus(mapOf(card.nodeId to card), emptyMap())
            .retrieve(setOf(card.nodeId), "đẳng nhiệt", limit = 1)

        val context = retrieval.toPromptContext()
        assertTrue(context.contains("RC_GAS12_N1"))
        assertTrue(context.contains("curriculum_aligned_summary"))
        assertTrue(context.contains("pV = hằng số"))
    }

    @Test
    fun emptyLexicalMatchDoesNotSilentlyPromoteTheFirstCorpusPassage() {
        val card = card("RC_GAS12_N1", "Đẳng nhiệt", "Trong quá trình đẳng nhiệt, pV không đổi.")
        val retrieval = RagCorpus(mapOf(card.nodeId to card), emptyMap())
            .retrieve(setOf(card.nodeId), "acoustic impedance", limit = 1)

        assertTrue(retrieval.toPromptContext().isBlank())
    }

    private fun card(id: String, title: String, summary: String) = RagRuleCard(
        id = id,
        nodeId = id.substringAfter("RC_"),
        chapter = "THER",
        title = title,
        summaryGdpt2018 = summary,
        formulasAndUnits = emptyList(),
        validityConditions = emptyList(),
        commonTraps = emptyList()
    )
}
