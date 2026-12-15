# 02 — Existing RAG audit

## Implementation and corpus

**VERIFIED** — Bundled files are `app/src/main/assets/knowledge_graph_vatli12.json` and `rag_corpus_vatli12.jsonl`. The JSONL has 53 records: 17 `rule_card`, 36 `question` (counted from asset records). `RagRuleCard` fields include stable ID, node/chapter, summary, formula/units, validity conditions, common traps, schema/content/source types, optional source location, concept aliases/relations, prerequisites and misconception IDs. `RagQuestion` carries stem/key steps and analogous metadata. `engine/KnowledgeAssetLoader.kt:61-102`.

`KnowledgeAssetLoader.loadFromAssets` parses graph and JSONL, validates cross references and `AppContainer` caches the pair in memory. `engine/KnowledgeAssetLoader.kt:312-335`; `data/AppContainer.kt:39-46`. No app Room persistence or update path exists for this static corpus.

### Exact current BM25 data path (runtime, not proposed design)

```text
APK asset rag_corpus_vatli12.jsonl
  -> KnowledgeAssetLoader.loadFromAssets (read all asset text)
  -> parseRag (JSONL line -> RagRuleCard / RagQuestion maps)
  -> validateCorpusReferences
  -> AppContainer.assetsInstance (in-memory cached Pair<KgDocument, RagCorpus>)
  -> LearningRepository.sendTurn selects retrievalNodeIds
  -> RagCorpus.retrieve(nodeIds, query, preferredNodeId) computes BM25-like scores on demand
  -> RagRetrieval.toPromptContext ranks passages a second time
  -> prompt builder -> generation
```

**VERIFIED** — loader: `app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt:312-426`; candidate BM25: same file `:111-216`; passage selection: `:218-310`; singleton cache: `app/src/main/java/com/github/aiedu/data/AppContainer.kt:19-46`; runtime scope construction and calls: `app/src/main/java/com/github/aiedu/data/LearningRepository.kt:682-720,844-926,901,1187,1572,1934`.

Therefore current data is **loaded into a corpus object**, not ingested into a persistent BM25 index. BM25 document frequency/average length and scores are recalculated from the selected node records per `retrieve` call. The separate Room FTS4 table belongs to the imported-chunk scaffold; it is not the current bundled RAG index and has no call from `RagCorpus.retrieve`.

## Retrieval

**VERIFIED** — `RagCorpus.retrieve(nodeIds, query, limit=2, preferredNodeId)` in `KnowledgeAssetLoader.kt:111-200` builds eligible documents from supplied node IDs, tokenizes title/content/formulas/conditions/traps and computes BM25-like TF/IDF with `k1=1.2`, `b=0.75`, after Vietnamese diacritic normalization and `PhysicsTermResolver` query expansion (`:202-215`). It ranks rule cards and questions separately, gives a preferred node/chapter ordering bias, then returns up to `limit` of each type. This is lexical BM25-style search, not embedding/vector retrieval. The implementation recalculates document frequency and average length for each call; no persisted/offline index artifact exists.

`RagRetrieval.toPromptContext(maxChars)` ranks individual passages with a separate lexical score and alias coverage, then emits up to two cards plus at most one question with record ID and metadata. The second ranking is a custom passage score, not the same BM25 rank (`KnowledgeAssetLoader.kt:218-310`). Production `LearningRepository` calls use `maxChars=900` in the inspected generation branches (`:255`, `:380`, `:912`, `:1195`, `:1580`, `:1942`).

Query scope is built upstream from topic/node selection; the retrieval function does not independently enforce a chapter filter beyond its `nodeIds` input. Candidate IDs, topic and retrieval are separately assembled in `LearningRepository.kt:682-720,844-926`.

## Provenance, fallback and multiple sources

Bundled entries include `source`, `sourceType`, optional `sourceLocation`; prompt context includes these (`KnowledgeAssetLoader.kt:72-75,91-94,234-249`). But current corpus records are curriculum-aligned summaries/application examples and do not contain verified textbook page provenance. A missing `sourceLocation` is omitted; this cannot support a verified page citation. **VERIFIED** by schema and asset inspection.

`TurnExecutionContext` records retrieved record IDs and selected evidence text, but does not represent structured provenance objects, multiple-source coverage, source trust level or per-claim source mapping (`data/TurnExecutionContext.kt:26-51`). `TutorResponseValidator.assessEvidence` checks lexical support against supplied passages; it is not a source verification service (`engine/TutorResponseValidator.kt:338-359`).

Multiple sources are **PARTIALLY SUPPORTED** in the schema through `source`/`sourceType`, but the active retriever only searches bundled `RagCorpus`. Room has separate imported chunk entities/FTS (see document 05), with no adapter or call from repository retrieval. Therefore unified retrieval across bundled KG/RAG and imported docs is **NOT IMPLEMENTED**.

Fallback: `retrieve` can return empty lists if query terms do not match; prompt conversion returns empty string when no passage ranks. The repository uses deterministic/handler/offline fallbacks and validation fallbacks, not a dense search fallback. See `LearningRepository.kt:453-470,941-1058` and `ConceptualQuestionHandler.kt:169-189,208-279`.

## Evaluation and gaps

Tests/fixtures: `RagBm25RegressionTest.kt`, `ProblemRoutingRagTest.kt`, `RagEvaluationDatasetTest.kt`, `app/src/test/resources/rag_eval_v1.jsonl`, and broader routing/regression tests. These are source-level regression checks, not a production corpus benchmark by themselves. Exact test status is in document 08.

Gaps: no confirmed textbook page provenance; no dynamic-source adapter; no persisted BM25 index; no documented incremental index invalidation; BM25 passage selection is a second ranking over already selected records; evidence is primarily text and metadata, without claim-span alignment. Future design: a `KnowledgeRetriever` interface returning typed evidence records (`sourceId`, source kind, stable chunk/record ID, node/concept IDs, exact text, page/section locator, content hash and score), with current bundled retriever retained as one adapter and Room FTS/BM25 chunk retriever as another. Evidence assembly should deduplicate, apply chapter/node policy and preserve provenance through validation and UI.
