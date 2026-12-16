# Keep Me Informed

A personal news briefing that does the reading triage for you. It watches the RSS/Atom
feeds you choose, reviews every new story for **category**, **subject(s)**, **relevance**
and **impact**, and ranks the result against your interests in a single editorial
dashboard.

- **Java 21**, **Spring Boot 4**, **Maven**, **H2** file database, **Flyway** migrations.
- Works with **no API keys**: a deterministic heuristic reviews stories out of the box.
- Optional **OpenAI-compatible LLM** review (hosted OpenAI, a local Ollama, or any
  compatible endpoint) using the same rubric and output contract.
- REST API + browser dashboard, both served by the same process and bound to localhost.

![Keep Me Informed dashboard](docs/screenshots/dashboard.png)

| Expanded "Why these scores" | Mobile |
| --- | --- |
| ![Expanded rationale panel](docs/screenshots/dashboard-why.png) | ![Mobile dashboard](docs/screenshots/dashboard-mobile.png) |

*Screenshots captured from a live run against real feeds on 2026-12-16 (heuristic baseline).*

> **Status:** v1 MVP. See [issue #1](https://github.com/lao-git/keep-me-informed/issues/1)
> for the specification and acceptance criteria.

## Quick start

Prerequisites: JDK 21 and network access to the news feeds. Nothing else — Maven is
wrapped, and the database is embedded.

```bash
./mvnw spring-boot:run
```

Open <http://127.0.0.1:8080>. On first launch the app creates `data/keep-me-informed.mv.db`,
seeds the default feeds and interest profile, and refreshes feeds shortly after startup
(you can also click **Fetch now**). The scheduler then refreshes every 15 minutes.

> **Sandboxed shells with a read-only home directory:** prefix Maven commands with
> `MAVEN_USER_HOME="$PWD/.m2"` (for example
> `MAVEN_USER_HOME="$PWD/.m2" ./mvnw spring-boot:run`). The project keeps its dependency
> cache in `.m2/repository` (see `.mvn/maven.config`); only the Maven wrapper distribution
> and the default local repository location otherwise live under `$HOME`.

Run the tests and build the jar:

```bash
./mvnw verify
./mvnw -DskipTests package
java -jar target/keep-me-informed-0.0.1-SNAPSHOT.jar
```

Reset local data by stopping the app and deleting the `data/` directory; the next launch
re-seeds the defaults.

## What you get

### Dashboard

- Ranked review cards ordered by **priority** (or relevance, impact or newest first).
- Each card shows the category, source, publication time, review summary, clickable subject
  tags, numeric relevance/impact scores with rationales, and which engine produced the
  review.
- Search across titles, excerpts, sources, subjects and review summaries; filter by
  category or by clicking a subject; clear all filters.
- Edit your **interest profile** in the sidebar. Saving a changed profile re-reviews
  existing stories so relevance reflects the new interests.
- Manage **feeds** (add, remove, see last fetch status), trigger **Fetch now** and
  **Re-review**, and see a summary of every run.
- Designed for keyboard and screen-reader use, responsive from phone to wide desktop,
  with strict CSP, text-only rendering of untrusted content, and no third-party assets.

### Review rubric

| Field | Meaning | Scale |
| --- | --- | --- |
| **Category** | Broad domain: `WORLD`, `POLITICS`, `BUSINESS`, `TECHNOLOGY`, `SCIENCE`, `HEALTH`, `CLIMATE`, `CULTURE`, `SPORTS`, `OTHER` | exactly one |
| **Subjects** | Specific topics or entities, primary first | 1–5 |
| **Relevance** | Fit to your current interest profile | integer 0–100 |
| **Impact** | Severity and breadth of consequences (not sentiment or popularity) | integer 0–100 |
| **Priority** | `round(0.5 × relevance + 0.5 × impact)` | integer 0–100 |
| **Review summary** | Short neutral takeaway | text |
| **Rationales** | Why the relevance and impact scores were given | text |

The full vocabulary is in [GLOSSARY.md](GLOSSARY.md).

### Review engines

The app chooses an engine at review time and records which one produced each review:

| Mode (`kmi.review.mode`) | Behaviour |
| --- | --- |
| `auto` (default) | Use the LLM when `base-url` and `model` are configured; otherwise use the heuristic baseline. If an LLM call fails, fall back to the heuristic and mark the review `heuristic-fallback`. |
| `heuristic` | Always use the deterministic heuristic baseline, even if an LLM is configured. |
| `llm` | Always use the LLM. The app fails fast at startup if no endpoint/model is configured; review failures are reported and retried on the next review pass — never silently replaced. |

- **Heuristic baseline** (`heuristic`): deterministic token/keyword analysis of the title
  and excerpt against category lexicons, your interest tokens and consequence/breadth
  signals. It is free, offline and unit-tested; it is an approximation, not semantic
  understanding, and the UI labels it as a baseline. In brief:
  - **Relevance:** for each interest (plus a small fixed alias table such as `AI` for
    "Artificial Intelligence"), `fit = (2·title tokens + 1·excerpt-only tokens) /
    (2·interest tokens)`; then `round(100 × (0.75 × best fit + 0.25 × min(1, other fits)))`.
    One fully matched interest scores 75; two score 100; unrelated scores 0.
  - **Impact:** category baseline (e.g. WORLD 36, TECHNOLOGY 28, SPORTS 16) plus capped
    consequence signals (war, killed, sanctions, breach, election, regulation, …; full
    weight in the title, half in the excerpt) and breadth signals (global, nationwide,
    millions, …); clamped to 0–100.
  - **Category:** weighted keyword score, title matches ×3 an excerpt match; highest wins
    (minimum score 2), otherwise `OTHER`.
  - **Subjects:** matched interests → proper nouns/acronyms from the title → category label
    as fallback; up to 5.
  The full formulas and lexicons live in `HeuristicReviewEngine` and `HeuristicLexicon`.
- **LLM review** (`llm`): an OpenAI-compatible `POST {base-url}/chat/completions` call with
  a strict JSON schema and the same rubric. The prompt includes your interest profile,
  the article title/source/time/excerpt, the category list and scoring anchors, and
  explicitly treats article text as untrusted data. Output is validated and bounded before
  it is stored; malformed output or HTTP failures count as failed reviews.
- **Heuristic fallback** (`heuristic-fallback`): the baseline result stored after an LLM
  failure in `auto` mode. The model field is empty and the engine badge says so.

Each article keeps only its **current** review (review history is out of scope for v1).
In `llm` mode, re-reviewing a previously reviewed article keeps the old review if the new
attempt fails. In `auto` mode an LLM failure is a successful heuristic-fallback review and
replaces the old review, with the engine recorded as `heuristic-fallback`.

### Interest profile and relevance

Relevance is defined relative to your **interest profile** — a persisted list of 1–20
interests (max 60 characters each), seeded from `kmi.profile.interests` on first run and
editable in the dashboard or via `PUT /api/profile`. Saving a changed list re-reviews all
stored articles before returning. In `auto`/`llm` modes that means one LLM call per stored
article, so expect latency and cost; failures are reported in the response and existing
reviews are kept.

### Feeds and ingestion

- Default feeds: BBC News, NPR News, Ars Technica, Hacker News and Al Jazeera. They are
  seeded once on first launch; deleting them in the dashboard is permanent (they are not
  recreated on restart). Edit the seed list in `application.yml` before first launch or
  add feeds in the UI/API.
- A **refresh** fetches active feeds, saves new articles as `PENDING`, then reviews all
  pending/failed articles. It runs on the configured interval and on **Fetch now**.
- Each feed fetch has connect/request timeouts, a 5 MiB body cap, is http(s)-only and only
  accepts 2xx responses. One failing feed never aborts the run; its status and message are
  shown in the sidebar and the run summary lists failures.
- RSS 2.0 and Atom are parsed with Rome; DOCTYPE/external entities are disallowed, HTML is
  stripped to plain text, and at most `kmi.ingestion.max-items-per-feed` items per feed
  (default 25) are read.
- **Deduplication:** an article's key is a SHA-256 of its normalized link (tracking
  parameters stripped), falling back to feed + item identity/title/time. Re-fetching never
  creates duplicates. The same link arriving from two feeds is stored once.

