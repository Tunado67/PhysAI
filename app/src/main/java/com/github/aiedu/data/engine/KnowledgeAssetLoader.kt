package com.github.aiedu.data.engine

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import java.io.InputStream
import java.text.Normalizer

data class KgBktDefaults(
    @SerializedName("p_init") val pInit: Double = 0.35,
    @SerializedName("p_transit") val pTransit: Double = 0.20,
    @SerializedName("p_guess") val pGuess: Double = 0.20,
    @SerializedName("p_slip") val pSlip: Double = 0.15,
    @SerializedName("mastery_threshold") val masteryThreshold: Double = 0.75
)

data class KgMetadata(
    @SerializedName("subject") val subject: String = "Physics",
    @SerializedName("grade") val grade: Int = 12,
    @SerializedName("curriculum") val curriculum: String = "GDPT 2018",
    @SerializedName("version") val version: String = "1.1.0",
    @SerializedName("bkt_defaults") val bktDefaults: KgBktDefaults = KgBktDefaults()
)

data class KgMisconception(
    @SerializedName("code") val code: String = "",
    @SerializedName("category") val category: String = "CONCEPT_GAP",
    @SerializedName("symptom") val symptom: String = "",
    @SerializedName("keywords") val keywords: List<String> = emptyList(),
    @SerializedName("socratic_hint_t2") val socraticHintT2: String = "",
    @SerializedName("remedial_prompt") val remedialPrompt: String = ""
)

data class KgSocraticPrompts(
    @SerializedName("t1_orientation") val t1Orientation: String? = null,
    @SerializedName("t2_condition_counterexample") val t2ConditionCounterexample: String? = null,
    @SerializedName("t3_micro_step_remedial") val t3MicroStepRemedial: String? = null,
    @SerializedName("t4_generalize") val t4Generalize: String? = null
)

data class KgNode(
    @SerializedName("id") val id: String,
    @SerializedName("chapter") val chapter: String = "",
    @SerializedName("title") val title: String = "",
    @SerializedName("level") val level: String = "core",
    @SerializedName("prerequisites") val prerequisites: List<String> = emptyList(),
    @SerializedName("misconceptions") val misconceptions: List<KgMisconception> = emptyList(),
    @SerializedName("difficulty_weight") val difficultyWeight: Double = 1.0,
    @SerializedName("mastery_threshold") val masteryThreshold: Double? = null,
    @SerializedName("core_concepts_and_conditions") val coreConceptsAndConditions: List<String> = emptyList(),
    @SerializedName("socratic_prompts") val socraticPrompts: KgSocraticPrompts? = null,
    @SerializedName("remedial_prompt") val remedialPrompt: String? = null
)

data class KgDocument(
    @SerializedName("metadata") val metadata: KgMetadata = KgMetadata(),
    @SerializedName("nodes") val nodes: List<KgNode> = emptyList()
)

data class RagRuleCard(
    val id: String,
    val nodeId: String,
    val chapter: String,
    val title: String,
    val summaryGdpt2018: String,
    val formulasAndUnits: List<String>,
    val validityConditions: List<String>,
    val commonTraps: List<String>,
    val schemaVersion: Int = 1,
    val contentType: String = "textbook_knowledge",
    val source: String = "GDPT 2018-aligned curriculum corpus",
    val sourceType: String = "curriculum_aligned_summary",
    val sourceLocation: String? = null,
    val conceptId: String? = null,
    val keywords: List<String> = emptyList(),
    val relatedConcepts: List<String> = emptyList(),
    val prerequisites: List<String> = emptyList(),
    val misconceptionIds: List<String> = emptyList()
)

data class RagQuestion(
    val id: String,
    val nodeId: String,
    val chapter: String,
    val difficulty: String,
    val stem: String,
    val keySteps: List<String>,
    val schemaVersion: Int = 1,
    val contentType: String = "pedagogical_example",
    val source: String = "application example",
    val sourceType: String = "pedagogical_example",
    val sourceLocation: String? = null,
    val conceptId: String? = null,
    val keywords: List<String> = emptyList(),
    val relatedConcepts: List<String> = emptyList(),
    val prerequisites: List<String> = emptyList(),
    val formulas: List<String> = emptyList(),
    val conditions: List<String> = emptyList(),
    val units: List<String> = emptyList(),
    val misconceptionIds: List<String> = emptyList()
)

