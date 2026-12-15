# 17 — Phase 1 implementation contract (design only)

## Required behavior

Keep the current path active: bundled JSONL → `KnowledgeAssetLoader` → `RagCorpus` → `RagCorpus.retrieve` → `RagRetrieval.toPromptContext` → existing prompt/generation pipeline. Add a retrieval orchestration boundary that can call this existing retriever and later a document retriever. Existing retrieval stays available as fallback. Do not rewrite BM25 or make a retriever generate prompts.

```text
Question + current topic/node scope
  -> RetrievalOrchestrator
  -> existing corpus adapter -> RagCorpus.retrieve (unchanged)
  -> future document adapter (Phase 2; absent now)
  -> normalize typed evidence -> deduplicate -> rank -> assemble evidence
  -> existing prompt builder / Qwen LiteRT-LM pipeline
```

Both retrievers consume the existing resolved scope and return evidence. Common boundary preserves source IDs/locators and node scope. Core KG stays immutable from document ingestion. Unknown IDs return no candidates safely. All local paths remain offline; no vector store or model retraining is introduced.

## Evidence schema proposal

| Field | Existing JSONL applicability | Imported documents |
|---|---|---|
| `evidenceId` | Existing stable record ID | Stable chunk ID |
| `sourceId` | Record/corpus source ID can be derived | Document ID |
| `sourceType`, `sourceName` | Present as `sourceType`/`source` | Extractor/document metadata |
| `chapter`, `conceptIds` | Present as chapter/node/concept fields | Optional mapped scope; null if unmapped |
| `content` | Summary, formula, condition or key step passage | Exact extracted chunk |
| `pageStart`, `pageEnd`, `sectionTitle` | Optional `sourceLocation`; generally unavailable | Extractor-provided provenance |
| `extractionMethod` | `bundled_asset` | PDF text/DOCX/JSON/HTML/OCR etc. |
| `verified` | false unless source review explicitly supports it | false by default; never imply textbook verification |
| `confidence` | Retrieval score is not truth confidence; keep distinct | extraction/mapping confidence, nullable |
| `createdAt` | Asset version/build metadata, often null | ingestion timestamp |
| `schemaVersion` | Existing record schema version (default 1) | chunk schema version |

Normalization must not manufacture page numbers or treat BM25 score as factual confidence.

## Phase 1 file impact matrix

Risk: low/medium means risk is controlled only with side-by-side retrieval IDs and existing regressions; no production changes have been made.

| Class | Exact path | Current / proposed responsibility; reason | Dependency | Risk / rollback |
|---|---|---|---|---|
| EXISTING | `app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt` | Keep parser, `RagCorpus.retrieve` BM25 and prompt-context behavior as current-source backend. | None | High regression sensitivity; rollback by retaining current implementation unchanged. |
| EXISTING | `app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt` | Actual file declaring `RagRuleCard`, `RagQuestion`, `RagCorpus`, `RagCorpus.retrieve`, and `RagRetrieval`; reuse current types without moving declarations. | Existing corpus | Schema drift risk; revert adapter, preserve JSONL. |
| EXISTING | `app/src/main/assets/rag_corpus_vatli12.jsonl` | Existing static corpus source and fallback. | Loader | Do not edit in Phase 1. |
| EXISTING | `app/src/main/assets/knowledge_graph_vatli12.json` | Active graph scope and IDs. | Loader/router | Contract in report 14; immutable for Phase 1. |
| MODIFY | `app/src/main/java/com/github/aiedu/data/LearningRepository.kt` | At current retrieval calls (around 901, 1187, 1572, 1934), call orchestrator and pass scope; preserve branch semantics. | Orchestrator + existing corpus adapter | High; flag-gated/adapter fallback and branch-by-branch rollback. |
| MODIFY | `app/src/main/java/com/github/aiedu/data/TurnExecutionContext.kt` | Carry normalized evidence IDs/provenance and scope, without becoming history store. | Evidence types | Medium; default nullable/empty additions, revert context-only changes. |
| NEW | `app/src/main/java/com/github/aiedu/data/engine/KnowledgeRetriever.kt` | Define scope, typed evidence, retrieval interface, corpus adapter and orchestrator/dedup boundary. | Existing models; no ingestion dependency | Medium; keep direct existing calls as fallback until parity. |
| NEW | `app/src/test/java/com/github/aiedu/KnowledgeRetrieverParityTest.kt` | Compare existing direct retrieval with adapter output and unknown/empty scope behavior. | Gradle JVM tests | Low product risk; test-only rollback. |
| DEFER | Room entities/DAOs/migrations and document extractors | Phase 2 only; not needed to add retrieval interface. | Phase 2 contract | Avoid schema or persistence risk in Phase 1. |
| DEFER | `KnowledgeAssetLoader.kt` BM25 algorithm/ranking thresholds | No change absent a measured blocker. | Baseline | Preserve current fallback/score implementation. |

Files are proposed impact, not permission to edit. Direct retrieval call sites and branch-specific migration recommendations are detailed in `docs/phase-1/PHASE_1_CORRECTED_FILE_IMPACT_MATRIX.md`. Phase 1 remains gated by separate approval. Rollback must restore direct current retrieval route and remove new orchestration layer without touching assets or Room data.