## Configuration

Configuration lives in [`src/main/resources/application.yml`](src/main/resources/application.yml)
and can be overridden with environment variables (relaxed binding). The important knobs:

| Setting | Env override | Default | Notes |
| --- | --- | --- | --- |
| `server.address` | `KMI_SERVER_ADDRESS` | `127.0.0.1` | Keep local unless you add auth |
| `server.port` | `KMI_SERVER_PORT` | `8080` | |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | `jdbc:h2:file:./data/keep-me-informed;DB_CLOSE_ON_EXIT=FALSE` | H2 file DB |
| `kmi.review.mode` | `KMI_REVIEW_MODE` | `auto` | `auto`, `heuristic`, `llm` |
| `kmi.llm.base-url` | `KMI_LLM_BASE_URL` | empty | e.g. `https://api.openai.com/v1` or `http://127.0.0.1:11434/v1` |
| `kmi.llm.model` | `KMI_LLM_MODEL` | empty | model id supported by your endpoint |
| `kmi.llm.api-key` | `KMI_LLM_API_KEY` | empty | optional for local endpoints; never commit |
| `kmi.llm.timeout` | — | `45s` | connect/request timeout for LLM calls |
| `kmi.ingestion.scheduling-enabled` | `KMI_INGESTION_SCHEDULING_ENABLED` | `true` | disable for manual-only runs/tests |
| `kmi.ingestion.poll-interval` | — | `15m` | refresh interval |
| `kmi.ingestion.initial-delay` | — | `5s` | first scheduled refresh |
| `kmi.ingestion.max-items-per-feed` | — | `25` | 1–100 |
| `kmi.ingestion.connect-timeout` / `request-timeout` | — | `10s` / `20s` | feed HTTP bounds |
| `kmi.profile.interests` | — | Artificial Intelligence, Software Engineering, Technology Policy, World Affairs, Business and Markets, Science and Health | seed profile, only used on first run |
| `kmi.ingestion.feeds` | — | five feeds | seed feeds, only used on first run |

