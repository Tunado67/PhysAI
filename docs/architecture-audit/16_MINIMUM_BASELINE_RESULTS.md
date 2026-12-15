# 16 — Minimum baseline results

## Status: BLOCKED / NOT_RUN

Static JSON/JSONL integrity validation ran successfully as a standalone read-only Python parse and is recorded in `kg_integrity_results.json`; it is not a test of Kotlin runtime retrieval.

Direct execution of production `RagCorpus.retrieve` was not completed. The function is in `KnowledgeAssetLoader.kt` and can be called from existing JVM tests, but the app class includes Android `Context`, `Gson`, and project dependencies; a harness must compile against the actual production classes/dependency versions. No standalone harness was written that simulates BM25. Do not report retrieval metrics.

## Bounded environment diagnostic

| Command | Bound/result | stdout/stderr | Exit |
|---|---|---|---|
| `java -version` | Tool returned after 10 seconds with a live session and no output; interrupted | none captured | unavailable |
| `./gradlew.bat --offline --no-daemon --console=plain testDebugUnitTest` | Earlier attempt yielded no completion; interrupted | none captured | unavailable |

Exact cause is **UNKNOWN**. No captured logs support claims about wrapper, Java, network, dependencies, compilation or tests. Version inventory from files: Gradle wrapper distribution 8.13 (`gradle/wrapper/gradle-wrapper.properties`), AGP 8.13.2 (`gradle/libs.versions.toml`). Java version could not be established. Dependency resolution and Android SDK/device availability are not established. No device run occurred.

## Required minimum coverage (all NOT_RUN)

Corpus loading; node/chapter scope filtering; BM25 ranking; top-k; existing-node resolution; unknown-node safety; empty query; duplicate evidence; retrieval output IDs. Current 40 proposed cases have no actual output. Retrieval latency, Recall@5, MRR@5, Precision@5, chapter/node accuracy and memory are **NOT MEASURED**.

## Reproduction follow-up

Run from `D:\Documents\AI Edu\AIEdu` with Java/Gradle process available, capture command start/end timestamps, stdout/stderr and exit code to an audit-only log, then run the named JVM test task. If it fails, preserve the failure output. Only then run production retrieval via the existing JVM test support and reviewed labels. No project configuration change is part of this report.
