# QA scripts — keep-me-informed v1

Scripts used by the independent QA run (see [docs/qa/v1-report.md](../../docs/qa/v1-report.md)). Run from the
repository root. Scratch output goes to `.tmp/qa/logs` and `.tmp/qa/shots` (gitignored); DBs go to `data-qa`
(scratch, not committed). Nothing here touches production source.

| Script | Purpose | Needs |
| --- | --- | --- |
| `../smoke-test.sh` | curl+jq live smoke (65 checks), parameterizable `BASE_URL` | running app (default 8080); real feeds for the refresh step |
| `config-failfast.sh` | 24 startup/config checks: invalid config fails fast with a readable block; valid configs start | packaged jar; port 18098; in-memory H2 |
| `mock-feeds-server.mjs` | loopback fixture feeds: hostile RSS, Atom, LLM feeds, XXE, non-XML, empty, 404/500, 6 MB, 90 s slow | port 18093 |
| `fake-llm-server.mjs` | loopback OpenAI-compatible fake (valid/invalid/500/timeout/...); records last request | port 18092; no real keys |
| `setup-hostile-state.mjs` | prepares 7 feeds (5 seeded + hostile + Atom) and 24+2 fixture stories for the E2E | app on 18090, mock feeds 18093 |
| `browser-e2e.mjs` | 92-check Playwright E2E (desktop + mobile + axe + XSS + 409 + empty + keyboard); 18 screenshots | state from `setup-hostile-state.mjs`; Playwright + Chromium (paths via `QA_*` env) |
| `capture-screenshots.mjs` | clean, read-only README-ready screenshots (`readme-*.png`) | app with 5 seeded feeds and real reviewed stories |
| `empty-error-states.mjs` | `empty`: no-feeds / no-stories / failing-feed states; `offline`: error banner, action error, Retry recovery | throwaway app on 18096 |
| `llm-auto-checks.mjs` | auto mode: valid LLM, prompt framing, invalid JSON/500/bad fields/timeout fallback, pipeline fallback | 18091 auto + fake 18092, 2 s timeout, fresh DB/fake stats |
| `llm-strict-checks.mjs` | `llm` mode: failures counted, old reviews kept, new article FAILED/unlisted/404, retried on recovery, no fallback | 18091 `llm` + fake 18092, same DB |
| `llm-badge-check.mjs` | browser: Heuristic-fallback vs LLM cards/masthead/footnote/model + literal `<script>` title safety | 18091 auto + fake 18092 |

Environment knobs (all optional): `QA_BASE_URL`, `QA_MOCK_FEED_URL`, `QA_SHOTS_DIR`, `QA_PLAYWRIGHT_MODULE`,
`QA_CHROME_PATH`, `QA_HOME`, `QA_AXE_PATH` (axe-core for `browser-e2e.mjs`; skipped if absent), `JAR`.
The defaults point at the shared QA environment used for this run
(`<repo>/.tmp/browser/node_modules/playwright`, `<repo>/.tmp/chromium/chrome-linux/chrome`,
`<repo>/.tmp/qa/axe/node_modules/axe-core/axe.min.js`).

See section 6 of the report for exact start commands and env for each instance.
