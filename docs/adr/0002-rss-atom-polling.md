# ADR-0002: Poll RSS/Atom feeds rather than consume a hosted news API

**Date**: 2026-12-16
**Status**: accepted
**Deciders**: lao-git (product direction), lead agent (v1 implementation defaults)

## Context

The reader wants the app to "go to or listen to some news feed" and review what it finds.
Version 1 should work immediately without a paid API key or news-provider account, should
let the reader choose sources, and should be safe when consuming untrusted feed content.
"Listen" could mean real-time streaming, periodic polling, or a manual refresh.

## Decision

Watch user-configurable **RSS/Atom feeds** by **polling** every 15 minutes by default,
with a manual **Fetch now** action and an initial refresh shortly after startup. Seed
five working feeds (BBC News, NPR, Ars Technica, Hacker News, Al Jazeera), allow adding
and removing feeds in the dashboard/API, isolate per-feed failures, deduplicate articles
by a stable key, and treat every feed as untrusted input.

## Alternatives Considered

### Alternative 1: Hosted news API (NewsAPI, GNews, etc.)
- **Pros**: Cleaner JSON, built-in categorization, broad coverage.
- **Cons**: Requires an API key; free tiers have quotas and delays; terms restrict
  redistribution; ties the app to a vendor's taxonomy.
- **Why not**: RSS/Atom is free, open, source-selectable and sufficient for a local reader;
  it also keeps the review judgment in our own rubric rather than a vendor's labels.

### Alternative 2: Real-time push / streaming ingestion
- **Pros**: Lower latency; feels like "listening" continuously.
- **Cons**: Most news publishers do not expose push feeds; would require vendor streaming
  APIs, webhooks or websockets plus reconnect logic; a 15-minute polling delay is
  acceptable for a personal briefing.
- **Why not**: The complexity does not pay for itself at v1. Polling is the practical
  realization of "listening" to RSS/Atom.

### Alternative 3: Scrape publisher pages directly
- **Pros**: No feed dependency; access to full article text.
- **Cons**: Fragile HTML parsing, paywalls, robots/terms concerns, heavier network use.
- **Why not**: RSS/Atom is a publisher-supported interface and gives title, link, time and
  excerpt reliably.

## Consequences

### Positive
- No external API credentials are required to get a working feed.
- Readers control their sources; adding a feed is a name and a URL.
- Failure isolation and deduplication keep the feed usable when a publisher changes or
  goes down.
- Feed content is reduced to plain text before storage and rendering.

### Negative
- Refresh latency is up to one polling interval (15 minutes by default).
- RSS/Atom feeds vary in quality: missing dates, HTML in descriptions, truncated excerpts.
- Some publishers rate-limit or block feed clients; a feed can fail without breaking the
  rest.

### Risks
- **Untrusted XML / XXE**: parse with DOCTYPE and external entities disallowed, cap body
  size and enforce timeouts.
- **Prompt injection via feed text**: article text is passed to the LLM as untrusted data
  with explicit instructions to ignore embedded instructions; output is schema-validated
  and never executed. The app has no tool-calling agent loop.
- **Cross-site scripting via feed text**: HTML is stripped on ingestion and the dashboard
  renders every API string as text with a strict Content-Security-Policy.
- **SSRF / local network access**: the app binds to localhost by default and only allows
  http(s) feed URLs; exposing it to untrusted users would require an allowlist and auth.
