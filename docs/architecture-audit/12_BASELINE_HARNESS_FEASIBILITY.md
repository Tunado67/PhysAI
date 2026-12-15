# 12 — Baseline harness feasibility

| Component | Test method | Existing support | Required work | Status |
|---|---|---|---|---|
| `KnowledgeAssetLoader` | JVM unit tests with streams/assets fixture | `KnowledgeAssetValidationTest`, `KnowledgeAssetLoader.loadFromStreams` | Restore Gradle execution; use isolated fixture | FEASIBLE, not freshly run |
| `RagCorpus.retrieve` / BM25 | JVM tests after loading asset or parsing JSONL | `RagBm25RegressionTest`, `RagEvaluationDatasetTest`, corpus `retrieve` method | Invoke existing APIs from tests; manually review relevance labels | FEASIBLE, not freshly run |
| `RagRetrieval.toPromptContext` | JVM unit tests | retrieval/evidence regression tests | Add cases only if missing; no production API change | FEASIBLE |
| `ConversationTopicResolver` | JVM unit tests, pure functions | `ConversationTopicResolverTest`, `CoreferenceResolutionRegressionTest` | Run and report existing tests | FEASIBLE |
| `ProblemNodeRouter` | JVM unit tests, graph fixture | `ProblemRoutingRagTest`, router public `matchOrNull` | Run tests; add missing cases in test source only later | FEASIBLE |
| `ConceptualQuestionHandler` | JVM unit tests | `ConceptualQuestionHandlerTest` | Run tests | FEASIBLE |
| `LearningRepository.sendTurn` | Existing Android instrumentation/repository flow tests | `LearningRepositoryConceptualFlowTest`, Room DAOs, Android context | Emulator/device and dependencies; avoid production DB; no safe current completed run | FEASIBLE with instrumentation, currently BLOCKED by environment/run evidence |
| `StudentAttemptEvaluator` | JVM tests for internal evaluator; tests in same module/package | `PhysicsFormulaAndAttemptTest`, `AssessmentEligibilityTest`, `OnDeviceEngineTest` | Run tests; repository assessment path needs integration test | FEASIBLE for evaluator; integration PARTIAL |
| Response validation/sanitizer | Pure JVM tests | `TutorResponseValidatorTest`, `TutorResponseSanitizerTest`, validation datasets | Run tests; curated paraphrases are not exhaustive | FEASIBLE |
| BKT (`OnDeviceDiagnosticEngine`) | JVM unit tests on isolated engine instance | `OnDeviceEngineTest`, `LearningStateTest`; state is in-memory before DAO persistence | Test pre/post state and ensure insufficient path does not update; existing integration may require additional test-only fixture | FEASIBLE for engine; repository persistence PARTIAL |
| LiteRT-LM generation | Android instrumentation/device | `NativeInferenceIsolationTest`, `OnDeviceEngineTest` | Actual model artifact and device required; never fake output | BLOCKED absent recorded device/model run |
| Formula rendering | Compose/UI instrumentation or screenshot test | `PhysicsText`, `FormulaSaveStateTest` | Device/UI runtime and explicit render assertions | PARTIAL; data logic testable, rendering unverified |

## Standalone harness proposal

No production test interface is necessary for static corpus retrieval: test code can call `KnowledgeAssetLoader.loadFromStreams`, `RagCorpus.retrieve`, `RagRetrieval.toPromptContext`, router/resolver and validator public methods using copied fixture bytes. A standalone Kotlin/JVM harness could compile only pure engine sources plus minimal Android/Gson dependencies, but because `KnowledgeAssetLoader.kt` imports Android `Context` and project classes, it must reproduce the compatible dependency/classpath and can easily diverge from the app build. Prefer existing Gradle JVM test source sets once Gradle works. A standalone harness must report its exact compiler/dependency versions and may not be represented as the app test suite.

To exercise repository sendTurn, use existing instrumentation test infrastructure with isolated Room in-memory DB/test container if already supported; inspect `LearningRepositoryConceptualFlowTest` before designing. Do not point tests at production `aiedu.db`. Do not expose private methods by changing production visibility. No production modification is justified merely to enable tests.

## Current blocker

The recorded Gradle wrapper attempts emitted no completion output and no diagnostic log was saved. The precise blocker is unknown. First determine whether Java/Gradle wrapper starts and capture stdout/stderr/status without altering project config. No test result can be inferred from stale build XML.
