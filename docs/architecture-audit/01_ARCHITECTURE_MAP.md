# 01 — Architecture map

Status labels: **VERIFIED** = source inspected; **PARTIALLY VERIFIED** = only a portion of runtime behavior could be exercised; **NOT IMPLEMENTED** = no production implementation found.

## Scope and high-level shape

The Android project is a single `:app` module using Kotlin, Jetpack Compose, Room, DataStore, Retrofit/OkHttp and LiteRT-LM. The UI routes through `AppViewModel` to `LearningRepository`; the repository owns the multi-branch tutoring orchestration. Knowledge graph and RAG corpus are bundled JSON/JSONL assets loaded and cached in-process. Student messages, mastery, errors, and imported-knowledge schema live in Room. **VERIFIED** — `AIEdu/app/build.gradle.kts:1-70`, `app/src/main/java/com/github/aiedu/ui/AppViewModel.kt`, `app/src/main/java/com/github/aiedu/data/AppContainer.kt:19-54`.

The user request describes a local Qwen3.5-2B configuration. The source implements configurable `.litertlm` model loading, but the inspected source does not verify the actual model file/name or that it is Qwen3.5-2B on a device. Model catalog entries and user-imported model path drive selection. **PARTIALLY VERIFIED** — `app/src/main/java/com/github/aiedu/data/engine/OnDeviceSmallLlm.kt:42-47,127-170`; `app/src/main/java/com/github/aiedu/data/offline/OfflineModelCatalog.kt`; `app/src/main/assets/offline_model_catalog.json`.

## Runtime call graph

```mermaid
flowchart TD
  UI[ChatScreen / quick actions] --> VM[AppViewModel]
  VM --> REPO[LearningRepository.sendTurn]
  REPO --> HIST[Room session history + in-memory session state]
  REPO --> INTENT[SocraticReplyFormatter intent / quick-action rules]
  REPO --> TOPIC[ConversationTopicResolver]
  REPO --> NODE[ProblemNodeRouter / KG lookup / ConceptualQuestionHandler]
  NODE --> BRANCH{conceptual, problem, follow-up, quick action}
  BRANCH --> RET[RagCorpus.retrieve]
  RET --> EVID[RagRetrieval.toPromptContext]
  EVID --> PROMPT[SmallLlmPromptBuilder / handler prompt]
  PROMPT --> POLICY[local-first and BYOK policy]
  POLICY --> LOCAL[OnDeviceSmallLlm / LiteRT-LM]
  POLICY --> API[ByokLlmClient]
  LOCAL --> SAN[Sanitizer / validator / response finalizers]
  API --> SAN
  BRANCH --> ASSESS[StudentAttemptEvaluator + diagnostic engine]
  ASSESS --> BKT[OnDeviceDiagnosticEngine BKT]
  SAN --> STORE[Room chat, errors, mastery, diagnostics]
```

**VERIFIED** — entry point and branching: `app/src/main/java/com/github/aiedu/data/LearningRepository.kt:492-720`; model generation: `:209-470`; retrieval/evidence and generation branches: `:844-1068`, `:1171-1212`, `:1572-1612`, `:1828-1949`; persistence branches: `:1091-1150`, `:1500-1543`, `:1766-1803`, `:2157-2196`.

This is the **observed runtime call graph from production source**, not a target architecture. Branches are shown at the actual component boundary; there is no single linear route because conceptual questions, active numerical problems, student attempts and quick actions take different repository paths. In particular, `LearningRepository.sendTurn` invokes retrieval in several branches and performs response validation/finalization there; the diagram's `BRANCH` node represents those branches, not a separate class.

## Component responsibilities

