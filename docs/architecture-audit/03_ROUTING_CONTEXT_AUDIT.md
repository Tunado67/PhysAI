# 03 — Routing and context audit

## Active components and call graph

```mermaid
flowchart TD
  M[sendTurn input + Room history] --> I[SocraticReplyFormatter.classifyConversationIntent / quickActionIntent]
  M --> T[ConversationTopicResolver.resolve]
  M --> P[ProblemNodeRouter.matchOrNull]
  M --> C[ConceptualQuestionHandler.isConceptualQuestion / matchRuleCard]
  I --> R[LearningRepository branch and intent policy]
  T --> R
  P --> R
  C --> R
  R --> KG[KG / RAG node selection]
  R --> S[sessionStates: active concept/problem state]
  R --> H[Room chat history]
  H --> S
  R --> X[TurnExecutionContext: constructed and copied through paths]
```

**VERIFIED** — `sendTurn` starts at `LearningRepository.kt:492`; independent intent, quick-action and prior topic extraction at `:501-509`; `ConversationTopicResolver.resolve` at `:509`; context constructed `:553`; message-history filters and contextual-follow-up reconstruction at `:583-654`; router/conceptual selection at `:682-720`; session state use/update `:747-837`.

| Component | Role / overlapping decision |
|---|---|
| `SocraticReplyFormatter` | Phrase classification of intent, quick actions, contextual follow-up, solve request and attempt eligibility. `engine/SocraticReplyFormatter.kt:35-155`. Also owns deterministic problem-specific answer logic and prompt finalization (`:461-534,559-795,811-893,957-1347`). |
| `ConversationTopicResolver` | Keyword topic extraction, topic transition and coreference resolution. `engine/ConversationTopicResolver.kt:31-123,133-327`. |
| `ProblemNodeRouter` | KG alias scoring plus hardcoded gas/magnetism special routing. `engine/ProblemNodeRouter.kt:4-118`. |
| `ConceptualQuestionHandler` | Conceptual-vs-problem mode, node/card selection, deterministic facts and fallback response. `engine/ConceptualQuestionHandler.kt:10-117,169-189`. |
| `LearningRepository` | Repeats/combines intent, active-context, conceptual, numerical-problem, quick-action, node, active-problem and branch decisions; persists history/state and retries responses. `data/LearningRepository.kt:492-837,844-1068`. |
| `OnDeviceSocraticEngine` | Tracks procedural tutoring state and builds step responses; its own session state lives in repository map. `engine/OnDeviceSocraticEngine.kt:15-70`. |

## Context ownership and leakage

Conversation history is persisted by `ChatDao` keyed by `sessionId` and loaded with all prior turns (`data/local/Daos.kt:42-51`). `sendTurn` filters/reconstructs selected history for resolving follow-ups and active numerical problems (`LearningRepository.kt:583-654`). It does not delete historical turns on topic changes. This meets “do not delete history” at persistence level.

Active learning context (`SocraticSessionState`, including active concept card/topic and previous explanations) is in `ConcurrentHashMap<String, SocraticSessionState>` inside `LearningRepository` (`:69`) and is process-memory-only. Room chat is durable, but this session map is not; on process death, some state is reconstructed heuristically from messages. Context leakage risk comes from multiple sources: generic last-turn recovery, in-memory active node, follow-up coreference and separately inferred topic, all combined in repository branches. Existing tests cover many switch sequences, but do not prove every route or process restart behavior.

`TurnExecutionContext` is feasible and already scaffolded: it models lifecycle, active/previous topic, transition, requested/classified/resolved intent, selected node, candidate/retrieved records, evidence, validation contract and provenance summary. `data/TurnExecutionContext.kt:5-53`. It should become the immutable per-turn snapshot, passed to routing/retrieval/generation/validation; it should not absorb durable history or mutable learning state.

Proposed separation:

1. **Conversation History**: append-only persisted messages grouped by session; topic switching changes retrieval window, never deletes history.
2. **Active Learning Context**: durable or explicitly reconstructable session topic, active problem, concept node, BKT node and Socratic step state; keyed by session; one owner in repository/session store.
3. **Current Turn Context**: immutable input plus resolved intent/topic/node, transition, evidence/provenance and assessment result; created once for each turn and threaded through pipeline.

Keep the user's requested node IDs/edges stable. Important source conflict: bundled graph has `THERM` rather than named `THER` as chapter code, has TH/GAS N1-N3 only, and includes MAG12_N6. Do not “fix” this as part of routing without data migration and test coverage.