data class RagCorpus(
    val ruleCardsByNode: Map<String, RagRuleCard>,
    val questionsByNode: Map<String, List<RagQuestion>>
) {
    fun ruleCardFor(nodeId: String): RagRuleCard? = ruleCardsByNode[nodeId]
    fun questionsFor(nodeId: String): List<RagQuestion> = questionsByNode[nodeId].orEmpty()

    fun retrieve(
        nodeIds: Set<String>,
        query: String,
        limit: Int = 2,
        preferredNodeId: String? = null
    ): RagRetrieval {
        val terms = retrievalTerms(query)
        val cardsById = nodeIds.mapNotNull(ruleCardsByNode::get)
        val questionDocs = nodeIds.flatMap { questionsByNode[it].orEmpty() }
        val documents = cardsById.map { card ->
            card.id to (listOf(card.title, card.summaryGdpt2018) + card.formulasAndUnits +
                    card.validityConditions + card.commonTraps + card.keywords)
        } + questionDocs.map { question ->
            question.id to (listOf(question.stem) + question.keySteps + question.keywords +
                    question.formulas + question.conditions + question.units)
        }
        val documentFrequency = terms.associateWith { term ->
            documents.count { (_, fields) -> term in tokenize(fields.joinToString(" ")) }
        }
        val averageLength = documents.map { (_, fields) -> tokenize(fields.joinToString(" ")).size }
            .average().takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        fun score(fields: List<String>, aliases: List<String> = emptyList()): Double {
            val tokens = tokenize(fields.joinToString(" "))
            if (tokens.isEmpty() || terms.isEmpty()) return 0.0
            val frequencies = tokens.groupingBy { it }.eachCount()
            val normalizedQuery = tokenize(query).joinToString(" ")
            val matchedAliases = aliases.filter { alias ->
                val normalizedAlias = tokenize(alias).joinToString(" ")
                normalizedAlias.isNotBlank() && normalizedQuery.contains(normalizedAlias)
            }
            val expandedTerms = terms + matchedAliases.flatMap(::tokenize)
            val k1 = 1.2
            val b = 0.75
            return expandedTerms.distinct().sumOf { term ->
                val tf = frequencies[term] ?: 0
                if (tf == 0) 0.0 else {
                    val df = documentFrequency[term] ?: 0
                    val idf = kotlin.math.ln(1.0 + (documents.size - df + 0.5) / (df + 0.5))
                    idf * (tf * (k1 + 1.0)) /
                            (tf + k1 * (1.0 - b + b * tokens.size / averageLength))
                }
            }
        }
        val preferredChapter = preferredNodeId?.let(ruleCardsByNode::get)?.chapter
        val cards = nodeIds.mapNotNull(ruleCardsByNode::get)
            .sortedWith(
                compareByDescending<RagRuleCard> { card -> card.nodeId == preferredNodeId }
                    .thenByDescending { card -> card.chapter == preferredChapter }
                    .thenByDescending { card -> score(
                        listOf(card.title, card.summaryGdpt2018) + card.formulasAndUnits +
                            card.validityConditions + card.commonTraps + card.keywords,
                    card.keywords + card.relatedConcepts
                    ) }
            )
            .take(limit)
        val qs = nodeIds.flatMap { questionsByNode[it].orEmpty() }
            .sortedWith(
                compareByDescending<RagQuestion> { q -> q.nodeId == preferredNodeId }
                    .thenByDescending { q -> q.chapter == preferredChapter }
                    .thenByDescending { q -> score(
                        listOf(q.stem, q.difficulty) + q.keySteps + q.keywords + q.formulas +
                                q.conditions + q.units,
                        q.keywords + q.relatedConcepts
                    ) }
            )
            .take(limit)
        val selectedScores = buildMap {
            cards.forEach { card ->
                put(
                    card.id,
                    score(
                        listOf(card.title, card.summaryGdpt2018) + card.formulasAndUnits +
                                card.validityConditions + card.commonTraps + card.keywords,
                        card.keywords + card.relatedConcepts
                    )
                )
            }
            qs.forEach { question ->
                put(
                    question.id,
                    score(
                        listOf(question.stem, question.difficulty) + question.keySteps + question.keywords +
                                question.formulas + question.conditions + question.units,
                        question.keywords + question.relatedConcepts
                    )
                )
            }
        }
        return RagRetrieval(cards, qs, query, selectedScores)
    }

    private fun retrievalTerms(query: String): Set<String> {
        val termResolution = PhysicsTermResolver.resolve(query)
        return termResolution.normalizedQueryForRetrieval.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 2 }.toSet()
    }

    private fun tokenize(text: String): List<String> =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd')
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 2 }

}

