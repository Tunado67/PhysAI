# 11 — Knowledge Graph contract verification

## Findings

| Question/discrepancy | Classification | Evidence |
|---|---|---|
| Canonical graph source | **UNRESOLVED** as an organizational contract; **VERIFIED** as active runtime source | Android loads `app/src/main/assets/knowledge_graph_vatli12.json` via `KnowledgeAssetLoader.loadFromAssets` (`app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt:315-326`) and `AppContainer.knowledgeAssets` (`data/AppContainer.kt:39-46`). No schema registry or historical canonical designation was found in searched docs/source. |
| Missing `TH12_N4`, `TH12_N5` | **UNRESOLVED** | Absent from active asset and RAG references in `kg_integrity_results.json`. No deprecation/omission rationale or earlier graph version found in searched project files. |
| Missing `GAS12_N4`, `GAS12_N5` | **UNRESOLVED** | Same evidence; no evidence these were intentionally omitted or accidentally lost. |
| Additional `MAG12_N6` | **INTENTIONAL_VARIATION** for current implementation; historical reason **UNRESOLVED** | Active graph contains the node, RAG references resolve, and router has a `MAG12_N6` alias list for AC/generator/transmission topics (`app/src/main/java/com/github/aiedu/data/engine/ProblemNodeRouter.kt:178`; graph node in `app/src/main/assets/knowledge_graph_vatli12.json`). This confirms it is currently used, not why it was added. |
| Chapter label `THERM` vs user label `THER` | **UNRESOLVED** contract naming mismatch | Active graph and corpus use `THERM`; no migration map or alias declaration located. |
| Graph versions conflict | **UNRESOLVED / NOT EVIDENCED** | Only one graph asset source found in project sources; no historical graph versions discovered. Thus no definition conflict can be established. |
| Schema/version contract | **PARTIALLY VERIFIED** | `KgMetadata.version` defaults to `1.1.0`; loader validates IDs, prerequisite references/cycles, BKT ranges, and corpus references (`KnowledgeAssetLoader.kt:18-24,428-469`). No explicit JSON Schema or compatibility policy was found. |

## Cross-component references to absent nodes

Static scan found no references to the four absent IDs in current source/tests/assets. The active IDs are referenced in RAG and routing; all corpus node IDs resolve. Hardcoded `MAG12_N6` route is backed by an active KG node. `ProblemNodeRouter.kt:148-178` declares alias lists for TH/GAS/MAG nodes, while repository, evaluator, Socratic logic and BKT consume runtime node IDs through graph/repository objects. No unresolved reference to the four absent IDs was found in inspected source. This is a text/static scan, not a compiler-level exhaustive reference proof.

## Contract conclusion

Do not add or remove nodes based on numbering. The app's active runtime contract is the bundled graph plus loader validation; the request's four groups of five IDs are not demonstrated to be an authoritative schema. Product owner/history evidence is required to resolve the four absent IDs and the `THER`/`THERM` distinction. Preserve all current graph definitions and edges until then.
