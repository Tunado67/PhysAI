# 14 — Final Knowledge Graph contract

## Decision

The **active Android runtime dataset** is `app/src/main/assets/knowledge_graph_vatli12.json`, loaded by `KnowledgeAssetLoader.loadFromAssets` (`app/src/main/java/com/github/aiedu/data/engine/KnowledgeAssetLoader.kt:315-326`) and cached by `AppContainer.knowledgeAssets` (`app/src/main/java/com/github/aiedu/data/AppContainer.kt:39-46`). It has 17 nodes and 19 prerequisite relationships. No stronger authoritative 20-ID specification or historical graph version was found in the searched repository. The missing IDs remain **UNRESOLVED**; this does not block isolated Phase 1 work that preserves the active graph and performs no graph migration.

## Runtime compatibility contract for Phase 1

1. Treat the current 17-node asset as the source of truth for current runtime behavior, not as a claim of complete curriculum coverage.
2. Preserve all current IDs, node definitions and prerequisite relationships byte-for-byte unless a separately approved migration is supplied.
3. Preserve `MAG12_N6`: it is present in the active graph and referenced by router aliases (`app/src/main/java/com/github/aiedu/data/engine/ProblemNodeRouter.kt:178`). Its historical reason remains unknown.
4. Do not fabricate `TH12_N4`, `TH12_N5`, `GAS12_N4`, or `GAS12_N5`. Their intended curriculum status and any historical omission remain UNRESOLVED.
5. Keep `THERM` as the current graph chapter value; do not silently rename it to `THER`.
6. Unknown node IDs must produce an empty/no-match retrieval result or a controlled validation result, never an unchecked dereference/crash. Verify at retrieval boundary before release.
7. Phase 1 must not require a graph/schema/Room migration. Imported evidence may link to known graph IDs but cannot create or overwrite core nodes.

## Three separate questions

- **Current runtime compatibility:** defined by the asset and loader above; verified static counts and references are in `kg_integrity_results.json`.
- **Intended curriculum completeness:** unresolved for missing TH/GAS IDs. Node numbering does not establish intent.
- **Historical graph design:** unresolved. Only one graph source was found; no prior versions or authoritative specification were located.

Loader has `KgMetadata.version` default `1.1.0` and integrity validation (`KnowledgeAssetLoader.kt:18-24,428-469`), but no formal JSON Schema/compatibility registry was found. Static findings do not prove runtime test success.
