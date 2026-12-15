# 05 — Storage and future ingestion design

## Current persistence

**VERIFIED** — One Room database `aiedu.db`, schema version 7, with migrations 1→2 through 6→7 (`data/AppContainer.kt:26-37`; `data/local/Daos.kt:126-165`). Tables include mastery, errors, chat messages, saved formulas, imported documents and knowledge chunks. `PreferencesStore` uses Preferences DataStore for cached graph JSON, active session ID and model path/enabled flag (`data/local/PreferencesStore.kt`). BYOK keys use encrypted SharedPreferences with plaintext private-mode fallback if encryption setup fails (`data/local/SecureSettings.kt:11-44`). Bundled KG/RAG are in APK assets and parsed/cached in memory (`data/AppContainer.kt:39-46`).

### Important distinction: schema exists; ingestion is not implemented

`ImportedDocumentEntity` stores URI, display name, MIME, size/hash/status, metadata, extracted text and failure reason. `KnowledgeChunkEntity` stores chunk content, optional page/section/chapter, source fields, concepts/formulas/conditions/units and content hash. `ImportedKnowledgeDao` exposes upsert/delete/list and FTS queries (`data/local/Entities.kt:77-130`; `data/local/Daos.kt:95-124`). Migration 6→7 creates tables, indexes, FTS4 external-content table and triggers (`data/local/Daos.kt:140-155`).

However, repository search found no production calls to `ImportedKnowledgeDao`, no SAF document picker/import service, no PDF/DOCX/HTML/JSON/JSONL parsing, no semantic chunker, no transaction coordinating a document row with all chunks, and no index invalidation/rebuild orchestration. The FTS DAO returns rows but is not part of `RagCorpus.retrieve`. Thus: storage schema/index scaffold **VERIFIED**; document ingestion pipeline and dynamic retrieval **NOT IMPLEMENTED**. The request's blanket statement “no Document Ingestion code” is functionally accurate for import/extract/index orchestration, but incomplete about preexisting schema work.

## Recommended integration on existing storage

Retain Room as source of truth; do not add a second database absent measured limits. Add interfaces/services in a later phase:

```text
DocumentPicker (SAF URI + persistable read permission)
  -> IngestionCoordinator (hash, deduplicate, status, transaction boundary)
  -> Extractor by MIME (PDF / DOCX / JSON / JSONL / HTML / OCR)
  -> NormalizedDocument (text blocks + page/section provenance)
  -> SemanticChunker (bounded token/character chunks, overlap, stable IDs)
  -> ConceptMapper (optional existing KG IDs, never new/rewritten silently)
  -> Room transaction: document metadata + chunks
  -> FTS update via existing triggers
  -> KnowledgeRetriever adapter (FTS candidates + shared ranking/evidence contract)
```

Suggested interfaces: `DocumentSource.open(uri)`, `DocumentExtractor.supports(mimeType)` / `extract(source): ExtractedDocument`, `Chunker.chunk(blocks): List<KnowledgeChunk>`, `KnowledgeStore.replaceDocument(document, chunks)` in one transaction, `KnowledgeRetriever.search(query, scope): List<Evidence>`, `DocumentDeleteService.delete(documentId)` relying on FK cascade and FTS delete trigger. Persist source URI permission or stage content in app-private files; keep content hash and extraction/chunker schema version for dedupe and rebuild. Track document states `PENDING → EXTRACTING → CHUNKING → INDEXED` or `FAILED`, retry explicitly and do not expose partial chunks. Current Room uses unique chunk content hash globally, which risks collisions across docs/duplicate identical chunks; decide whether identity should include document and position before relying on it.

Index persistence: keep chunks in Room and use current FTS4 triggers; no separate BM25 index file is needed initially. FTS4 is lexical candidate search, not a BM25 API contract in this code; shared app ranker can score candidate chunks in memory. On restart Room + FTS persist; add an integrity/rebuild path only if tests demonstrate divergence. Deletion should be one transaction, use FK `ON DELETE CASCADE` and FTS delete trigger; test atomically. Current migration 6→7 creates an FTS rebuild during migration and triggers, but this is one-time schema migration, not ongoing ingestion logic.

## Android compatibility and format strategy

Build values verified in `app/build.gradle.kts:7-21`: min SDK 28, target 36, compile SDK 36.1, Java/Kotlin target 11. SAF is available via Android framework `ACTION_OPEN_DOCUMENT`/ContentResolver; persist URI read permission and process content streams, not file paths. Existing dependency catalog includes ML Kit Text Recognition 16.0.1, LiteRT-LM 0.20.1, Room 2.7.1; it does not list PDF/DOCX/HTML parsing or WorkManager (`gradle/libs.versions.toml`, `app/build.gradle.kts:37-68`). Existing ML Kit dependency and `OnDeviceProblemImageTextExtractor` only recognize problem images; OCR feature use depends on configured model delivery and language support. `engine/OnDeviceProblemImageTextExtractor.kt:15-40`.

No new parser/library recommendation is finalized here: versions, license, active maintenance, offline behavior, Android 28 support, and artifact compatibility must be checked against authoritative project/library documentation at implementation planning time. Prefer narrow format adapters; JSON/JSONL/HTML can be parsed locally using existing Gson plus a vetted HTML parser only if needed. PDF needs page-aware local extraction; scanned pages need on-device OCR with page mapping; DOCX needs ZIP/XML parsing or a maintained Android-compatible library. Background WorkManager dependency is absent; use a bounded coroutine worker only if process-death/retry requirements are addressed, otherwise add a compatible worker later after checking.

Do not install dependencies or modify Gradle in Phase 0. Document ingestion remains independent from the reasoning engine: after indexing, adding a document must be a user data operation, not an APK rebuild.
