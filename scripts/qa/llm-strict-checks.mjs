/* Adversarial LLM checks — strict llm mode on 18091 (same DB as auto phase).
 * Verifies: failures count as failed (no silent fallback), old reviews are kept, new articles stay
 * FAILED/unlisted, failed articles are retried on the next pass, valid JSON records engine=llm.
 */
import fs from 'node:fs';
const BASE = 'http://127.0.0.1:18091';
const FAKE = 'http://127.0.0.1:18092';
const MOCK = 'http://127.0.0.1:18093';
const APPLOG = process.env.QA_LLM_APP_LOG || '.tmp/qa/logs/app-18091-strict.log';
const KEY = 'qa-fake-key-not-a-real-secret';
let pass = 0; let fail = 0; const failures = []; const evidence = {};
function check(name, cond, detail) { if (cond) { pass += 1; console.log('PASS ' + name + (detail ? '  [' + detail + ']' : '')); } else { fail += 1; failures.push(name + (detail ? ' :: ' + detail : '')); console.log('FAIL ' + name + (detail ? '  [' + detail + ']' : '')); } }
async function req(url, opts = {}) {
  const init = { method: opts.method || 'GET', headers: {} };
  if (opts.body !== undefined) { init.body = JSON.stringify(opts.body); init.headers['Content-Type'] = 'application/json'; }
  const r = await fetch(url, init); const text = await r.text(); let json = null; try { json = JSON.parse(text); } catch { /* ignore */ }
  return { status: r.status, json, text };
}
const api = (p, o) => req(BASE + p, o);
const fakeMode = async (m) => (await req(FAKE + '/__mode?m=' + encodeURIComponent(m))).json.mode;
async function rerun(mode) { await fakeMode(mode); const t0 = Date.now(); const r = await api('/api/reviews/rerun', { method: 'POST' }); return { status: r.status, body: r.json, ms: Date.now() - t0 }; }
async function articles() { return (await api('/api/articles?limit=100')).json; }
const logNow = () => fs.readFileSync(APPLOG, 'utf8');
const stripTimes = (items) => JSON.stringify(items.map(a => ({ id: a.id, title: a.title, engine: a.engine, model: a.model, category: a.category, subjects: a.subjects, relevance: a.relevance, impact: a.impact, priority: a.priority, summary: a.summary, relevanceRationale: a.relevanceRationale, impactRationale: a.impactRationale, reviewedAt: a.reviewedAt })));

// ---------- 1. mode + persisted state ----------
const meta = (await api('/api/meta')).json;
evidence.meta = meta.review;
check('strict llm mode active (mode=llm, configured, effectiveEngine=llm)', meta.review.mode === 'llm' && meta.review.llmConfigured === true && meta.review.effectiveEngine === 'llm', JSON.stringify(meta.review));
// Self-contained setup: remove every feed (cascade removes its articles), add the two controlled
// feeds and review them through strict llm mode with the valid fake endpoint.
for (const f of (await api('/api/feeds')).json.feeds) { const d = await api('/api/feeds/' + f.id, { method: 'DELETE' }); if (d.status !== 204) throw new Error('cleanup delete failed for feed ' + f.id + ': ' + d.status); }
await fakeMode('valid');
const s1 = await api('/api/feeds', { method: 'POST', body: { name: 'QA LLM Feed', url: MOCK + '/llm-feed.xml' } });
const s2 = await api('/api/feeds', { method: 'POST', body: { name: 'QA Inject Feed', url: MOCK + '/inject-feed.xml' } });
const initRun = await api('/api/ingestion/run', { method: 'POST' });
const base = await articles();
check('strict llm mode: fresh ingestion with valid fake LLM -> 3 reviews engine=llm (model=fake-model, 88/77/83)', s1.status === 201 && s2.status === 201 && initRun.status === 200 && initRun.json.review.attempted === 3 && initRun.json.review.reviewed === 3 && initRun.json.review.failed === 0 && initRun.json.review.fallbackUsed === 0 && base.total === 3 && base.items.every(a => a.engine === 'llm' && a.model === 'fake-model' && a.category === 'TECHNOLOGY' && a.relevance === 88 && a.impact === 77 && a.priority === 83), JSON.stringify(initRun.json.review) + ' total=' + base.total);
const baseSnap = stripTimes(base.items);

