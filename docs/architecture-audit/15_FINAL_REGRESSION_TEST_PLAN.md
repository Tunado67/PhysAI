# 15 — Final regression test plan

## Case groups

The original `regression_test_cases.json` is preserved unchanged; all 40 cases remain NOT_RUN and original labels are provisional. Revised classifications are recorded in `regression_test_plan_inventory.json`, which copies each original row and adds `readiness_group`/`quality_status`; no original results are converted to passes.

### Group 1 — objectively verifiable

Run deterministic checks independent of expert concept labels: graph ID existence and chapter metadata; JSON/JSONL parse and cross references; prerequisite integrity; formula syntax/normalization where expected strings are explicit; arithmetic/sign calculations under the corpus convention; retrieval result IDs and empty/duplicate handling. Use the current graph/corpus and test APIs. These checks validate data/mechanics, not curriculum completeness or conceptual relevance.

### Group 2 — physics review required

All 40 proposed THER/GAS/MAG/NUC queries require review of expected node/evidence labels. Concept paraphrase, misconception intent, ambiguous explanations, multi-step reasoning and relevance require subject-matter judgment. Current ordinal-to-node assignments are not treated as ground truth. Mark `NEEDS_REVIEW` until reviewed; do not calculate Recall@5/MRR/precision against them.

### Group 3 — runtime execution required

Repository topic routing, context retention/leakage, follow-up behavior, response validation, BKT persistence, LiteRT generation and end-to-end latency require execution. Existing JVM/instrumentation tests can cover portions; status is not READY_FOR_RUNTIME_TEST until Gradle/device environment is available and test output is captured. LiteRT cases require a real model and device. The 40 retrieval questions are not a substitute for these sequence tests.

## Minimum sequence

1. Deterministic static graph/corpus integrity checks (already executed; see `kg_integrity_results.json`).
2. Run existing JVM tests and capture stdout/stderr, exit code and test counts.
3. Execute direct production `RagCorpus.retrieve` cases from reviewed fixture; record retrieved record IDs, empty query and unknown-node behavior.
4. Execute repository/instrumentation sequences for cross-topic switch, ambiguous follow-up, return-to-prior topic and BKT state.
5. Execute LiteRT only with real configured model/device; separate runtime and rule fallback results.

The generated inventory is not expert validated. Results remain NOT_RUN until actual execution. Categories are planned test design, not claims of successful tests.
