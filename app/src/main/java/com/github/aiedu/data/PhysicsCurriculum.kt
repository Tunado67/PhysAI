package com.github.aiedu.data

import com.github.aiedu.data.engine.KgDocument
import com.github.aiedu.data.engine.RagCorpus

data class ChapterMeta(
    val id: String,
    val title: String,
    val subtitle: String
)

data class PhysicsNodeSpec(
    val id: String,
    val chapter: String,
    val title: String,
    val level: String,
    val prerequisites: List<String>,
    val formulas: List<String>,
    val validityConditions: List<String>,
    val sampleQuestionId: String,
    val sampleQuestionStem: String,
    val t1Orientation: String,
    val t4Generalize: String,
    val keyConcept: String = "",
    val formulaMetadata: List<String> = emptyList(),
    val commonTraps: List<String> = emptyList(),
    val exampleSteps: List<String> = emptyList(),
    val misconceptions: List<String> = emptyList(),
    val knowledgeUnits: List<String> = emptyList()
)

object PhysicsCurriculum {
    const val P_INIT = 0.35
    const val MASTERY_THRESHOLD = 0.75
    const val MAX_HINTS = 3

    val chapters = listOf(
        ChapterMeta("THERM", "Chương 1 • Vật lí nhiệt", "Nội năng, Nguyên lí I, Chuyển thể & Nhiệt dung riêng"),
        ChapterMeta("GAS", "Chương 2 • Khí lí tưởng", "Đẳng quá trình, Phương trình trạng thái & Áp suất phân tử"),
        ChapterMeta("MAG", "Chương 3 • Từ trường", "Cảm ứng từ, Lực từ, Từ thông & Điện xoay chiều"),
        ChapterMeta("NUC", "Chương 4 • Vật lí hạt nhân", "Độ hụt khối, Năng lượng liên kết, Phóng xạ & Phản ứng hạt nhân")
    )

    @Volatile
    var nodes: List<PhysicsNodeSpec> = emptyList()
        private set

    @Volatile
    private var nodeMap: Map<String, PhysicsNodeSpec> = emptyMap()

    fun hydrateFromAssets(kg: KgDocument, rag: RagCorpus) {
        val loaded = kg.nodes.map { kgNode ->
            val ruleCard = rag.ruleCardFor(kgNode.id)
            val question = rag.questionsFor(kgNode.id).firstOrNull()
            PhysicsNodeSpec(
                id = kgNode.id,
                chapter = kgNode.chapter,
                title = kgNode.title,
                level = kgNode.level,
                prerequisites = kgNode.prerequisites,
                formulas = ruleCard?.formulasAndUnits?.takeIf { it.isNotEmpty() }
                    ?: kgNode.coreConceptsAndConditions.take(2),
                validityConditions = ruleCard?.validityConditions?.takeIf { it.isNotEmpty() }
                    ?: kgNode.coreConceptsAndConditions.drop(2).take(2),
                sampleQuestionId = question?.id ?: "Q_${kgNode.id}",
                sampleQuestionStem = question?.stem
                    ?: "Hãy nêu các đại lượng đã biết, đại lượng cần tìm và điều kiện áp dụng cho chủ đề ${kgNode.title}.",
                t1Orientation = kgNode.socraticPrompts?.t1Orientation
                    ?: "Đại lượng nào đã biết, đại lượng nào cần tìm, và điều kiện nào giúp em chọn mô hình phù hợp?",
                t4Generalize = kgNode.socraticPrompts?.t4Generalize
                    ?: "Em hãy tự phát biểu quy tắc và điều kiện áp dụng cho tình huống mới.",
                keyConcept = ruleCard?.summaryGdpt2018
                    ?: kgNode.coreConceptsAndConditions.firstOrNull().orEmpty(),
                formulaMetadata = ruleCard?.formulasAndUnits.orEmpty(),
                commonTraps = ruleCard?.commonTraps.orEmpty(),
                exampleSteps = question?.keySteps.orEmpty(),
                misconceptions = kgNode.misconceptions.map { misconception ->
                    listOf(misconception.symptom, misconception.socraticHintT2)
                        .filter { it.isNotBlank() }
                        .joinToString(" — ")
                },
                knowledgeUnits = kgNode.coreConceptsAndConditions
            )
        }
        nodes = loaded
        nodeMap = loaded.associateBy { it.id }
    }

    fun getNode(nodeId: String): PhysicsNodeSpec {
        return nodeMap[nodeId] ?: nodes.firstOrNull() ?: PhysicsNodeSpec(
            id = nodeId,
            chapter = "THERM",
            title = nodeId,
            level = "foundation",
            prerequisites = emptyList(),
            formulas = emptyList(),
            validityConditions = emptyList(),
            sampleQuestionId = "Q_$nodeId",
            sampleQuestionStem = "Hãy phân tích dữ kiện và điều kiện vật lí của bài toán.",
            t1Orientation = "Đại lượng nào đã biết và đại lượng nào cần tìm?",
            t4Generalize = "Em hãy tự phát biểu quy tắc và điều kiện áp dụng.",
            keyConcept = ""
        )
    }

    fun nodesInChapter(chapterId: String): List<PhysicsNodeSpec> =
        nodes.filter { it.chapter == chapterId }
}
