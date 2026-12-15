# 09 — Knowledge Graph integrity

## Summary

**VERIFIED (static parse only):** Android runtime graph source is `app/src/main/assets/knowledge_graph_vatli12.json`, loaded by `KnowledgeAssetLoader.loadFromAssets` and cached via `AppContainer.knowledgeAssets` (`app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt:312-335`; `data/AppContainer.kt:39-46`). It contains 17 nodes and 19 prerequisite edges. Static checks found zero duplicate IDs, dangling prerequisite references, self-references, or prerequisite cycles. All 17 distinct node IDs referenced by the bundled RAG JSONL resolve to these graph nodes.

Requested inventory comparison: missing `TH12_N4`, `TH12_N5`, `GAS12_N4`, `GAS12_N5`; extra relative to the requested 20-ID list: `MAG12_N6`. This is a discrepancy, not yet a confirmed defect; see `11_KNOWLEDGE_GRAPH_CONTRACT.md`.

## Inventory and counts

| Source | Runtime use | Counts | Status |
|---|---|---:|---|
| `app/src/main/assets/knowledge_graph_vatli12.json` | Active KG, loaded by `KnowledgeAssetLoader.loadFromAssets` | 17 nodes; 19 prerequisite edges | VERIFIED, static parse |
| `app/src/main/assets/rag_corpus_vatli12.jsonl` | Active bundled corpus, parsed by `KnowledgeAssetLoader.parseRag` | 53 records; 17 distinct node references | VERIFIED, static parse |
| `app/src/test/resources/rag_eval_v1.jsonl` | Test fixture only; not runtime KG | Test rows, not graph node definitions | VERIFIED, test-only |

Search scope: project docs, `app/src/main`, `app/src/test`, and root data path (there is no `data/` directory under `AIEdu`). No other KG-shaped JSON/JSONL source was found outside build artifacts. Runtime loader selects the two named main assets; no alternate graph loader/fallback was identified in inspected runtime sources. This is not proof about generated artifacts outside the searched project.

## Results

Machine-readable detail is in `kg_integrity_results.json`.

- Duplicate IDs: none.
- Dangling prerequisites: none.
- Self prerequisites: none.
- Prerequisite cycles: none detected.
- Invalid prerequisite relationship types: none representable in the inspected schema; prerequisites are string ID arrays (`KnowledgeAssetLoader.kt:42-54`); loader validates references and cycle integrity (`:428-469`).
- RAG node references absent from active graph: none.
- Conflicting graph definitions: none detected because only one active graph source was found.
- Related-concept metadata in RAG is not the same as graph prerequisite edges; no additional KG edge types are encoded in the KG node schema inspected.

## ID inventory

Active IDs by chapter: `THERM` = `TH12_N1..N3`; `GAS` = `GAS12_N1..N3`; `MAG` = `MAG12_N1..N6`; `NUC` = `NUC12_N1..N5`. `MAG12_N6` is explicitly used in `app/src/main/java/com/github/aiedu/data/engine/ProblemNodeRouter.kt:178` (alias table: alternating current/generator/transmission/loss concepts). `MAG12_N6` is not a dangling reference; it exists in the graph asset. Requested absent TH/GAS IDs were not located in active graph/corpus references during the static scan. Historical intent is unresolved, not inferred from numbering.

## Limits

This report ran a read-only JSON/JSONL parse and static reference checks. It did not execute Android runtime loading, Room queries, Kotlin validation, full source-wide AST reference extraction, or application tests. No behavior or test pass is implied by static integrity results.
