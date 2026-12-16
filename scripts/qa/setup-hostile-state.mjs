#!/usr/bin/env node
/* Prepare the fixture state that browser-e2e.mjs expects on the QA instance:
 *   - 5 seeded feeds (BBC News, NPR News, Ars Technica, Hacker News, Al Jazeera)
 *   - "QA Hostile <script>window.__xss=feed</script>" -> <mock>/hostile.xml  (24 unique stored articles)
 *   - 'QA Atom <img src=x onerror="window.__xss=feed">' -> <mock>/atom.xml    (2 articles)
 * Removes other QA-only feeds first (QA Browser Feed / QA Slow E2E / QA LLM Feed*) so the
 * dashboard is back to exactly 7 feeds. Re-runnable; requires mock-feeds-server.mjs on 18093
 * and a running app (default 18090) with the five seeded feeds.
 * Usage: node scripts/qa/setup-hostile-state.mjs [baseUrl] [mockFeedBase]
 */
const BASE = process.argv[2] || process.env.QA_BASE_URL || 'http://127.0.0.1:18090';
const MOCK = process.argv[3] || process.env.QA_MOCK_FEED_URL || 'http://127.0.0.1:18093';
const HOSTILE_NAME = 'QA Hostile <script>window.__xss=feed</script>';
const ATOM_NAME = 'QA Atom <img src=x onerror="window.__xss=feed">';
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
async function req(path, opts = {}) {
  const init = { method: opts.method || 'GET', headers: {} };
  if (opts.body !== undefined) { init.body = JSON.stringify(opts.body); init.headers['Content-Type'] = 'application/json'; }
  const r = await fetch(BASE + path, init); const text = await r.text(); let json = null; try { json = JSON.parse(text); } catch { /* ignore */ }
  return { status: r.status, json, text };
}
let feeds = (await req('/api/feeds')).json.feeds;
for (const f of feeds.filter(f => /^QA (Browser Feed|Slow E2E|LLM Feed)/.test(f.name))) { await req('/api/feeds/' + f.id, { method: 'DELETE' }); }
feeds = (await req('/api/feeds')).json.feeds;
async function ensure(name, url) {
  const existing = feeds.find(f => f.url === url);
  if (existing) { if (existing.name !== name) throw new Error('feed URL exists with different name: ' + existing.name); return existing; }
  const r = await req('/api/feeds', { method: 'POST', body: { name, url } });
  if (r.status !== 201 && r.status !== 409) throw new Error('could not add ' + name + ': ' + r.status + ' ' + r.text);
  feeds = (await req('/api/feeds')).json.feeds;
  return feeds.find(f => f.url === url);
}
await ensure(HOSTILE_NAME, MOCK + '/hostile.xml');
await ensure(ATOM_NAME, MOCK + '/atom.xml');
let run = null;
for (let attempt = 0; attempt < 20; attempt += 1) {
  run = await req('/api/ingestion/run', { method: 'POST' });
  if (run.status !== 409) break;
  await sleep(2000);
}
if (!run || run.status !== 200) throw new Error('ingestion run failed: ' + (run ? run.status + ' ' + run.text : 'no response'));
const articles = [];
let page = 0;
for (;;) {
  const r = await req('/api/articles?limit=100&page=' + page + '&sort=priority');
  if (r.status !== 200) throw new Error('article list failed: ' + r.status);
  articles.push(...r.json.items);
  if (!r.json.hasMore || r.json.items.length === 0) break;
  page += 1;
}
const allFeeds = (await req('/api/feeds')).json.feeds;
const hostile = allFeeds.find(f => f.url === MOCK + '/hostile.xml');
const atom = allFeeds.find(f => f.url === MOCK + '/atom.xml');
const hostileCount = articles.filter(a => a.feedId === hostile.id).length;
const atomCount = articles.filter(a => a.feedId === atom.id).length;
const seeded = ['BBC News', 'NPR News', 'Ars Technica', 'Hacker News', 'Al Jazeera'].every(n => allFeeds.some(f => f.name === n));
const ok = allFeeds.length === 7 && seeded && hostileCount === 24 && atomCount === 2;
console.log(JSON.stringify({ feeds: allFeeds.length, seeded, hostileCount, atomCount, total: articles.length, newArticles: run.json.ingestion.newArticles, reviewed: run.json.review.reviewed, ok }, null, 2));
if (!ok) { console.error('setup-hostile-state: unexpected state (need 7 feeds, 5 seeded, 24 hostile, 2 atom)'); process.exit(1); }
