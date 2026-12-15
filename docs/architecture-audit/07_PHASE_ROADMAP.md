# 07 — Dependency-aware roadmap

Phase 0 findings are documentation only. Do not begin implementation without explicit approval after review.

## Phase 1 decision

**NO-GO at this point.** Before code changes, reconcile the requested TH/GAS node ranges and `THER` naming with the actual bundled graph (`THERM` and only N1-N3; MAG includes N6), and obtain a completed, recorded JVM baseline. This is a sequencing gate to protect stored learning state and preserve test evidence, not a reason to abandon the refactor. Once those two items are resolved, the Phase 1 contract/baseline work can proceed after explicit approval.

## Suggested order

## Concrete Phase 1 / Phase 2 file inventory

The lists below are a planning inventory from the current source layout. **Existing** means the path already exists; **Needs Modification** means a current file is expected to change; **New Component** means a proposed source/test file does not exist and must be created. New names are suggested names, not files that already exist. Do not start these edits before approval and the Phase 1 gates above.

### Phase 1 — contracts, graph reconciliation, baseline

| Classification | Concrete file(s) | Planned boundary |
|---|---|---|
| Existing | `app/src/main/assets/knowledge_graph_vatli12.json`; `app/src/main/assets/rag_corpus_vatli12.jsonl`; `app/src/test/resources/rag_eval_v1.jsonl` | Source of truth to inventory and baseline; no ID/edge edits presumed. |
| Existing | `app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt`; `app/src/main/java/com/github/aiedu/data/engine/KnowledgeCorpusModels.kt` | Current schema/parser/retriever to document and establish compatibility contract. |
| Needs Modification | `app/src/test/java/com/github/aiedu/KnowledgeAssetValidationTest.kt`; `RagBm25RegressionTest.kt`; `RagEvaluationDatasetTest.kt`; `ProblemRoutingRagTest.kt`; `MultiTopicPipelineAuditTest.kt`; `ConversationTopicResolverTest.kt`; `CoreferenceResolutionRegressionTest.kt`; `AssessmentEligibilityTest.kt` | Add/freeze the graph ID/edge assertion and baseline scenarios only after actual desired ID inventory is agreed. |
| New Component | `app/src/test/resources/knowledge_graph_baseline_v1.json` (or equivalent immutable fixture) | Proposed snapshot of accepted IDs and prerequisite edges; create only after reconciliation. |

### Phase 2 — unify turn decisions without replacing retrieval

| Classification | Concrete file(s) | Planned boundary |
|---|---|---|
| Existing | `app/src/main/java/com/github/aiedu/data/TurnExecutionContext.kt` | Current partial context type; extend fields only as agreed for the immutable turn snapshot. |
| Needs Modification | `app/src/main/java/com/github/aiedu/data/LearningRepository.kt` | Orchestrate one resolution result/context; keep `RagCorpus.retrieve` as active corpus backend and preserve branch semantics/history. |
| Needs Modification | `app/src/main/java/com/github/aiedu/data/engine/ConversationTopicResolver.kt`; `ProblemNodeRouter.kt`; `ConceptualQuestionHandler.kt`; `SocraticReplyFormatter.kt` | Refactor responsibilities behind coordinator; retain helpers as delegates during parity migration, not simultaneous independent authorities. |
| Needs Modification | `app/src/main/java/com/github/aiedu/data/local/Daos.kt`; `app/src/main/java/com/github/aiedu/data/local/Entities.kt` | Only if persisting/reconstructing active session context is chosen. Any schema change requires a non-destructive Room migration and is not assumed necessary for context unification. |
| New Component | `app/src/main/java/com/github/aiedu/data/engine/TurnContextResolver.kt` | Suggested single entry for intent/topic/node/transition resolution; returns fields for `TurnExecutionContext`. |
| New Component | `app/src/test/java/com/github/aiedu/TurnContextResolverTest.kt`; `LearningRepositoryTurnFlowTest.kt` | Proposed tests for cross-chapter switch, return to earlier chapter, follow-up, stable history and repository route. |

