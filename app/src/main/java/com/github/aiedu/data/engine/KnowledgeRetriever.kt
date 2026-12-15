package com.github.aiedu.data.engine

/** Scope passed to a knowledge source. Node order is retained for legacy tie behavior. */
data class RetrievalRequest(
    val nodeIds: Set<String>,
    val query: String,
    val limit: Int = 2,
    val preferredNodeId: String? = null
)

/** Normalized evidence boundary for future retrievers; absent provenance stays absent. */
data class KnowledgeEvidence(
    val evidenceId: String,
    val sourceId: String,
    val sourceName: String,
    val sourceType: String,
    val chapterId: String,
    val conceptIds: List<String>,
    val content: String,
    val pageStart: Int? = null,
    val pageEnd: Int? = null,
    val sectionTitle: String? = null,
    val sourceLocation: String? = null,
    val extractionMethod: String? = null,
    val verified: Boolean? = null,
    val confidence: Double? = null,
    val retrievalScore: Double? = null,
    val schemaVersion: Int
)

/** Keeps the legacy result intact for existing prompt/formula consumers. */
data class KnowledgeRetrievalResult(
    val evidence: List<KnowledgeEvidence>,
    val legacyRetrieval: RagRetrieval? = null
)

fun interface KnowledgeRetriever {
    fun retrieve(request: RetrievalRequest): KnowledgeRetrievalResult
}

/** Adapts the existing corpus implementation without copying or modifying BM25 logic. */
class LegacyCorpusRetriever(
    private val corpus: RagCorpus,
    private val legacyRetrieve: (RetrievalRequest) -> RagRetrieval = { request ->
        corpus.retrieve(
            nodeIds = request.nodeIds,
            query = request.query,
            limit = request.limit,
            preferredNodeId = request.preferredNodeId
        )
    }
) : KnowledgeRetriever {
    override fun retrieve(request: RetrievalRequest): KnowledgeRetrievalResult {
        val legacy = legacyRetrieve(request)
        val evidence = buildList {
            legacy.ruleCards.forEach { card ->
                add(
                    KnowledgeEvidence(
                        evidenceId = card.id,
                        sourceId = card.id,
                        sourceName = card.source,
                        sourceType = card.sourceType,
                        chapterId = card.chapter,
                        conceptIds = listOfNotNull(card.conceptId ?: card.nodeId),
                        content = buildList {
                            add(card.title)
                            add(card.summaryGdpt2018)
                            addAll(card.formulasAndUnits)
                            addAll(card.validityConditions)
                            addAll(card.commonTraps)
                        }.filter(String::isNotBlank).joinToString("\n"),
                        pageStart = null,
                        pageEnd = null,
                        sectionTitle = null,
                        sourceLocation = card.sourceLocation,
                        extractionMethod = "bundled_asset",
                        verified = null,
                        confidence = null,
                        retrievalScore = legacy.recordScores[card.id],
                        schemaVersion = card.schemaVersion
                    )
                )
            }
            legacy.questions.forEach { question ->
                add(
                    KnowledgeEvidence(
                        evidenceId = question.id,
                        sourceId = question.id,
                        sourceName = question.source,
                        sourceType = question.sourceType,
                        chapterId = question.chapter,
                        conceptIds = listOfNotNull(question.conceptId ?: question.nodeId),
                        content = (listOf(question.stem) + question.keySteps + question.formulas +
                            question.conditions + question.units).filter(String::isNotBlank).joinToString("\n"),
                        pageStart = null,
                        pageEnd = null,
                        sectionTitle = null,
                        sourceLocation = question.sourceLocation,
                        extractionMethod = "bundled_asset",
                        verified = null,
                        confidence = null,
                        retrievalScore = legacy.recordScores[question.id],
                        schemaVersion = question.schemaVersion
                    )
                )
            }
        }
        return KnowledgeRetrievalResult(evidence, legacy)
    }
}