data class RagRetrieval(
    val ruleCards: List<RagRuleCard>,
    val questions: List<RagQuestion>,
    private val query: String = "",
    val recordScores: Map<String, Double> = emptyMap()
) {
    val recordIds: List<String> get() = ruleCards.map { it.id } + questions.map { it.id }

    fun toPromptContext(maxChars: Int = 1800): String {
        data class Passage(
            val id: String,
            val metadata: String,
            val text: String,
            val aliases: List<String> = emptyList()
        )
        val passages = buildList {
            ruleCards.forEach { card ->
                val meta = "${card.sourceType}; ${card.chapter}; ${card.title}; " +
                        "concept_id=${card.conceptId ?: card.nodeId}; source=${card.source}" +
                        (card.sourceLocation?.let { "; source_location=$it" } ?: "")
                card.summaryGdpt2018.split(Regex("(?<=[.!?])\\s+"))
                    .plus(card.formulasAndUnits)
                    .plus(card.validityConditions)
                    .filter(String::isNotBlank)
                    .forEach { add(Passage(card.id, meta, it.trim(), card.keywords + card.relatedConcepts)) }
            }
            questions.forEach { question ->
                val meta = "${question.sourceType}; ${question.chapter}; ${question.difficulty}; " +
                        "concept_id=${question.conceptId ?: question.nodeId}; source=${question.source}" +
                        (question.sourceLocation?.let { "; source_location=$it" } ?: "")
                question.keySteps.filter(String::isNotBlank)
                    .forEach { add(Passage(question.id, meta, it.trim(), question.keywords + question.relatedConcepts)) }
            }
        }
        val normalizedQuery = PhysicsTermResolver.resolve(query).normalizedQueryForRetrieval
        val queryTerms = normalizeText(normalizedQuery).split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 2 }.toSet()
        val ranked = passages.map { passage ->
            val tokens = normalizeText(passage.text).split(Regex("[^\\p{L}\\p{N}]+"))
            val counts = tokens.groupingBy { it }.eachCount()
            val normalizedQueryText = normalizeText(normalizedQuery)
            val matchedAliases = passage.aliases.filter { alias ->
                val normalizedAlias = normalizeText(alias)
                normalizedAlias.isNotBlank() && normalizedQueryText.contains(normalizedAlias)
            }
            val expandedTerms = queryTerms + matchedAliases.flatMap { alias ->
                normalizeText(alias).split(Regex("[^\\p{L}\\p{N}]+"))
            }
            val lexicalScore = expandedTerms.distinct().sumOf { term ->
                val tf = counts[term] ?: 0
                if (tf == 0) 0.0 else tf.toDouble() / (tf + 1.2 * (0.25 + 0.75 * tokens.size / 40.0))
            }
            val normalizedPassage = normalizeText(passage.text)
            val linkedConceptCoverage = passage.aliases.count { alias ->
                val normalizedAlias = normalizeText(alias)
                normalizedAlias.length > 2 && normalizedPassage.contains(normalizedAlias)
            }
            val score = lexicalScore + linkedConceptCoverage
            passage to score
        }.filter { it.second > 0.0 }
            .sortedByDescending { it.second }
        val bestByRecord = ranked.groupBy { it.first.id }
            .mapValues { (_, matches) -> matches.first() }
        val chosenCards = ruleCards.mapNotNull { card ->
            bestByRecord[card.id]?.first
        }.take(2)
        val bestCardScore = chosenCards.maxOfOrNull { bestByRecord[it.id]?.second ?: 0.0 } ?: 0.0
        val chosenQuestion = if (chosenCards.size < 2) {
            questions.mapNotNull { question -> bestByRecord[question.id] }
                .maxByOrNull { it.second }
                ?.takeIf { it.second > 0.0 && it.second >= bestCardScore * 0.8 }
                ?.first
        } else null
        val chosen = chosenCards + listOfNotNull(chosenQuestion)
        val lines = chosen.map { passage ->
            "[${passage.id}; ${passage.metadata}] ${passage.text}"
        }
        return buildList {
            var usedChars = 0
            for (line in lines) {
                val additionalChars = line.length + if (isEmpty()) 0 else 1
                if (usedChars + additionalChars > maxChars) break
                add(line)
                usedChars += additionalChars
            }
        }.joinToString("\n")
    }

        private fun normalizeText(value: String): String =
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd')
}

