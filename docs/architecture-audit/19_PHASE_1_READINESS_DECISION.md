# 19 — Phase 1 readiness decision

## Decision: CONDITIONAL GO

The active runtime and existing retrieval path are sufficiently understood to begin an **isolated, backward-compatible Phase 1 implementation** after separate authorization. Historical reasons for absent IDs do not block work because this contract forbids graph migration, node fabrication and ID changes. Phase 1 must retain the existing corpus retriever as fallback and establish parity tests before routing traffic through an orchestrator.

| Requirement | Evidence | Status | Blocking? |
|---|---|---|---|
| Active KG source | Asset loader and AppContainer cache; 17-node parse | PASS | No |
| Runtime ID compatibility | Report 14; preserve all current IDs and `MAG12_N6` | PASS | No |
| Missing IDs classified | TH/GAS N4-N5 unresolved; no fabrication | PARTIAL | No, if no graph migration |
| Cross-component ID consistency | All 17 RAG refs resolve; no missing refs found | PASS (static) | No |
| Existing RAG call graph | `RagCorpus.retrieve` / prompt path documented in reports 01/02 | PASS | No |
| Retrieval extension point | Typed common evidence + adapter design in report 17 | PASS (design) | No |
| Existing corpus fallback | Required in report 17; direct implementation retained until parity | PASS (safeguard) | No |
| Regression test plan | Report 15; groups and execution sequence | PASS (documented) | No |
| Minimum baseline | Kotlin retrieval not run; Gradle diagnostic incomplete | BLOCKED | Limitation; parity suite must run before merge/release |
| Production modifications | None in Phase 0.3 | PASS | No |

## Conditions and safeguards

1. Do not edit graph/corpus, retrieval scoring, routing policy, BKT or model configuration in Phase 1.
2. Implement orchestrator as adapter around `RagCorpus.retrieve`; do not replace it.
3. Keep existing direct path as fallback/rollback until reviewed parity tests pass.
4. Before merge, execute JVM tests and at minimum compare current vs adapter retrieval IDs using reviewed deterministic cases. Preserve logs and results.
5. Unknown-node and empty-result behavior must be explicit and non-crashing.
6. Do not claim runtime quality/latency metrics from this audit.

Remaining limitations: Gradle/Java invocation did not complete with logs; all runtime test cases remain NOT_RUN; expected labels need review; missing ID history and curriculum intent remain unresolved. These do not prevent a constrained adapter-only implementation, but they prevent claiming a measured baseline or production readiness.

This CONDITIONAL GO is readiness to start a separate Phase 1 task with the above safeguards. It does not authorize implementation automatically.