The profile and feed list are edited in the app after seeding. To change the seeds for a
fresh installation, edit the YAML (or start with a fresh `data/` directory). Every
`kmi.*` key also honours relaxed-binding environment variables (for example
`KMI_INGESTION_POLL_INTERVAL=30m`, `KMI_INGESTION_MAX_ITEMS_PER_FEED=10`,
`KMI_LLM_TIMEOUT=30s`), even where the table shows `—`.

Invalid configuration fails at startup with a readable validation message: empty or
overlong interests, a non-http(s) feed URL, a malformed LLM base URL, non-positive
durations/timeouts, an unknown review mode, or `llm` mode without a base URL and model.

### Enabling LLM review

OpenAI or any OpenAI-compatible API:

```bash
export KMI_LLM_BASE_URL="https://api.openai.com/v1"
export KMI_LLM_API_KEY="<your-key>"
export KMI_LLM_MODEL="<model-id-supported-by-your-account>"
./mvnw spring-boot:run
```

Local Ollama (no API key needed; base URL includes `/v1`):

```bash
export KMI_LLM_BASE_URL="http://127.0.0.1:11434/v1"
export KMI_LLM_MODEL="llama3.1"
./mvnw spring-boot:run
```

- `auto` uses the LLM when base URL and model are set; if the endpoint is down or returns
  invalid output, the review falls back to the heuristic and is marked
  `heuristic-fallback`.
