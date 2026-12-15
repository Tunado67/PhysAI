# 13 — Regression test quality review

## Method and limitation

Reviewed all 40 rows in `regression_test_cases.json`. This was a static wording and ID check, not expert physics review and not execution. Rows use generated expected-node mappings and empty actual results. No retrieval metrics were calculated. Since questions do not include explicit expert-approved expected document IDs and some chapter content spans multiple concepts, **all 40 need expert review before serving as gold retrieval labels**.

## Per-case status

| Test IDs | Status | Reason |
|---|---|---|
| `THER_001..THER_010` | NEEDS_EXPERT_REVIEW | Broad chapter-level prompts cover first-law and thermal concepts but currently map mechanically to `TH12_N1..N3`; expected node mapping by ordinal is not justified and can be wrong. Follow-up question lacks preceding turn in case record. |
| `GAS_001..GAS_010` | NEEDS_EXPERT_REVIEW | Similar issue: ordinal node assignment is not concept-grounded; several formula/condition questions need specific process context; no turn history for contextual items. |
| `MAG_001..MAG_010` | NEEDS_EXPERT_REVIEW | Questions span left/right hand rules, force, flux and induction; mechanically assigned nodes are not reviewed. Rule terminology and concept distinctions need physics review. |
| `NUC_001..NUC_010` | NEEDS_EXPERT_REVIEW | Questions span decay, half-life, activity, mass defect, binding energy and isotope terminology; expected nodes assigned mechanically and not validated. |

No rows are marked READY_FOR_EXECUTION because no label set has been manually validated. None is marked INVALID based solely on wording; some are underspecified as standalone retrieval turns and their required context is omitted, so their current expected behavior is not objectively scoreable. Actual runtime fields stay empty and all results remain `NOT_RUN`.

## Required improvements before scoring

1. Physics reviewer assigns relevant node/record IDs and documents intent, allowing multiple valid records where appropriate.
2. Conversation cases store explicit ordered turns and expected topic/node at each turn, not a single isolated question.
3. Specify relevance at evidence level; lexical overlap alone does not qualify.
4. Define answer rubric and correct sign/unit conventions independently of model output.
5. Freeze evaluation fixture version and review record before invoking retrieval.

No test case or source behavior was changed as part of this review.