| Area | Responsibility and evidence |
|---|---|
| UI | `ChatScreen` collects state and sends user turns; `AppViewModel` translates UI events into repository requests. See `app/src/main/java/com/github/aiedu/ui/ChatScreen.kt` and `ui/AppViewModel.kt` (send-turn call sites). |
| Composition | `AppContainer` singleton caches Room and parsed assets and creates settings/API client. `data/AppContainer.kt:19-54`. |
| Orchestration | `LearningRepository` resolves history, intent/topic, node, mode and turn branch; it also owns most response composition and persistence. `data/LearningRepository.kt:56-69,492-720`. |
| Model runtime | `OnDeviceSmallLlm` checks memory, imports `.litertlm`, initializes CPU `Engine`, sends prompt in a new conversation, closes/reuses engine by path and unloads on request. `engine/OnDeviceSmallLlm.kt:42-73,75-125,127-275`. |
| Prompting and policies | `SmallLlmPromptBuilder`, `ConceptualQuestionHandler`, local-first policy and BYOK client construct different prompts/routes. `engine/SmallLlmPromptBuilder.kt`; `engine/LocalFirstTutoringPolicy.kt`; `data/remote/ByokLlmClient.kt`. |
| Knowledge | `KnowledgeAssetLoader` parses and validates bundled KG and JSONL; `RagCorpus` computes in-memory BM25 candidates. `engine/KnowledgeAssetLoader.kt:104-216,312-486`. |
| Learning state | `OnDeviceSocraticEngine` holds deterministic conversational step state; `OnDeviceDiagnosticEngine` computes diagnosis and BKT; repository writes Room state. `engine/OnDeviceSocraticEngine.kt:15-70`; `engine/OnDeviceDiagnosticEngine.kt:44-244`. |
| Persistence | Room database `aiedu.db`; Preferences DataStore holds active session ID and model settings; encrypted SharedPreferences stores BYOK credentials (with fallback behavior). `data/AppContainer.kt:26-51`; `data/local/PreferencesStore.kt`; `data/local/SecureSettings.kt`. |

## Key evidence / risks

- **VERIFIED**: `TurnExecutionContext` exists and records lifecycle, transition, topics, intent, selected node, retrieval IDs/evidence and validation contract (`data/TurnExecutionContext.kt:5-53`). `sendTurn` creates it at `LearningRepository.kt:553`, but execution also passes individual values and multiple later branches copy/update only subsets. It is a partial shared contract, not yet the sole owner of decisions/state.
- **VERIFIED**: `InferenceArchitecture.kt` contains provider/result/health policy types; `rg` call-site inspection did not find it on the production `LearningRepository` route. Treat as unused design code, not an active fallback mechanism.
- **PARTIALLY VERIFIED**: LiteRT generation is serialized by a mutex and dispatched to IO, with a 90-second timeout, diagnostic logging and engine cleanup on error. Device memory, model startup, token streaming and performance were not measured. `OnDeviceSmallLlm.kt:127-275` returns one final string; no streaming API appears in this runtime interface (`:33-40`).
- **VERIFIED**: the request's chapter ID assumptions conflict with the checked-in graph. Current asset has 17 nodes: `THERM` 3 (`TH12_N1..N3`), `GAS` 3 (`GAS12_N1..N3`), `MAG` 6 (`MAG12_N1..N6`), `NUC` 5 (`NUC12_N1..N5`). `MAG12_N6` is an established ID in this asset. Source: `app/src/main/assets/knowledge_graph_vatli12.json`; parsing/validation: `engine/KnowledgeAssetLoader.kt:428-469`. Do not rename, synthesize or drop IDs/edges without reconciling the requested ID inventory against this source.

## Flow summary

Input is persisted/read by session, classified using independent phrase/keyword helpers, routed through one of several conceptual/problem/follow-up paths, retrieved against a node-scoped bundled corpus, prompted to local LiteRT-LM or BYOK (policy and configuration dependent), passed through sanitizer/validator and tutoring post-processors, then saved with selected metadata to Room. **VERIFIED** at source level; end-to-end model/device behavior is **PARTIALLY VERIFIED** pending fresh execution on hardware.