object KnowledgeAssetLoader {
    private val gson = Gson()

    fun loadFromAssets(context: Context): Pair<KgDocument, RagCorpus> {
        val kgText = context.assets.open("knowledge_graph_vatli12.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val ragText = context.assets.open("rag_corpus_vatli12.jsonl")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val kg = parseKg(kgText)
        val rag = parseRag(ragText)
        validateCorpusReferences(kg, rag)
        return kg to rag
    }

    fun loadFromStreams(kgStream: InputStream, ragStream: InputStream): Pair<KgDocument, RagCorpus> {
        val kgText = kgStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val ragText = ragStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val kg = parseKg(kgText)
        val rag = parseRag(ragText)
        validateCorpusReferences(kg, rag)
        return kg to rag
    }

    fun parseKg(rawText: String): KgDocument {
        var cleaned = rawText.trim()
        if (cleaned.startsWith("```")) {
            val lines = cleaned.lines()
            require(lines.size >= 3 && lines.last().trim().startsWith("```")) {
                "Unclosed JSON fence in knowledge_graph_vatli12.json"
            }
            cleaned = lines.subList(1, lines.size - 1).joinToString("\n").trim()
        }
        val document = gson.fromJson(cleaned, KgDocument::class.java)
        validateKnowledgeGraph(document)
        return document
    }

    fun parseRag(rawJsonl: String): RagCorpus {
        val ruleCards = mutableMapOf<String, RagRuleCard>()
        val questions = mutableMapOf<String, MutableList<RagQuestion>>()
        val recordIds = mutableSetOf<String>()

        rawJsonl.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val obj = gson.fromJson(line, JsonObject::class.java)
                    ?: throw IllegalArgumentException("RAG corpus line ${recordIds.size + 1} is empty")
                val type = obj.get("type")?.asString
                    ?: throw IllegalArgumentException("RAG corpus record has no type")
                val nodeId = obj.get("node_id")?.asString?.takeIf(String::isNotBlank)
                    ?: throw IllegalArgumentException("RAG corpus record has no node_id")
                val id = obj.get("id")?.asString?.takeIf(String::isNotBlank)
                    ?: throw IllegalArgumentException("RAG corpus record has no stable id")
                require(recordIds.add(id)) { "Duplicate RAG record id: $id" }
                val schemaVersion = obj.intOr("schema_version", 1)
                require(schemaVersion in 1..2) { "Unsupported RAG schema_version $schemaVersion for $id" }
                when (type) {
                    "rule_card" -> {
                        require(nodeId !in ruleCards) { "Duplicate rule_card for node $nodeId" }
                        ruleCards[nodeId] = RagRuleCard(
                            id = id,
                            nodeId = nodeId,
                            chapter = obj.get("chapter")?.asString.orEmpty(),
                            title = obj.get("title")?.asString.orEmpty(),
                            summaryGdpt2018 = obj.get("summary_gdpt2018")?.asString.orEmpty(),
                            formulasAndUnits = obj.stringList("formulas_and_units"),
                            validityConditions = obj.stringList("validity_conditions"),
                            commonTraps = obj.stringList("common_traps"),
                            schemaVersion = schemaVersion,
                            contentType = obj.stringOr("content_type", "textbook_knowledge"),
                            source = obj.stringOr("source", "GDPT 2018-aligned curriculum corpus"),
                            sourceType = obj.stringOr("source_type", "curriculum_aligned_summary"),
                            sourceLocation = obj.stringOrNull("source_location"),
                            conceptId = obj.stringOrNull("concept_id"),
                            keywords = obj.stringList("keywords"),
                            relatedConcepts = obj.stringList("related_concepts"),
                            prerequisites = obj.stringList("prerequisites"),
                            misconceptionIds = obj.stringList("misconception_ids")
                        )
                    }

                    "question" -> {
                        val list = questions.getOrPut(nodeId) { mutableListOf() }
                        list += RagQuestion(
                            id = id,
                            nodeId = nodeId,
                            chapter = obj.get("chapter")?.asString.orEmpty(),
                            difficulty = obj.get("difficulty")?.asString.orEmpty(),
                            stem = obj.get("stem")?.asString.orEmpty(),
                            keySteps = obj.stringList("key_steps"),
                            schemaVersion = schemaVersion,
                            contentType = obj.stringOr("content_type", "pedagogical_example"),
                            source = obj.stringOr("source", "application example"),
                            sourceType = obj.stringOr("source_type", "pedagogical_example"),
                            sourceLocation = obj.stringOrNull("source_location"),
                            conceptId = obj.stringOrNull("concept_id"),
                            keywords = obj.stringList("keywords"),
                            relatedConcepts = obj.stringList("related_concepts"),
                            prerequisites = obj.stringList("prerequisites"),
                            formulas = obj.stringList("formulas"),
                            conditions = obj.stringList("conditions"),
                            units = obj.stringList("units"),
                            misconceptionIds = obj.stringList("misconception_ids")
                        )
                    }

                    else -> throw IllegalArgumentException("Unsupported RAG record type '$type' for $id")
                }
            }

        return RagCorpus(ruleCards, questions)
    }

