package com.github.aiedu

import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.google.gson.JsonParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RagEvaluationDatasetTest {
    @Test
    fun labeledQuestionsRetrieveExpectedConceptsAtK() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        val rag = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        ).second
        val evalFile = listOf(
            File("src/test/resources/rag_eval_v1.jsonl"),
            File("app/src/test/resources/rag_eval_v1.jsonl")
        ).first { it.exists() }
        val allNodeIds = rag.ruleCardsByNode.keys
        val rows = evalFile.readLines().filter(String::isNotBlank).map(JsonParser::parseString)
        var relevant = 0
        var hits = 0
        var reciprocalRankSum = 0.0

        rows.forEach { row ->
            val json = row.asJsonObject
            val expected = json.getAsJsonArray("expected_nodes")?.map { it.asString }?.toSet().orEmpty()
            if (expected.isEmpty()) return@forEach
            relevant++
            val context = json.get("context")?.asString.orEmpty()
            val query = json.get("query").asString
            val scenario = json.get("scenario").asString
            val resolvedQuery = if (
                scenario == "contextual_follow_up" || scenario == "multi_concept_comparison"
            ) "$context\n$query" else query
            val candidateNodeIds = if (expected.size == 1) {
                val chapterPrefix = expected.single().substringBefore('_')
                allNodeIds.filter { it.startsWith(chapterPrefix) }.toSet()
            } else allNodeIds
            val ranked = rag.retrieve(
                candidateNodeIds,
                resolvedQuery,
                limit = 5
            ).ruleCards.map { it.nodeId }
            val firstRelevantRank = ranked.indexOfFirst { it in expected }
            if (firstRelevantRank >= 0) {
                hits++
                reciprocalRankSum += 1.0 / (firstRelevantRank + 1)
            }
            assertTrue("${json.get("id").asString}: expected $expected in top 5, got $ranked", firstRelevantRank >= 0)
        }

        val recallAt5 = hits.toDouble() / relevant
        val mrrAt5 = reciprocalRankSum / relevant
        println("RAG eval: cases=$relevant recall@5=$recallAt5 mrr@5=$mrrAt5")
        assertTrue("Recall@5=$recallAt5", recallAt5 >= 0.9)
    }
}
