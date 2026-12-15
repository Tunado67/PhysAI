# 10 — Regression baseline results

## Execution summary

The current machine-readable run record is `regression_test_results.json`. It reports 40 proposed cases, **0 PASS, 0 FAIL, 0 BLOCKED, 40 NOT_RUN**. Do not interpret this as a test failure or success; there was no execution result.

The earlier Gradle attempts (`./gradlew.bat testDebugUnitTest` and `./gradlew.bat --offline --no-daemon --console=plain testDebugUnitTest`) yielded no completion/output in the recorded tool session and were interrupted. No Gradle diagnostic log was captured, so the cause is **UNKNOWN**. It would be inaccurate to attribute this to network, dependency resolution, compilation, or a test failure without logs. Existing prior build XML is stale and is not used as a current result.

## Retrieval baseline

40 proposed queries are recorded in `regression_test_cases.json` (10 each tagged THER/GAS/MAG/NUC). Actual topic/node/evidence fields are empty; every case is `NOT_RUN`. Expected node labels are provisional mappings produced for test planning, not manually reviewed physics ground truth. The set therefore does not yet satisfy the minimum “manually reviewed” label requirement and cannot support retrieval metrics.

| Metric | Result | Reason |
|---|---|---|
| Recall@5 / MRR@5 / Precision@5 | NOT MEASURED | No retrieval execution; labels unverified. |
| Chapter/node accuracy | NOT MEASURED | No actual predictions. |
| Empty/duplicate/irrelevant evidence behavior | NOT MEASURED | No runtime retrieval result captured. |
| Topic switch / follow-up / leakage | NOT MEASURED | Existing tests exist, but fresh execution produced no result. |
| Student evaluation / BKT correctness | NOT MEASURED | No execution; no runtime state observation. |
| Validator false rejection/acceptance | NOT MEASURED | Curated unit tests exist but fresh suite not run. |
| Formula rendering | NOT MEASURED | No UI/device inspection. |
| Retrieval/end-to-end latency and memory | NOT MEASURED | No instrumented run/device evidence. |

## Reproducibility record

- Project: `D:\Documents\AI Edu\AIEdu`
- Date: 2026-12-15 (client date)
- Command attempted: `./gradlew.bat --offline --no-daemon --console=plain testDebugUnitTest` (also an earlier normal `testDebugUnitTest` attempt)
- Variant: intended JVM unit-test task `testDebugUnitTest`; completion not confirmed.
- Git branch, commit and working-tree status: unavailable from captured session; do not infer clean state.
- Device/Android version: no connected device run recorded.
- Dataset: `app/src/test/resources/rag_eval_v1.jsonl`; proposed 40-case file created for this audit, labels unreviewed.

## Conclusion

The regression baseline is **not established**. Existing source tests and fixtures indicate testable scenarios, but there is no fresh pass/fail evidence. Restore a working Gradle invocation or build an isolated harness before using Phase 1 changes as a comparison point. Keep all current results NOT_RUN until actual execution.