    private fun validateKnowledgeGraph(document: KgDocument) {
        require(document.nodes.isNotEmpty()) { "Knowledge Graph must contain nodes" }
        require(document.metadata.bktDefaults.list().all { it in 0.0..1.0 }) {
            "BKT transition, guess, slip, and threshold values must be between 0 and 1"
        }
        val byId = document.nodes.associateBy { it.id }
        require(byId.size == document.nodes.size) { "Knowledge Graph contains duplicate node IDs" }
        require(document.nodes.all { it.id.isNotBlank() && it.chapter.isNotBlank() }) {
            "Knowledge Graph nodes require stable IDs and chapter codes"
        }
        val missing = document.nodes.flatMap { node ->
            node.prerequisites.filter { it !in byId }.map { prerequisite -> node.id to prerequisite }
        }
        require(missing.isEmpty()) { "Knowledge Graph has missing prerequisite references: $missing" }
        val visitState = mutableMapOf<String, Int>()
        fun visit(nodeId: String, path: List<String>) {
            when (visitState[nodeId]) {
                1 -> throw IllegalArgumentException("Knowledge Graph prerequisite cycle: ${path + nodeId}")
                2 -> return
            }
            visitState[nodeId] = 1
            byId.getValue(nodeId).prerequisites.forEach { visit(it, path + nodeId) }
            visitState[nodeId] = 2
        }
        byId.keys.forEach { visit(it, emptyList()) }
    }

    private fun validateCorpusReferences(document: KgDocument, corpus: RagCorpus) {
        val nodes = document.nodes.associateBy { it.id }
        val records = corpus.ruleCardsByNode.values.map { Triple(it.id, it.nodeId, it.chapter) } +
                corpus.questionsByNode.values.flatten().map { Triple(it.id, it.nodeId, it.chapter) }
        records.forEach { (recordId, nodeId, chapter) ->
            val node = nodes[nodeId]
                ?: throw IllegalArgumentException("RAG record $recordId references missing node $nodeId")
            val compatibleChapter = chapter == node.chapter ||
                    (chapter == "THERM" && node.chapter == "THER")
            require(compatibleChapter) {
                "RAG record $recordId chapter $chapter does not match node ${node.id} chapter ${node.chapter}"
            }
        }
    }

    private fun KgBktDefaults.list(): List<Double> =
        listOf(pInit, pTransit, pGuess, pSlip, masteryThreshold)

    private fun JsonObject.stringList(key: String): List<String> {
        val arr = getAsJsonArray(key) ?: return emptyList()
        return arr.mapNotNull { el -> runCatching { el.asString }.getOrNull() }
    }

    private fun JsonObject.stringOr(key: String, default: String): String =
        get(key)?.takeUnless { it.isJsonNull }?.asString ?: default

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeUnless { it.isJsonNull }?.asString

    private fun JsonObject.intOr(key: String, default: Int): Int =
        runCatching { get(key)?.asInt ?: default }.getOrDefault(default)
}