- To force strict AI-only behavior, set `KMI_REVIEW_MODE=llm`. Startup then requires base
  URL and model; review failures are counted as failed and retried on the next review pass.
- The app sends the article title, source, publication time, excerpt and your interests to
  the configured endpoint. Nothing is sent to any LLM unless you configure one.
- The API key is read from the environment and is not logged, persisted, or written to the
  repository.

## API reference

All endpoints are under `http://127.0.0.1:8080`. Errors use
`{"code":"machine_readable","message":"Human readable explanation"}` with 400/404/409/405/500.
The API is unauthenticated and intended for localhost use.

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/meta` | Active review engine, category vocabulary, input limits |
| GET | `/api/profile` | Current interest profile |
| PUT | `/api/profile` | Replace interests (`{"interests":["..."]}`); re-reviews when changed |
| GET | `/api/feeds` | List feeds with last fetch status |
| POST | `/api/feeds` | Add a feed (`{"name":"...","url":"https://..."}`, 201) |
| DELETE | `/api/feeds/{id}` | Remove a feed and its articles (204) |
| POST | `/api/ingestion/run` | Fetch active feeds, then review pending articles (409 if busy) |
| POST | `/api/reviews/rerun` | Re-review every stored article |
| GET | `/api/articles` | Reviewed articles with filters, sorting and pagination |
| GET | `/api/articles/{id}` | One reviewed article (404 if missing/unreviewed) |
| GET | `/actuator/health` | Health check |
| GET | `/` | Dashboard |

`GET /api/articles` query parameters: `category`, `subject` (exact, case-insensitive),
`q` (text search), `sort` = `priority` (default) | `relevance` | `impact` | `newest`,
`page` (0-based, default 0), `limit` (1–100, default 30). Only reviewed articles are
returned. Response shape:

```json
{
  "items": [
    {
      "id": 1,
      "feedId": 1,
      "title": "EU agrees AI Act enforcement plan",
      "url": "https://example.com/story",
      "source": "BBC News",
      "author": null,
      "publishedAt": "2026-12-16T09:30:00Z",
      "fetchedAt": "2026-12-16T10:00:00Z",
      "category": "TECHNOLOGY",
      "subjects": ["Artificial Intelligence", "European Union"],
      "relevance": 82,
      "impact": 74,
      "priority": 78,
      "summary": "Review summary…",
      "relevanceRationale": "Why this matches your interests…",
      "impactRationale": "Why this is consequential…",
      "engine": "heuristic",
      "model": null,
      "reviewedAt": "2026-12-16T10:00:02Z"
    }
  ],
  "total": 42,
  "page": 0,
  "limit": 30,
  "hasMore": true
}
```

Example calls:

```bash
# Bootstrap info (engine, categories, limits)
curl -s http://127.0.0.1:8080/api/meta | jq

# Fetch feeds now and review what is pending
curl -s -X POST http://127.0.0.1:8080/api/ingestion/run | jq

# Top five stories by priority
curl -s 'http://127.0.0.1:8080/api/articles?sort=priority&limit=5' \
  | jq '.items[] | {title, category, relevance, impact, priority, subjects}'

# Search and filter
curl -s 'http://127.0.0.1:8080/api/articles?category=TECHNOLOGY&q=ai&sort=impact' | jq '.total'

# Add a feed, then fetch
curl -s -X POST http://127.0.0.1:8080/api/feeds \
  -H 'Content-Type: application/json' \
  -d '{"name":"BBC Technology","url":"https://feeds.bbci.co.uk/news/technology/rss.xml"}' | jq

# Change interests (reviews existing stories)
curl -s -X PUT http://127.0.0.1:8080/api/profile \
  -H 'Content-Type: application/json' \
  -d '{"interests":["artificial intelligence","space exploration","climate policy"]}' | jq

