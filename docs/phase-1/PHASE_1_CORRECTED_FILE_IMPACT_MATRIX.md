# Corrected Phase 1 file impact matrix

Scope is design-only. `LearningRepository` has four direct retrieval sites; do not blanket-replace them. Adapter use should be staged by parity and branch. Because Git metadata is unavailable, no production edits are authorized/safe in this workspace.

| Classification | Exact path | Current / proposed responsibility | Dependencies | Regression risk / rollback |
|---|---|---|---|---|
| EXISTING | `app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt` | Actual declarations for `RagRuleCard` (61), `RagQuestion` (82), `RagCorpus` (104), `retrieve` (111), `RagRetrieval` (218). Keep scoring and prompt serialization unchanged. | Gson, PhysicsTermResolver, graph/corpus asset schema | High if algorithm changed; adapter rollback must leave this file's retrieval untouched. |
| EXISTING | `app/src/main/java/com/github/aiedu/data/AppContainer.kt` | Loads/caches `Pair<KgDocument,RagCorpus>` at `knowledgeAssets` (39-46). No duplicate corpus loading needed. | KnowledgeAssetLoader | Low if untouched; reuse injected `ragCorpus`. |
| EXISTING | `app/src/main/java/com/github/aiedu/data/TurnExecutionContext.kt` | Carries record IDs and evidence strings (`:26-51`). Could be extended only if typed evidence is required by approved contract. | Evidence model | Medium; preserve existing defaults/consumers. |
| MODIFY (candidate; not every site) | `app/src/main/java/com/github/aiedu/data/LearningRepository.kt` | Current direct call sites below; call adapter only after per-branch parity. Do not change scope construction, prompt strings, validators or routing. | Corpus adapter/orchestrator | High; revert individual branch to direct call. Keep untouched branches direct until selected. |
| NEW | `app/src/main/java/com/github/aiedu/data/engine/KnowledgeRetriever.kt` | Proposed `RetrievalScope`, `Evidence`, adapter delegating to `RagCorpus.retrieve`, and optional orchestrator. Map results in original order; avoid dedupe that drops distinct source identity. | Existing RagCorpus/RagRetrieval | Medium; remove adapter and restore direct path. |
| NEW | `app/src/test/java/com/github/aiedu/KnowledgeRetrieverParityTest.kt` | Compare direct output and adapter output on same `RagCorpus`; exact IDs/order/content/scope and edge cases. | Existing JVM test harness | No product risk; cannot currently execute until Java/Gradle issue resolved. |
| DEFER | KG/RAG assets, BM25 implementation, Room entities/DAOs, prompt/runtime/validation/BKT | No changes in Phase 1 adapter. | — | Avoid data migration or behavior changes. |

## Direct call-site decisions

| File / method | Current purpose | Input scope | Expected output | Adapter in Phase 1? | Legacy behavior |
|---|---|---|---|---|---|
| `LearningRepository.kt:901`, `sendTurn` conceptual branch | Retrieve conceptual answer evidence | `retrievalNodeIds` assembled from resolved topic/node and related scope (`:883-902`); query is effective topic question | `RagRetrieval`; prompt evidence at `:912`, validator at `:926`, combined with handler facts at `:942` | Candidate first parity integration; only if evidence order/string parity proven | Keep direct path/fallback; preserve special `isGrounded` scope behavior. |
| `LearningRepository.kt:1187`, `sendTurn` active problem/attempt branch | Retrieve evidence while evaluating/answering active problem | `linkedSetOf(request.nodeId, activeTargetId)` (`:1166-1188`) | `RagRetrieval`; context/validator strings `:1195-1202` | Do not automatically migrate; sensitive to asked vs target node scope | Leave direct until a branch-specific parity test covers both IDs/order. |
| `LearningRepository.kt:1572`, `sendTurn` hint/remedial branch | Retrieve target node plus prerequisite context | `targetId` plus `targetKgNode.prerequisites` (`:1570-1573`) | `RagRetrieval`; prompt/validator context `:1580-1587` | Do not automatically migrate; special prerequisite scope | Preserve exact set and preferred node behavior. |
| `LearningRepository.kt:1934`, `sendTurn` standard/continuation branch | Retrieve standard answer evidence | `linkedSetOf(request.nodeId)` (`:1927-1935`) | `RagRetrieval`; prompt/validator context `:1942-1949` | Candidate later migration after simpler branch parity | Keep direct legacy fallback and single-node restriction. |

`generateSmallLlmReply` around line 209 consumes a `RagRetrieval`; `generateSmallLlmConceptualReply` around line 340 likewise consumes a retrieval supplied by caller. They are prompt assembly points, not direct `ragCorpus.retrieve` calls. `toPromptContext` returns a string; preserve existing 900-character budgets at call sites. Unknown/empty scope behavior must not broaden to other chapters. Errors from an adapter should be observable separately from an empty `RagRetrieval`.
