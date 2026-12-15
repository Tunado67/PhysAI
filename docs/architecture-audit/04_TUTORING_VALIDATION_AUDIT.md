# 04 — Tutoring and validation audit

## Validation and paraphrases

`TutorResponseValidator` performs sanitization, topic relevance, response intent/structure contracts, selected physics factual patterns, evidence overlap and repeated-response checks (`engine/TutorResponseValidator.kt:9-114,132-250,270-359,376-448`). This is more than output shape validation: its semantic and response-contract rules can replace model text with a fallback. It uses deterministic topic/term checks, not an independently learned semantic entailment model. A valid paraphrase lacking matched topic/evidence terms can be rejected; the reported symptom is plausible but requires fresh test result and concrete counterexample to quantify. Existing tests explicitly cover paraphrases and edge cases (`TutorResponseValidatorTest.kt`, `ValidationRegressionDatasetTest.kt`).

`TutorResponseSanitizer` removes prompt/meta/reasoning scaffolding and sets fallback provenance; tests cover this (`engine/TutorResponseSanitizer.kt`; `TutorResponseSanitizerTest.kt`). Prompt leakage check is source-level deterministic detection, not a proof against every leakage variant.

## Attempt evaluation and BKT

`StudentAttemptEvaluator` recognizes only selected First Law task shapes and uses explicit sign/arithmetic parsers (`data/StudentAttemptEvaluator.kt:6-151`). Repository-level `evaluateStudentAttempt` adds attempt eligibility and fallback checks (`LearningRepository.kt:2246-2267`; `AssessmentEligibilityTest.kt`). This is not a general numeric evaluator or model reasoning adjudicator. The repository sends its Boolean result to `OnDeviceDiagnosticEngine.processAttempt`; that engine updates BKT (`LearningRepository.kt:1828-1835`; `engine/OnDeviceDiagnosticEngine.kt:87-124,220-244`). Therefore a wrong result at eligibility/evaluator boundary can affect diagnosis and mastery. The returned types should become `CORRECT`, `INCORRECT`, `INSUFFICIENT`, with evidence and optional confidence; `INSUFFICIENT` must not update BKT.

The First Law special case includes parse/derive rules for work sign, heat sign, final numeric result and answer stage; this explains strong handling of the known 120J/−40J/80J item but constrains other problem phrasings. Inspect `engine/SocraticReplyFormatter.kt:559-795,957-1277` and `data/StudentAttemptEvaluator.kt:6-151`.

## Socratic and deterministic response behavior

Deterministic rules exist in several layers: `SocraticReplyFormatter.classifyConversationIntent`, `stepOneReply`, first-law progression/sign logic and response finalizers (`engine/SocraticReplyFormatter.kt:69-155,471-534,559-795,811-893,957-1347`); `OnDeviceSocraticEngine.step` selects tiered hints (`engine/OnDeviceSocraticEngine.kt:52-201`); `ConceptualQuestionHandler` builds rule-based facts/fallbacks and topic-specific answer validators (`engine/ConceptualQuestionHandler.kt:54-117,169-279,413-584`); `LearningRepository.enrichOfflineReply` can augment/replace generated content (`data/LearningRepository.kt:2268-2314`). Repository finalization/retry/repetition guards may replace otherwise accepted model text (`LearningRepository.kt:986-1068,1454-1500,1599-1612`).

Preserve hard safety and objective sign/arithmetic checks. Consolidate pedagogical decisions under a policy that receives turn intent, assessment state, evidence coverage and mastery. Do not let multiple post-processors independently rewrite an accepted answer; record each validation decision and reason.

## BKT

`OnDeviceDiagnosticEngine` initializes state using KG BKT metadata; performs standard Bayesian update and hint adjustment, finds prerequisite causes, keyword-classifies misconceptions and updates state for Boolean results (`engine/OnDeviceDiagnosticEngine.kt:44-124,125-218,220-244`). This is a deterministic local learner model; it should be retained, but its update boundary must consume an explicit assessment state and only update on `CORRECT`/`INCORRECT`.

## Known quality symptoms

- Repeated/incorrect Socratic hints: deterministic step rules, offline enrichment and multiple finalizers can compete; tests cover repeat guards but source alone cannot establish user-reported live frequency.
- Formula rendering: stored formula strings and `PhysicsText` render path exist; formula extraction/matching is regex/text based (`data/FormulaMatcher.kt`, `ui/components/PhysicsText.kt`). No centralized AST/MathML pipeline observed. Exact display defects need screenshot/device reproduction.
- Numeric answer diagnosis: evaluator is First Law-specific and evaluation/diagnosis is still Boolean. Coverage is not general; report exact known scenario test result in document 08.