# Re-review all stored stories
curl -s -X POST http://127.0.0.1:8080/api/reviews/rerun | jq
```

More detail: **Run responses** contain `ingestion` (`feedsAttempted`, `feedsSucceeded`,
`feedsFailed`, `itemsFetched`, `newArticles`, `failures[]`) and `review`
(`attempted`, `reviewed`, `failed`, `fallbackUsed`). A profile update returns
`{"profile":{...},"changed":true,"review":{...}}`. A feed response includes `id`, `name`,
`url`, `active`, `createdAt`, `lastFetchedAt`, `lastFetchStatus` (`ok`/`error`/null) and
`lastFetchMessage`.

## Project structure

```text
src/main/java/io/github/laogit/keepmeinformed/
  domain/       Category, review state and engine enums
  config/       KmiProperties, Clock and TaskScheduler beans
  feed/         Feed entity, repository, service and API
  ingestion/    HTTP fetch, Rome RSS/Atom parsing, dedupe, feed ingestion
  review/       Heuristic engine, LLM engine, router, review service and API
  article/      Article entity/repository, query service and API
  profile/      Interest profile entity, service and API
  pipeline/     Refresh orchestration, scheduler and ingestion endpoint
  web/          Meta endpoint, security headers and error handling
  seed/         First-run profile and feed seeding
src/main/resources/
  application.yml
  db/migration/ Flyway schema
  static/       Dashboard (index.html, styles.css, app.js, favicon.svg)
docs/adr/       Architecture decision records
docs/qa/        Independent QA report and evidence
docs/screenshots/
scripts/        Live smoke test (smoke-test.sh) and QA harnesses (scripts/qa/)
GLOSSARY.md     Domain vocabulary
```

## Testing and verification

```bash
./mvnw test          # unit + integration tests (H2 in-memory, local fake servers, no internet)
./mvnw verify        # same plus packaging checks
```

The current suite has **301 tests** (JUnit 5, AssertJ, Mockito; no internet in tests), covering:

- RSS/Atom parsing (including DOCTYPE/XXE and billion-laughs rejection, HTML stripping,
  malformed feeds), fetch safety (timeouts, 5 MiB cap, redirects, non-2xx, SSRF-relevant
  URL checks), dedupe and idempotent ingestion, per-feed failure isolation, and feed API
  validation.
- Heuristic rubric behaviour (relevance, impact, category, subjects, priority), LLM
  prompt/parse/validation/timeout paths against a local fake OpenAI server, auto fallback,
  `llm`-mode failure reporting, review orchestration, old-review retention, and rerun.
- Article search/filter/sort/pagination and error responses, profile validation and
  save-then-re-review, first-run seeding, structured errors, and security headers.

**Live smoke check (2026-12-16, real feeds, heuristic baseline):** five seeded feeds
returned 100 new articles (25 BBC, 10 NPR, 20 Ars Technica, 20 Hacker News, 25 Al Jazeera);
all 100 were reviewed in a 10.5 s refresh. A second refresh fetched the same feeds with
0 new articles. Adding a broken feed and refreshing produced 5/6 feeds OK, 1 failure
reported, and 2 new stories still reviewed. Saving a changed interest profile re-reviewed
all 102 stored stories (102 reviewed, 0 failed). An initial lead-driven browser pass
(47/47 checks) exercised filters, search, subject chips, impact sort against the API,
load more, fetch/re-review, interests save/re-review, feed add/remove, duplicate inline
error, CSP/console/network checks and mobile layout.

### Independent QA

[QA](docs/qa/v1-report.md) independently verified the final branch against issue #1 and
the running product (real feeds, fresh DBs, separate second instance for LLM modes):

- **301 tests** green; **121/121** API read/validation checks; **93/93** mutation, hostile
  content, failure-isolation and profile checks; **65/65** checks in the committed smoke
  script.
- **92/92** committed browser E2E checks on the real app at 1440×1000 and 390×844,
  including axe-core **0 WCAG A/AA violations**, keyboard basics, 184/184 targets ≥ 24×24 px,
  empty/offline/Retry states, XSS-safe hostile text, and CSP/console/network checks.
- **30/30** adversarial auto-LLM checks and **25/25** strict-LLM checks against a local
  fake OpenAI-compatible endpoint (valid JSON, malformed JSON, HTTP 500, bad category,
  out-of-range scores, empty choices, timeout, fallback, failure retention, retry,
  prompt framing, engine badges, key hygiene).
- **24/24** config fail-fast/binding checks and quick-start verification.

Run the reproducible live smoke (read-mostly; triggers a refresh and re-review) against a
disposable instance:

```bash
BASE_URL=http://127.0.0.1:8080 ./scripts/smoke-test.sh   # 65 checks (curl + jq)
```

The committed harnesses in [`scripts/qa/`](scripts/qa/README.md) cover browser E2E, hostile
feeds, fake LLM modes and config fail-fast. Two Low-severity QA findings (missing README
screenshots and startup validation of a malformed LLM base URL) were fixed on the branch
and re-verified; the QA report carries the full AC matrix, evidence, limitations and
residual risks.

## Security and privacy

- **Local by default:** binds to `127.0.0.1`; there is no authentication or multi-user
  access control. Do not expose the app to the internet without adding authentication and
  feed URL allowlisting/SSRF protection.
- **Untrusted feed content:** feed XML is parsed with DOCTYPE/external entities disallowed,
  bodies are capped, HTML is stripped and text fields are bounded. The dashboard renders
  every API value as text (never `innerHTML`), only allows http(s) article links, and runs
  under a strict same-origin CSP (`default-src 'self'`; no inline script/style, no external
  assets). Responses carry `X-Content-Type-Options: nosniff`,
  `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, COOP/CORP and a permissions
  policy. API responses are `Cache-Control: no-store`.
