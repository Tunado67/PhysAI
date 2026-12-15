# 06 — Dependencies and risks

## Declared app dependencies

Versions below are from `gradle/libs.versions.toml`; declaration/use is visible in `app/build.gradle.kts:37-68`. This is an inventory, not a fresh vulnerability or maintenance review.

| Group | Declared version | Use / audit note |
|---|---:|---|
| Android Gradle Plugin | 8.13.2 | Android build plugin. |
| Kotlin / KSP | 2.4.21 / 2.3.15 | Kotlin compilation and Room code generation. |
| Core KTX | 1.18.0 | Android core APIs. |
| Lifecycle / Activity Compose | 2.10.0 / 1.13.0 | ViewModel/lifecycle and Compose activity. |
| Compose BOM | 2024.09.00 | UI toolkit version alignment; note BOM vintage relative to current compile SDK. |
| Room | 2.7.1 | Local persistence, FTS4. |
| DataStore | 1.1.7 | Local preferences. |
| Retrofit / Gson converter | 2.11.0 | BYOK HTTP client. |
| OkHttp logging | 4.12.0 | HTTP logging interceptor. |
| Security Crypto | 1.1.0-alpha06 | Encrypted SharedPreferences; fallback path exists. |
| ML Kit Text Recognition | 16.0.1 | Image OCR; document extraction is not implemented. |
| LiteRT-LM Android | 0.20.1 | On-device inference engine. |
| JUnit / coroutines-test | 4.13.2 / 1.10.2 | JVM tests. |
| AndroidX Test JUnit / Espresso | 1.3.0 / 3.7.0 | Instrumentation tests. |

No PDF, DOCX, HTML extraction, WorkManager, or embedding dependency is declared. SAF uses framework APIs. No dependency/license/maintenance recommendation for ingestion should be treated as approved without current compatibility verification.

## Priority risks

1. **Graph contract mismatch — HIGH, VERIFIED.** Request names TH/GAS nodes N1-N5; bundled asset has THERM chapter and only N1-N3 for TH/GAS; MAG includes N6. Renaming/dropping node IDs or prerequisites can corrupt Room mastery/error/session references and RAG cross references. Reconcile inventory before any refactor; preserve exact source IDs/edges.
2. **Parallel routing authorities — HIGH, VERIFIED.** Intent, topic, node and mode can be independently determined in Socratic formatter, topic resolver, node router, conceptual handler and repository. Conflicting chapter decisions can select the wrong active problem/retrieval evidence.
3. **Current TurnExecutionContext is partial — HIGH, VERIFIED.** It is constructed but decisions/evidence continue in parallel locals and copies; some behavior is outside this context.
4. **Boolean attempt state — HIGH, VERIFIED.** Assessment result can update BKT without an explicit insufficient state; evaluator scope is narrow and diagnosis uses keyword categories.
5. **Provenance — HIGH, VERIFIED.** No verified textbook page source in current corpus; citation/page claims must be disallowed unless provenance is actually available.
6. **Ingestion schema without producer — HIGH, VERIFIED.** Room entities and FTS exist, but no import pipeline/DAO consumer in production.
7. **Local model identity and HTTP 401 — MEDIUM / PARTIALLY VERIFIED.** Source supports user/catalog models via download/import and BYOK. 401 for particular Hugging Face artifacts cannot be confirmed without checking current URLs, access controls, redirects, tokens and runtime download logs. Do not infer model runtime failure from catalog strings alone.
8. **Runtime/testing on hardware — MEDIUM, NOT VERIFIED.** No fresh instrumented device test was run; streaming is absent from current interface; no latency/RAM evidence is available.
9. **Session state durability — MEDIUM, VERIFIED.** Chat history is persisted; Socratic active context is process-memory map and can be reconstructed heuristically, not restored as one durable state object.
10. **Formula display — MEDIUM, PARTIALLY VERIFIED.** Formula references and a rendering component exist, but no unified math rendering model. Reproduce UI defects before defining fix.

## Preserve

- Bundled KG nodes, IDs, prerequisites, misconception mappings, BKT values and asset validation.
- Bundled rule cards/question examples and the current lexical retrieval route until a unified adapter demonstrates parity.
- Room migration history and student data; never regenerate or delete indexes automatically.
- Local LiteRT-LM lifecycle/memory checks, offline fallbacks, BYOK isolation, sanitization and prompt-leak guards.
- Existing session history and tested core first-law sign/arithmetic stages; refactor via regression parity.
- Room imported-document/chunk schema and FTS if its intended semantics pass design review; do not mistake these for a functioning importer.