// ---------- 2. failure modes: count failed, keep old review, no fallback ----------
const failModes = [['invalid-json', /did not contain a JSON object|not valid JSON/], ['http-500', /HTTP 500/], ['bad-category', /outside the allowed vocabulary/]];
const failEvidence = {};
for (const [mode, logPattern] of failModes) {
  await fakeMode(mode);
  const before = logNow().length;
  const t0 = Date.now();
  const r = await api('/api/reviews/rerun', { method: 'POST' });
  const ms = Date.now() - t0;
  const after = logNow().slice(before);
  const art = await articles();
  failEvidence[mode] = { review: r.json, ms, logSample: (after.match(/review_failed articleId=\d+ reason=[^\n]+/g) || []).slice(0, 3), fallbackLogs: (after.match(/falling_back_to_heuristic/g) || []).length };
  check('llm mode: ' + mode + ' -> failed=3, reviewed=0, fallbackUsed=0 (no silent fallback)', r.status === 200 && r.json.attempted === 3 && r.json.reviewed === 0 && r.json.failed === 3 && r.json.fallbackUsed === 0, JSON.stringify(r.json));
  check('llm mode: ' + mode + ' keeps the previous LLM reviews untouched', art.total === 3 && stripTimes(art.items) === baseSnap, 'engines=' + JSON.stringify([...new Set(art.items.map(a => a.engine))]));
  check('llm mode: ' + mode + ' logs the per-article failure reason and no fallback', logPattern.test(after) && /review_failed articleId=\d+ reason=/.test(after) && !/falling_back_to_heuristic/.test(after), failEvidence[mode].logSample.join(' | ').slice(0, 200));
}
evidence.failures = failEvidence;

// timeout in llm mode
const beforeTO = logNow().length;
const tTO = await rerun('timeout');
const afterTO = logNow().slice(beforeTO);
const artTO = await articles();
evidence.timeout = { ms: tTO.ms, review: tTO.body, log: (afterTO.match(/review_failed articleId=\d+ reason=[^\n]+/g) || []).slice(0, 2) };
check('llm mode: timeout -> failed=3, reviewed=0, fallbackUsed=0, bounded ~6s (3 x 2s)', tTO.body.attempted === 3 && tTO.body.reviewed === 0 && tTO.body.failed === 3 && tTO.body.fallbackUsed === 0 && tTO.ms >= 5000 && tTO.ms < 20000 && !/falling_back_to_heuristic/.test(afterTO), 'ms=' + tTO.ms + ' ' + JSON.stringify(tTO.body));
check('llm mode: timeout keeps old reviews and logs timed out after 2000 ms', stripTimes(artTO.items) === baseSnap && /timed out after 2000 ms/.test(afterTO), (afterTO.match(/timed out after \d+ ms/g) || []).join(','));

// ---------- 3. new article fails in llm mode -> FAILED, unlisted, 404, retried ----------
await fakeMode('invalid-json');
const addFeed2 = await api('/api/feeds', { method: 'POST', body: { name: 'QA LLM Feed 2', url: MOCK + '/llm-feed2.xml' } });
const beforeRun = logNow().length;
const runFail = await api('/api/ingestion/run', { method: 'POST' });
const afterRun = logNow().slice(beforeRun);
const totalAfterFail = (await articles()).total;
const qFail = (await api('/api/articles?limit=30&q=' + encodeURIComponent('Artificial intelligence policy update arrives'))).json;
const failIds = [...new Set(afterRun.match(/review_failed articleId=(\d+) reason=/g) || [])].map(s => Number((s.match(/articleId=(\d+)/) || [])[1]));
const newId = failIds[0];
const getFailed = newId ? await api('/api/articles/' + newId) : { status: 0, json: null };
evidence.newFailed = { run: runFail.json, newId, failIds, log: (afterRun.match(/review_failed articleId=\d+ reason=[^\n]+/g) || []).slice(0, 2) };
check('llm mode: new pending article is ingested but review fails (failed=1, no fallback)', addFeed2.status === 201 && runFail.status === 200 && runFail.json.ingestion.newArticles === 1 && runFail.json.review.attempted === 1 && runFail.json.review.reviewed === 0 && runFail.json.review.failed === 1 && runFail.json.review.fallbackUsed === 0, JSON.stringify({ addFeed: addFeed2.status, ing: { new: runFail.json.ingestion.newArticles, failedFeeds: runFail.json.ingestion.feedsFailed }, review: runFail.json.review }));
check('llm mode: FAILED article is unlisted (total stays 3, q=... total 0)', totalAfterFail === 3 && qFail.total === 0 && qFail.items.length === 0, 'total=' + totalAfterFail + ' qTotal=' + qFail.total);
check('llm mode: per-article failure logged with reason and no fallback', failIds.length === 1 && /LLM response did not contain a JSON object|LLM response was not valid JSON/.test(afterRun) && !/falling_back_to_heuristic/.test(afterRun) && /review_pass_finished scope=pending attempted=1 reviewed=0 failed=1 fallbackUsed=0/.test(afterRun), 'id=' + newId + ' ' + (evidence.newFailed.log.join(' | ')).slice(0, 160));
check('llm mode: GET /api/articles/{FAILED id} -> 404 article_not_found', newId && getFailed.status === 404 && getFailed.json && getFailed.json.code === 'article_not_found', 'id=' + newId + ' status=' + getFailed.status + ' body=' + (getFailed.text || '').slice(0, 100));
const feed2Row = (await api('/api/feeds')).json.feeds.find(f => f.name === 'QA LLM Feed 2');
check('llm mode: feed fetch itself succeeded (review failure is recorded separately)', feed2Row && feed2Row.lastFetchStatus === 'ok' && /Fetched 1 items, 1 new/.test(feed2Row.lastFetchMessage), feed2Row && feed2Row.lastFetchMessage);