- **LLM prompt injection:** article text is delimited and labelled as untrusted data; the
  model is instructed to ignore instructions inside it. The app executes no actions based
  on model output, validates category/scores/subjects and renders results as text. This
  reduces, but cannot eliminate, manipulation of review scores by a malicious feed.
- **LLM data flow:** when configured, article title, source, time, excerpt and interests
  are sent to the configured endpoint. API keys come from environment variables only; not
  committed, logged or stored in the database.
- **Secrets:** the repository contains no credentials. Never commit `.env` files or keys.

## Decisions and docs

- [Issue #1 — v1 specification and acceptance criteria](https://github.com/lao-git/keep-me-informed/issues/1)
- [GLOSSARY.md](GLOSSARY.md) — the domain vocabulary.
- ADRs: [Spring Boot/Maven/H2](docs/adr/0001-spring-boot-maven-h2.md),
  [RSS/Atom polling](docs/adr/0002-rss-atom-polling.md),
  [Hybrid review rubric](docs/adr/0003-hybrid-review-rubric.md).
- Agent conventions live in [AGENTS.md](AGENTS.md).

## Known limitations and next steps

- Single local reader, no authentication or multi-user profiles.
- RSS/Atom polling only (15-minute default); no real-time push, webhooks or hosted news
  APIs.
- Review is a current snapshot; no review history or audit trail. In `llm` mode a failed
  re-review keeps the old review and counts the failure but does not persist the
  per-article reason; in `auto` mode an LLM failure is stored as a `heuristic-fallback`
  review instead.
- Heuristic relevance/impact is approximate and should be treated as a baseline; the LLM
  path requires a compatible endpoint and may vary by model.
- The heuristic baseline and LLM prompt use English-language signals; non-English feeds are
  accepted but reviewed less reliably.
- No vector/semantic search, email digests, mobile app, or Postgres/container deployment
  path yet; H2 file locking allows one running process.
- Profile changes re-review synchronously; with LLM review and many stored articles this
  can be slow and cost tokens. A background re-review job is the natural next step.
- If the app is ever bound beyond localhost, add authentication, CSRF protection and a
  feed-URL allowlist before exposing it.
