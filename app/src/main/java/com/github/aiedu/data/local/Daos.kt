package com.github.aiedu.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.github.aiedu.data.FormulaMatcher
import kotlinx.coroutines.flow.Flow

@Dao
interface MasteryDao {
    @Query("SELECT * FROM mastery ORDER BY nodeId ASC")
    fun observeAll(): Flow<List<MasteryEntity>>

    @Query("SELECT * FROM mastery")
    suspend fun getAllOnce(): List<MasteryEntity>

    @Query("SELECT * FROM mastery WHERE nodeId = :nodeId")
    suspend fun find(nodeId: String): MasteryEntity?

    @Upsert
    suspend fun upsert(value: MasteryEntity)

    @Upsert
    suspend fun upsertAll(values: List<MasteryEntity>)
}

@Dao
interface ErrorDao {
    @Query("SELECT * FROM errors ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ErrorEntity>>

    @Insert
    suspend fun insert(value: ErrorEntity)

    @Query("UPDATE errors SET resolved = :resolved WHERE id = :id")
    suspend fun setResolved(id: Long, resolved: Boolean)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY createdAt ASC, id ASC")
    fun observeAll(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    fun observeSession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    suspend fun getSessionOnce(sessionId: String): List<ChatMessageEntity>

    @Insert
    suspend fun insert(value: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET nodeId = :nodeId, ragFormulaRefsJson = :ragFormulaRefsJson WHERE id = :id")
    suspend fun updateNodeAndFormulaRefs(id: Long, nodeId: String, ragFormulaRefsJson: String?)
}

@Dao
interface SavedFormulaDao {
    @Query("SELECT * FROM saved_formulas ORDER BY nodeId ASC, savedAt DESC")
    fun observeAll(): Flow<List<SavedFormulaEntity>>

    @Query("SELECT * FROM saved_formulas WHERE turnMessageId = :turnMessageId")
    suspend fun findForMessage(turnMessageId: Long): List<SavedFormulaEntity>

    @Upsert
    suspend fun upsert(value: SavedFormulaEntity)

    @Transaction
    suspend fun upsertIdempotent(value: SavedFormulaEntity) {
        val canonicalKey = value.canonicalKey.ifBlank {
            FormulaMatcher.canonicalFormulaKey(value.formula)
        }
        upsert(value.copy(canonicalKey = canonicalKey))
    }

    @Transaction
    suspend fun upsertIfMissingForMessage(value: SavedFormulaEntity) {
        upsertIdempotent(value)
    }

    @Query("DELETE FROM saved_formulas WHERE canonicalKey = :canonicalKey")
    suspend fun deleteByCanonicalKey(canonicalKey: String)

    @Query("DELETE FROM saved_formulas WHERE nodeId = :nodeId AND sourceId = :sourceId AND formula = :formula")
    suspend fun delete(nodeId: String, sourceId: String, formula: String)
}

@Dao
interface ImportedKnowledgeDao {
    @Query("SELECT * FROM imported_documents ORDER BY updatedAt DESC")
    fun observeDocuments(): Flow<List<ImportedDocumentEntity>>

    @Query("SELECT * FROM imported_documents WHERE documentId = :id")
    suspend fun document(id: String): ImportedDocumentEntity?

    @Query("SELECT * FROM imported_documents WHERE contentHash = :hash LIMIT 1")
    suspend fun documentByHash(hash: String): ImportedDocumentEntity?

    @Upsert
    suspend fun upsertDocument(document: ImportedDocumentEntity)

    @Upsert
    suspend fun upsertChunks(chunks: List<KnowledgeChunkEntity>)

    @Query("DELETE FROM knowledge_chunks WHERE documentId = :id")
    suspend fun clearChunks(id: String)

    @Query("DELETE FROM imported_documents WHERE documentId = :id")
    suspend fun deleteDocument(id: String)

    @Query("SELECT * FROM knowledge_chunks_fts WHERE knowledge_chunks_fts MATCH :query LIMIT :limit")
    suspend fun searchFts(query: String, limit: Int): List<KnowledgeChunkFtsEntity>

    @Query("SELECT knowledge_chunks.* FROM knowledge_chunks JOIN knowledge_chunks_fts ON knowledge_chunks.rowid = knowledge_chunks_fts.rowid WHERE knowledge_chunks_fts MATCH :query LIMIT :limit")
    suspend fun searchChunks(query: String, limit: Int): List<KnowledgeChunkEntity>

    @Query("SELECT * FROM knowledge_chunks WHERE documentId = :id ORDER BY pageNumber, chunkId")
    suspend fun chunksForDocument(id: String): List<KnowledgeChunkEntity>
}

@Database(
    entities = [MasteryEntity::class, ErrorEntity::class, ChatMessageEntity::class, SavedFormulaEntity::class,
        ImportedDocumentEntity::class, KnowledgeChunkEntity::class, KnowledgeChunkFtsEntity::class],
    version = 7,
    exportSchema = false
)
abstract class AIEduDatabase : RoomDatabase() {
    abstract fun masteryDao(): MasteryDao
    abstract fun errorDao(): ErrorDao
    abstract fun chatDao(): ChatDao
    abstract fun savedFormulaDao(): SavedFormulaDao
    abstract fun importedKnowledgeDao(): ImportedKnowledgeDao
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS imported_documents (documentId TEXT NOT NULL PRIMARY KEY, uri TEXT NOT NULL, displayName TEXT NOT NULL, mimeType TEXT NOT NULL, fileSize INTEGER NOT NULL, contentHash TEXT NOT NULL, status TEXT NOT NULL, title TEXT, metadataJson TEXT NOT NULL, extractedText TEXT NOT NULL, failureReason TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_imported_documents_contentHash ON imported_documents(contentHash)")
        db.execSQL("CREATE TABLE IF NOT EXISTS knowledge_chunks (chunkId TEXT NOT NULL PRIMARY KEY, documentId TEXT NOT NULL, schemaVersion INTEGER NOT NULL, title TEXT NOT NULL, chapter TEXT, section TEXT, content TEXT NOT NULL, contentType TEXT NOT NULL, sourceType TEXT NOT NULL, sourceName TEXT NOT NULL, pageNumber INTEGER, sourceLocation TEXT, conceptIdsJson TEXT NOT NULL, keywordsJson TEXT NOT NULL, relatedConceptsJson TEXT NOT NULL, formulasJson TEXT NOT NULL, conditionsJson TEXT NOT NULL, unitsJson TEXT NOT NULL, language TEXT NOT NULL, contentHash TEXT NOT NULL, FOREIGN KEY(documentId) REFERENCES imported_documents(documentId) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_knowledge_chunks_documentId ON knowledge_chunks(documentId)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_knowledge_chunks_contentHash ON knowledge_chunks(contentHash)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_knowledge_chunks_chapter ON knowledge_chunks(chapter)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_knowledge_chunks_contentType ON knowledge_chunks(contentType)")
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `knowledge_chunks_fts` USING FTS4(`content` TEXT NOT NULL, `title` TEXT NOT NULL, `section` TEXT NOT NULL, content=`knowledge_chunks`)")
        db.execSQL("INSERT INTO knowledge_chunks_fts(knowledge_chunks_fts) VALUES('rebuild')")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS knowledge_chunks_ai AFTER INSERT ON knowledge_chunks BEGIN INSERT INTO knowledge_chunks_fts(docid, content, title, section) VALUES (new.rowid, new.content, new.title, new.section); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS knowledge_chunks_ad AFTER DELETE ON knowledge_chunks BEGIN INSERT INTO knowledge_chunks_fts(knowledge_chunks_fts, docid, content, title, section) VALUES('delete', old.rowid, old.content, old.title, old.section); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS knowledge_chunks_au AFTER UPDATE ON knowledge_chunks BEGIN INSERT INTO knowledge_chunks_fts(knowledge_chunks_fts, docid, content, title, section) VALUES('delete', old.rowid, old.content, old.title, old.section); INSERT INTO knowledge_chunks_fts(docid, content, title, section) VALUES (new.rowid, new.content, new.title, new.section); END")
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE mastery ADD COLUMN hintsUsed INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE errors ADD COLUMN rootCauseNodeId TEXT")
        db.execSQL("ALTER TABLE errors ADD COLUMN resolved INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sessionId TEXT NOT NULL, nodeId TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE mastery ADD COLUMN correctCount INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE mastery ADD COLUMN title TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE mastery ADD COLUMN chapter TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE mastery ADD COLUMN level TEXT NOT NULL DEFAULT 'core'")
        db.execSQL("ALTER TABLE mastery ADD COLUMN threshold REAL NOT NULL DEFAULT 0.75")

        db.execSQL("ALTER TABLE chat_messages ADD COLUMN tier TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN targetNodeId TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN rootCauseNodeId TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN hintCount INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN hintCap INTEGER NOT NULL DEFAULT 3")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN spoilerSafe INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN errorCode TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN errorCategory TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN attachmentUri TEXT")
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN sourceMode TEXT")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN ragFormulaRefsJson TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS saved_formulas (" +
                    "formula TEXT NOT NULL, nodeId TEXT NOT NULL, sourceId TEXT NOT NULL, savedAt INTEGER NOT NULL, " +
                    "PRIMARY KEY(nodeId, sourceId, formula))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_saved_formulas_nodeId ON saved_formulas(nodeId)")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE saved_formulas RENAME TO saved_formulas_v4")
        db.execSQL(
            "CREATE TABLE saved_formulas (" +
                    "formula TEXT NOT NULL, nodeId TEXT NOT NULL, sourceId TEXT NOT NULL, " +
                    "savedAt INTEGER NOT NULL, turnMessageId INTEGER NOT NULL, " +
                    "PRIMARY KEY(nodeId, sourceId, formula, turnMessageId))"
        )
        db.execSQL(
            "INSERT INTO saved_formulas (formula, nodeId, sourceId, savedAt, turnMessageId) " +
                    "SELECT formula, nodeId, sourceId, savedAt, 0 FROM saved_formulas_v4"
        )
        db.execSQL("DROP TABLE saved_formulas_v4")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_saved_formulas_nodeId ON saved_formulas(nodeId)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS saved_formulas_v6 (" +
                    "canonicalKey TEXT NOT NULL, formula TEXT NOT NULL, nodeId TEXT NOT NULL, " +
                    "sourceId TEXT NOT NULL, savedAt INTEGER NOT NULL, turnMessageId INTEGER NOT NULL, " +
                    "PRIMARY KEY(canonicalKey))"
        )
        val seenKeys = mutableSetOf<String>()
        db.query(
            "SELECT formula, nodeId, sourceId, savedAt, turnMessageId FROM saved_formulas ORDER BY savedAt DESC"
        ).use { cursor ->
            val formulaIdx = cursor.getColumnIndexOrThrow("formula")
            val nodeIdx = cursor.getColumnIndexOrThrow("nodeId")
            val sourceIdx = cursor.getColumnIndexOrThrow("sourceId")
            val savedAtIdx = cursor.getColumnIndexOrThrow("savedAt")
            val turnIdx = cursor.getColumnIndexOrThrow("turnMessageId")
            while (cursor.moveToNext()) {
                val formula = cursor.getString(formulaIdx)
                val canonicalKey = FormulaMatcher.canonicalFormulaKey(formula)
                if (seenKeys.add(canonicalKey)) {
                    db.execSQL(
                        "INSERT OR IGNORE INTO saved_formulas_v6 (canonicalKey, formula, nodeId, sourceId, savedAt, turnMessageId) VALUES (?, ?, ?, ?, ?, ?)",
                        arrayOf<Any>(
                            canonicalKey,
                            formula,
                            cursor.getString(nodeIdx),
                            cursor.getString(sourceIdx),
                            cursor.getLong(savedAtIdx),
                            cursor.getLong(turnIdx)
                        )
                    )
                }
            }
        }
        db.execSQL("DROP TABLE saved_formulas")
        db.execSQL("ALTER TABLE saved_formulas_v6 RENAME TO saved_formulas")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_saved_formulas_nodeId ON saved_formulas(nodeId)")
    }
}