**Not Phase 1/2 scope:** document parser/SAF/worker implementations; Room schema changes for ingestion; model replacement; rebuilding a persisted BM25 index. For later ingestion, current integration point is after topic/node scope is resolved and before evidence assembly: add a second `KnowledgeRetriever` adapter and merge typed evidence there, leaving `RagCorpus.retrieve` as the bundled-source adapter until parity is demonstrated.

### Phase 1 — Freeze contracts and baseline

Reconcile actual KG inventory and request's IDs; capture immutable node/edge fixture and learner-visible behavior. Establish stable JSONL and evidence contracts. Add regression tests before code changes. Acceptance: exact pre-refactor tests recorded; no changed node IDs/edges; known answer and routing cases are explicit.

### Phase 2 — Unify per-turn decisions

Make `TurnExecutionContext` the per-turn immutable decision/evidence object. Consolidate intent/topic/node selection behind one coordinator; preserve append-only chat history; define active learning context ownership and restart semantics. Acceptance: cross-chapter questions, follow-up explanations and returning to earlier topic resolve predictably; history remains intact; selected topic/node and evidence are diagnostic.

### Phase 3 — Explicit assessment contract

Introduce `CORRECT`, `INCORRECT`, `INSUFFICIENT`; keep First Law objective checker as a narrow verifier, add sign/unit/numeric regression coverage, and gate BKT on conclusive results. Separate misconception hypothesis from answer correctness. Acceptance: incomplete answer does not become wrong/correct by keyword or length, nor update BKT; known numeric item yields A=120J, Q=-40J, ΔU=80J under project sign convention.

### Phase 4 — Stabilize existing RAG and provenance

Define typed `KnowledgeRetriever` and `Evidence` contracts, adapt current corpus BM25 without replacing it, and carry record/page provenance to prompt, validator and UI. Add parity tests and retrieval metrics. Acceptance: existing rule/question retrieval regression passes; no invented page citations; empty retrieval is explicit.

### Phase 5 — Room-backed document ingestion

Review existing entities/migration/FTS; decide chunk identity and transaction/state semantics. Implement SAF intake, checksums, type adapters (PDF/DOCX/JSON/JSONL/HTML), on-device OCR for image-only pages, chunk/provenance and Room transactional storage; expose delete/retry. Integrate via retriever adapter only, not model-specific logic. Acceptance: import, restart, retrieve, delete and reimport tests per format; document addition requires no APK rebuild; no partial index becomes queryable.

### Phase 6 — Tutoring response policy and UI

Consolidate Socratic progression and remove only redundant content rewriting after regression comparison. Keep sanitization and factual guards; centralize formula display representation if reproduced tests show inconsistency. Acceptance: valid paraphrases accepted; prompt leakage rejected; model output isn't silently rewritten absent a recorded rejection reason; hints progress without repeat.

### Phase 7 — Runtime/device validation

Verify exact LiteRT model artifact, lifecycle, memory and supported Android devices; separately exercise BYOK/network failure and 401 download cases. Acceptance: reproducible model load/inference/unload, cancellation/recovery, no token/API key leakage, measured resource profile on named test hardware.

## Boundaries and dependencies

- Do not replace Qwen/LiteRT-LM or change model config as part of RAG/ingestion work.
- Do not mutate KG IDs/edges to satisfy a proposed schema; resolve the ID mismatch first.
- Ingestion is a user data subsystem and must not depend on APK source rebuild for adding documents.
- Keep static corpus/KG compatibility; new knowledge uses dynamic document source IDs and exact provenance.
- Any schema change needs Room migration and preservation tests; avoid destructive index regeneration.
- PDF/DOCX library choice, OCR model delivery and background execution must be approved only after compatibility/licensing/offline checks.
