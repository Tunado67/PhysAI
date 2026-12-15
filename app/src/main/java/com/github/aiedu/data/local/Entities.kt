package com.github.aiedu.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index
import androidx.room.ForeignKey
import com.github.aiedu.data.ChatMessage
import com.github.aiedu.data.ErrorEntry
import com.github.aiedu.data.Mastery
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.data.RagFormulaReference
import com.github.aiedu.data.SavedFormula
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

@Entity(tableName = "mastery")
data class MasteryEntity(
    @PrimaryKey val nodeId: String,
    val probability: Double,
    val attempts: Int,
    val hintsUsed: Int = 0,
    val updatedAt: Long,
    val correctCount: Int = 0,
    val title: String = "",
    val chapter: String = "",
    val level: String = "core",
    val threshold: Double = PhysicsCurriculum.MASTERY_THRESHOLD
)

@Entity(tableName = "errors")
data class ErrorEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val nodeId: String,
    val classification: String,
    val errorCode: String?,
    val message: String,
    val rootCauseNodeId: String? = null,
    val resolved: Boolean = false,
    val createdAt: Long
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val nodeId: String,
    val role: String,
    val content: String,
    val createdAt: Long,
    val tier: String? = null,
    val targetNodeId: String? = null,
    val rootCauseNodeId: String? = null,
    val hintCount: Int = 0,
    val hintCap: Int = PhysicsCurriculum.MAX_HINTS,
    val spoilerSafe: Boolean = true,
    val errorCode: String? = null,
    val errorCategory: String? = null,
    val attachmentUri: String? = null,
    val sourceMode: String? = null,
    val ragFormulaRefsJson: String? = null
)

@Entity(
    tableName = "saved_formulas",
    primaryKeys = ["canonicalKey"],
    indices = [Index("nodeId")]
)
data class SavedFormulaEntity(
    val canonicalKey: String,
    val formula: String,
    val nodeId: String,
    val sourceId: String,
    val savedAt: Long,
    val turnMessageId: Long = 0
)

@Entity(tableName = "imported_documents", indices = [Index(value = ["contentHash"], unique = true)])
data class ImportedDocumentEntity(
    @PrimaryKey val documentId: String,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val fileSize: Long,
    val contentHash: String,
    val status: String,
    val title: String? = null,
    val metadataJson: String = "{}",
    val extractedText: String = "",
    val failureReason: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "knowledge_chunks",
    foreignKeys = [ForeignKey(
        entity = ImportedDocumentEntity::class,
        parentColumns = ["documentId"],
        childColumns = ["documentId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("documentId"), Index(value = ["contentHash"], unique = true), Index("chapter"), Index("contentType")]
)
data class KnowledgeChunkEntity(
    @PrimaryKey val chunkId: String,
    val documentId: String,
    val schemaVersion: Int = 1,
    val title: String,
    val chapter: String?,
    val section: String?,
    val content: String,
    val contentType: String,
    val sourceType: String,
    val sourceName: String,
    val pageNumber: Int?,
    val sourceLocation: String?,
    val conceptIdsJson: String = "[]",
    val keywordsJson: String = "[]",
    val relatedConceptsJson: String = "[]",
    val formulasJson: String = "[]",
    val conditionsJson: String = "[]",
    val unitsJson: String = "[]",
    val language: String = "vi",
    val contentHash: String
)

@androidx.room.Entity(tableName = "knowledge_chunks_fts")
@androidx.room.Fts4(contentEntity = KnowledgeChunkEntity::class)
data class KnowledgeChunkFtsEntity(
    val content: String,
    val title: String,
    val section: String
)

fun MasteryEntity.toDomain(): Mastery {
    val spec = PhysicsCurriculum.nodes.firstOrNull { it.id == nodeId }
    return Mastery(
        nodeId = nodeId,
        title = title.ifBlank { spec?.title ?: nodeId },
        chapter = chapter.ifBlank { spec?.chapter ?: "THERM" },
        level = level.ifBlank { spec?.level ?: "core" },
        probability = probability,
        threshold = threshold,
        attempts = attempts,
        correctCount = correctCount,
        hintsUsed = hintsUsed,
        updatedAt = updatedAt
    )
}

fun ErrorEntity.toDomain() = ErrorEntry(
    id = id,
    nodeId = nodeId,
    classification = classification,
    errorCode = errorCode,
    message = message,
    rootCauseNodeId = rootCauseNodeId,
    resolved = resolved,
    createdAt = createdAt
)

fun ChatMessageEntity.toDomain() = ChatMessage(
    id = id,
    sessionId = sessionId,
    nodeId = nodeId,
    role = role,
    content = content,
    tier = tier,
    targetNodeId = targetNodeId,
    rootCauseNodeId = rootCauseNodeId,
    hintCount = hintCount,
    hintCap = hintCap,
    spoilerSafe = spoilerSafe,
    errorCode = errorCode,
    errorCategory = errorCategory,
    attachmentUri = attachmentUri,
    sourceMode = sourceMode,
    ragFormulaRefs = ragFormulaRefsJson?.let {
        Gson().fromJson<List<RagFormulaReference>>(
            it,
            object : TypeToken<List<RagFormulaReference>>() {}.type
        )
    }.orEmpty(),
    createdAt = createdAt
)

fun SavedFormulaEntity.toDomain() = SavedFormula(
    formula = formula,
    nodeId = nodeId,
    sourceId = sourceId,
    savedAt = savedAt,
    turnMessageId = turnMessageId
)
