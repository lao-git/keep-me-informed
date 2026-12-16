# ADR-0003: Hybrid review engine with a fixed relevance/impact rubric

**Date**: 2026-12-16
**Status**: accepted
**Deciders**: lao-git (goal), lead agent (v1 rubric and defaults)

## Context

Each article needs a review covering **category**, **subject(s)**, **relevance** and
**impact**. The reader has not supplied a detailed scoring rubric, and no hosted LLM
credentials are present in the environment. The app still needs to be useful on first
run, testable offline, and upgradeable to nuanced AI judgment later. "Relevance" only has
meaning relative to the reader, so the system needs an explicit interest profile; "impact"
must not be confused with sentiment, popularity or market direction.

## Decision

Define one rubric and two interchangeable engines:

- **Category**: one of ten fixed categories.
- **Subjects**: 1–5 specific topics/entities, primary first.
- **Relevance** 0–100: fit to the current interest profile.
- **Impact** 0–100: severity and breadth of consequences (not sentiment or popularity).
- **Priority**: `round(0.5 × relevance + 0.5 × impact)`, used for default ranking.
- **Review summary** plus **relevance rationale** and **impact rationale**.

A deterministic **heuristic baseline** (keyword/token matching and consequence signals)
works with no API key. An optional **OpenAI-compatible LLM** adapter uses the same rubric
through a structured JSON prompt. `auto` mode uses the LLM when configured and falls
back to the heuristic on failure, recording `heuristic-fallback`; `llm` mode fails fast
if unconfigured and reports failed reviews instead of falling back. The interest profile is
stored in the database; saving a changed profile re-reviews existing articles so relevance
stays coherent. Each article keeps only its **current** review.

## Alternatives Considered

### Alternative 1: LLM-only reviews
- **Pros**: Best nuance; least heuristic tuning.
- **Cons**: Unusable without a key; per-article cost; non-deterministic; harder offline
  tests; external dependency for every review.
- **Why not**: The project must start with zero credentials and stay testable. The LLM is
  an upgrade, not a prerequisite.

### Alternative 2: Heuristic-only reviews
- **Pros**: Free, deterministic, fast, fully offline.
- **Cons**: Keyword matching misses paraphrase, context and subtle consequence; subject
  and category labels are approximate; readers may over-trust numeric scores.
- **Why not**: Useful as a baseline, but not the final quality bar for "reviewing" news.

### Alternative 3: Human-curated reviews or a hosted classification API
- **Pros**: Highest editorial control, or turnkey labels.
- **Cons**: Manual work does not scale; a hosted classifier adds another vendor, key and
  taxonomy and still would not explain relevance to the reader's profile.
- **Why not**: Neither fits an automated personal briefing app in v1.

### Alternative 4: Store full review history
- **Pros**: Auditable score changes after profile edits or model upgrades.
- **Cons**: More schema, API and UI surface for a local reader who mainly wants the current
  briefing.
- **Why not**: Deferred; the current review is enough for v1 and the review row is easy to
  version later.

## Consequences

### Positive
- App works immediately without credentials; same display and API for both engines.
- Heuristic scores are deterministic and unit-testable; engine and model are always stored.
- Prompt and parser share one rubric, and invalid LLM output is rejected rather than
  silently shown.
- Re-review on profile change keeps relevance consistent with the reader's stated interests.
- Swapping in another OpenAI-compatible endpoint (hosted or local Ollama) requires only
  configuration.

### Negative
- Heuristic scores are an approximation and are labelled as a baseline in the UI.
- LLM reviews are non-deterministic and may vary by model; cost and latency scale with the
  number of articles and re-reviews.
- Saving a changed profile while an LLM is configured can issue one LLM call per stored
  article before returning.
- No review history; a failed re-review keeps the previous review and logs/counts the
  failure, but the reason is not persisted per article.

### Risks
- **Over-trust in scores**: the UI shows rationales, engine badges and numeric labels, and
  the README describes the rubric as heuristic/AI judgment, not fact.
- **Prompt injection / malicious feeds**: prompts delimit article text and instruct the
  model to ignore embedded instructions; there are no tools or side effects; output is
  validated against the schema; dashboard rendering is text-only under CSP.
- **Data leaving the machine**: when an LLM endpoint is configured, article titles and
  excerpts and the interest profile are sent to that endpoint. The README calls this out;
  keys come from environment variables and are never committed or logged.
- **Scoring drift after profile edits in `llm` mode**: if re-review fails, old reviews
  remain with their prior relevance; the profile update response reports failures so the
  reader can retry.