// retry on next pass with a healthy endpoint: failed article becomes reviewed + listed
await fakeMode('valid');
const beforeRetry = logNow().length;
const runRetry = await api('/api/ingestion/run', { method: 'POST' });
const afterRetry = logNow().slice(beforeRetry);
const artRetry = await articles();
const qRetry = (await api('/api/articles?limit=30&q=' + encodeURIComponent('Artificial intelligence policy update arrives'))).json;
const retried = qRetry.items[0];
const getRetried = newId ? await api('/api/articles/' + newId) : { status: 0, json: null };
evidence.retry = { run: runRetry.json, id: newId, item: retried && { title: retried.title, engine: retried.engine, model: retried.model, relevance: retried.relevance, impact: retried.impact, priority: retried.priority } };
check('llm mode: FAILED article is retried on next refresh and becomes REVIEWED via LLM', runRetry.status === 200 && runRetry.json.review.attempted === 1 && runRetry.json.review.reviewed === 1 && runRetry.json.review.failed === 0 && runRetry.json.review.fallbackUsed === 0 && artRetry.total === 4 && qRetry.total === 1 && retried && retried.engine === 'llm' && retried.model === 'fake-model' && retried.relevance === 88 && retried.impact === 77 && retried.priority === 83, JSON.stringify(runRetry.json.review) + ' total=' + artRetry.total + ' item=' + JSON.stringify(evidence.retry.item));
check('llm mode: failed article id now returns 200 from GET /api/articles/{id}', getRetried.status === 200 && getRetried.json && getRetried.json.id === newId, 'id=' + newId + ' status=' + getRetried.status);

// ---------- 4. all-valid rerun + final consistency ----------
const rec = await rerun('valid');
const artFinal = await articles();
check('llm mode: valid LLM rerun reviews all 4, fallbackUsed=0', rec.status === 200 && rec.body.attempted === 4 && rec.body.reviewed === 4 && rec.body.failed === 0 && rec.body.fallbackUsed === 0 && artFinal.total === 4 && artFinal.items.every(a => a.engine === 'llm' && a.model === 'fake-model'), JSON.stringify(rec.body));
check('llm mode: no heuristic/heuristic-fallback review exists anywhere in strict mode', artFinal.items.every(a => a.engine === 'llm') && (await api('/api/articles?limit=100&sort=priority')).json.items.every(a => a.engine === 'llm'), JSON.stringify([...new Set(artFinal.items.map(a => a.engine))]));

// ---------- 5. secret hygiene ----------
const fullLog = logNow();
const allArticlesText = JSON.stringify(artFinal);
check('API key never appears in strict-mode app log', !fullLog.includes(KEY), 'key length=' + KEY.length + ' log bytes=' + fullLog.length);
check('API key never appears in API responses / stored articles', !allArticlesText.includes(KEY));
check('no heuristic fallback warning logged in strict mode', !/falling_back_to_heuristic/.test(fullLog) && !/heuristic-fallback/.test(fullLog), 'fallback log lines=' + (fullLog.match(/falling_back_to_heuristic/g) || []).length);

evidence.summary = { pass, fail };
fs.writeFileSync('.tmp/qa/logs/llm-strict-evidence.json', JSON.stringify(evidence, null, 2));
console.log('\n==== STRICT SUMMARY: ' + pass + ' passed, ' + fail + ' failed ====');
if (failures.length) { console.log('FAILURES:'); failures.forEach(f => console.log(' - ' + f)); }
process.exit(fail ? 1 : 0);
