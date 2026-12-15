# 08 — Regression baseline

## Execution status

**Fresh test run: NOT VERIFIED.** On 2026-12-15, `./gradlew.bat testDebugUnitTest` and a second `--offline --no-daemon --console=plain` attempt were started, but the command produced no Gradle output and did not yield a completed task result during this audit. No fresh pass/fail count is claimed. Existing `app/build/test-results/testDebugUnitTest` contains at least one XML result dated 2026-12-14, which is stale and must not be represented as today's baseline. No instrumentation tests were executed; no connected-device run was requested/available.

Safe test files were not edited and no app database or production data was opened. The attempted unit test task is intended as a JVM test task; due to no completed process result, side effects cannot be confirmed beyond source/test artifacts remaining untouched in the audit.

## Current test inventory

JVM suite is under `app/src/test/java/com/github/aiedu/`; test classes include `RagBm25RegressionTest`, `RagEvaluationDatasetTest`, `ProblemRoutingRagTest`, `ConversationTopicResolverTest`, `CoreferenceResolutionRegressionTest`, `SessionIsolationTest`, `MultiTopicPipelineAuditTest`, `TutorResponseValidatorTest`, `ValidationRegressionDatasetTest`, `AssessmentEligibilityTest`, `PhysicsFormulaAndAttemptTest`, `OnDeviceEngineTest`, `KnowledgeAssetValidationTest`, `EvidenceValidationRegressionTest`, `SocraticEvaluationPipelineTest`, `RepeatedResponseGuardRegressionTest`, `SmallLlmPromptBuilderTest`, and `AdversarialValidationAuditTest`. Retrieval fixture: `app/src/test/resources/rag_eval_v1.jsonl`. Instrumentation tests exist under `app/src/androidTest/java/com/github/aiedu/`, including native inference isolation and learning repository flow; they were not run.

## Required scenario coverage audit

Labels describe source test presence, not fresh passing results.

| Scenario | Test evidence | Coverage status |
|---|---|---|
| Left-hand rule → MAG | `ConceptualQuestionHandlerTest.kt` rule-card mapping around lines 210-220; `ProblemRoutingRagTest.kt` | **Covered at unit/component level**; end-to-end fresh run not verified. |
| Right-hand rule follow-up → MAG | `ConceptualQuestionHandlerTest.kt:215-218,290+`; `ConversationIntentTest.kt` | **Partially covered**: right-hand routing and follow-up logic exist in separate tests; full production turn sequence not established. |
| Brownian motion → THER | `ConceptualQuestionHandlerTest.kt:175+`; `ConversationTopicResolverTest.kt`; routing tests | **Covered at component level**; graph chapter code is `THERM`, not `THER`. |
| Radioactive particle count → NUC | `ConceptualQuestionHandlerTest.kt:91-100`; `MultiTopicPipelineAuditTest.kt` includes nuclear topic | **Partially covered**; verify exact “particle count” turn end-to-end after tests run. |
| Magnetic field after NUC discussion → MAG | `ConversationTopicResolverTest.kt` has magnetic/nuclear topic cases; `MultiTopicPipelineAuditTest.kt` multi-topic scenario | **Partially covered**; same-session production repository test not clearly confirmed. |
| Return to earlier NUC question | `SessionIsolationTest.kt`, multi-topic/topic resolver suites | **Partially covered**; topic return is represented but not all durable restart cases. |
| Valid paraphrased conceptual answers | `TutorResponseValidatorTest.kt`, `ValidationRegressionDatasetTest.kt`, `EvidenceValidationRegressionTest.kt` | **Covered with curated examples**; broad paraphrase recall unmeasured. |
| Internal prompt leakage | `TutorResponseSanitizerTest.kt`, `TutorResponseValidatorTest.kt`, `AdversarialValidationAuditTest.kt` | **Covered with known patterns**; no claim of exhaustive adversarial coverage. |
| Correct numeric A=120J, Q=-40J, ΔU=80J | `OnDeviceEngineTest.kt:351-420`; `ConversationIntentTest.kt:181-200`; `PhysicsFormulaAndAttemptTest.kt` | **Covered in deterministic progression/evaluator tests**; fresh run not verified. |
| Incomplete student attempts | `AssessmentEligibilityTest.kt`, `AdversarialValidationAuditTest.kt` around lines 69-86 | **Covered with curated incomplete cases**. |
| Incorrect sign diagnosis | `OnDeviceEngineTest.kt:206-223`; `StudentAttemptEvaluator` tests and adversarial audit | **Covered for selected known sign cases**; general physics sign diagnosis unmeasured. |
| Follow-up explanation without topic switch | `ConversationIntentTest.kt`, `ConversationTopicResolverTest.kt`, `CoreferenceResolutionRegressionTest.kt` | **Covered at resolver/component level**; end-to-end generation and persistence still needs execution. |

## Missing / next baseline work (after approval)

- Run complete JVM tests with Gradle console output and record exact command, date, test count and failures.
- Run instrumentation suite on a supported emulator/device separately; exercise actual LiteRT load/generation/unload and process death.
- Add end-to-end `LearningRepository.sendTurn` scenario sequences for MAG→NUC→MAG, NUC→MAG→return NUC, and Brownian follow-up that retains topic.
- Measure retrieval precision/recall/MRR with gold evidence, not only node hit rows; validate no page citations without exact page metadata.
- Add document import/restart/delete/duplicate/failure tests when ingestion exists; tests are **NOT IMPLEMENTED** currently.
- Pin test inputs to actual graph IDs and preserve the graph inventory mismatch as an explicit acceptance condition.
