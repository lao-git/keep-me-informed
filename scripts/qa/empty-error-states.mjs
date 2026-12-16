#!/usr/bin/env node
/* Empty-state and offline/error-state browser checks on the throwaway QA instance (18096).
 * Usage:
 *   node scripts/qa/empty-error-states.mjs empty    # app must be UP with a fresh populated DB
 *   node scripts/qa/empty-error-states.mjs offline  # app must be DOWN; script spawns/kills its own app
 * Env: QA_EMPTY_BASE_URL (default http://127.0.0.1:18096), QA_MOCK_FEED_URL (default http://127.0.0.1:18093),
 *      QA_SHOTS_DIR, QA_PLAYWRIGHT_MODULE, QA_CHROME_PATH, QA_HOME, QA_JAR (default target/keep-me-informed-0.0.1-SNAPSHOT.jar),
 *      QA_EMPTY_DB (default jdbc:h2:file:./data-qa/empty/keep-me-informed;DB_CLOSE_ON_EXIT=FALSE).
 */
import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const ROOT = process.cwd();
const BASE = process.env.QA_EMPTY_BASE_URL || 'http://127.0.0.1:18096';
const MOCK = process.env.QA_MOCK_FEED_URL || 'http://127.0.0.1:18093';
const SHOTS = path.resolve(ROOT, process.env.QA_SHOTS_DIR || '.tmp/qa/shots');
const PLAYWRIGHT = process.env.QA_PLAYWRIGHT_MODULE || '/home/lao/Projects/202612 Pilot Project/.tmp/browser/node_modules/playwright';
const CHROME = process.env.QA_CHROME_PATH || '/home/lao/Projects/202612 Pilot Project/.tmp/chromium/chrome-linux/chrome';
const JAR = path.resolve(ROOT, process.env.QA_JAR || 'target/keep-me-informed-0.0.1-SNAPSHOT.jar');
const DB = process.env.QA_EMPTY_DB || 'jdbc:h2:file:./data-qa/empty/keep-me-informed;DB_CLOSE_ON_EXIT=FALSE';
const HOME_DIR = process.env.QA_HOME || '/home/lao/Projects/202612 Pilot Project/.tmp/home';
process.env.HOME = HOME_DIR;
const phase = process.argv[2] || 'empty';
fs.mkdirSync(SHOTS, { recursive: true });
const { chromium } = require(PLAYWRIGHT);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
let pass = 0; let fail = 0; const failures = []; const evidence = { phase, shots: [] };
function check(name, cond, detail) { if (cond) { pass += 1; console.log('PASS ' + name + (detail ? '  [' + detail + ']' : '')); } else { fail += 1; failures.push(name + ' :: ' + (detail || '')); console.log('FAIL ' + name + (detail ? '  [' + detail + ']' : '')); } }
async function api(p, opts = {}) {
  const init = { method: opts.method || 'GET', headers: {} };
  if (opts.body !== undefined) { init.body = JSON.stringify(opts.body); init.headers['Content-Type'] = 'application/json'; }
  const r = await fetch(BASE + p, init); const text = await r.text(); let json = null; try { json = JSON.parse(text); } catch { /* ignore */ }
  return { status: r.status, json, text };
}
const health = async () => { try { const r = await fetch(BASE + '/actuator/health'); return r.ok; } catch { return false; } };
async function waitHealthy(ms = 30000) { const end = Date.now() + ms; while (Date.now() < end) { if (await health()) return true; await sleep(300); } return false; }
async function waitDown(ms = 15000) { const end = Date.now() + ms; while (Date.now() < end) { if (!(await health())) return true; await sleep(200); } return false; }
function spawnApp(tag) {
  const log = path.resolve(ROOT, '.tmp/qa/logs/app-18096-' + tag + '.log');
  const fd = fs.openSync(log, 'a');
  const child = spawn('java', ['-jar', JAR], {
    cwd: ROOT,
    env: { ...process.env, HOME: HOME_DIR, KMI_SERVER_PORT: '18096', KMI_SERVER_ADDRESS: '127.0.0.1', SPRING_DATASOURCE_URL: DB, KMI_INGESTION_SCHEDULING_ENABLED: 'false' },
    stdio: ['ignore', fd, fd],
  });
  child.on('error', (e) => console.error('spawn error: ' + e.message));
  return child;
}
async function shoot(p, name) {
  const file = path.join(SHOTS, name + '.png');
  await p.screenshot({ path: file, fullPage: false, animations: 'disabled' });
  evidence.shots.push(name + '.png');
  console.log('shot ' + name + '.png (' + Math.round(fs.statSync(file).size / 1024) + ' KB)');
}
const browser = await chromium.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const ctx = await browser.newContext({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 1, reducedMotion: 'reduce', colorScheme: 'light' });
await ctx.addInitScript(() => { window.__xss = undefined; window.__csp = []; document.addEventListener('securitypolicyviolation', e => window.__csp.push(e.violatedDirective)); });
const page = await ctx.newPage(); page.setDefaultTimeout(20000);
const consoleErrors = []; const external = [];
page.on('console', m => { if (m.type() === 'error') consoleErrors.push({ phase, text: m.text() }); });
page.on('request', r => { if (!r.url().startsWith(BASE + '/') && !r.url().startsWith('data:')) external.push(r.url()); });
let child = null;
try {
  if (phase === 'empty') {
    // App is up with a fresh populated DB. Delete every feed -> true empty states.
    await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => document.querySelectorAll('#article-list .brief-item').length === 30, null, { timeout: 25000 });
    for (const f of (await api('/api/feeds')).json.feeds) { const d = await api('/api/feeds/' + f.id, { method: 'DELETE' }); if (d.status !== 204) throw new Error('feed delete failed ' + d.status); }
    await page.reload({ waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !document.getElementById('feed-state').hidden && /Nothing on the desk yet/.test(document.getElementById('feed-state').textContent), null, { timeout: 15000 });
    await sleep(300);
    const noFeeds = await page.evaluate(() => ({
      stateTitle: (document.querySelector('#feed-state .state-title') || {}).textContent || '', stateCopy: (document.querySelector('#feed-state .state-copy') || {}).textContent || '', stateBtn: (document.querySelector('#feed-state .btn') || {}).textContent || '',
      feedsStateTitle: (document.querySelector('#feeds-state .state-title') || {}).textContent || '', feedsNote: document.getElementById('feeds-note').textContent,
      resultCount: document.getElementById('result-count').textContent, listHidden: document.getElementById('article-list').hidden,
      fetchDisabled: document.getElementById('fetch-now').disabled, fetchTitle: document.getElementById('fetch-now').getAttribute('title'),
      engine: document.getElementById('engine-value').textContent,
    }));
    check('no-feeds empty state: clear title/copy/CTA', noFeeds.stateTitle === 'Nothing on the desk yet.' && /Add an RSS or Atom feed/.test(noFeeds.stateCopy) && noFeeds.stateBtn === 'Add a feed' && noFeeds.resultCount === 'No stories' && noFeeds.listHidden, JSON.stringify(noFeeds));
    check('no-feeds: feed panel shows "No feeds yet." + Fetch disabled with explanation', noFeeds.feedsStateTitle === 'No feeds yet.' && noFeeds.feedsNote === '0 feeds in your briefing.' && noFeeds.fetchDisabled === true && /Add a feed first/.test(noFeeds.fetchTitle || ''), JSON.stringify({ feedsTitle: noFeeds.feedsStateTitle, note: noFeeds.feedsNote, fetchDisabled: noFeeds.fetchDisabled, title: noFeeds.fetchTitle }));
    await page.locator('#feed-state .btn').click();
    await page.waitForFunction(() => document.activeElement && document.activeElement.id === 'feed-name', null, { timeout: 5000 });
    check('"Add a feed" empty-state CTA moves focus to the feed name field', await page.evaluate(() => document.activeElement.id === 'feed-name' && /feeds/.test(window.location.hash || 'feeds')));
    await page.evaluate(() => window.scrollTo(0, 0));
    await sleep(250);
    await shoot(page, 'desktop-1440-empty-no-feeds');

    // Add a failing feed through the API -> feed exists but no reviewed stories.
    const bad = await api('/api/feeds', { method: 'POST', body: { name: 'QA Failing Feed', url: MOCK + '/status500' } });
    if (bad.status !== 201) throw new Error('could not add failing feed: ' + bad.status);
    await page.reload({ waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !document.getElementById('feed-state').hidden && /No reviewed stories yet/.test(document.getElementById('feed-state').textContent), null, { timeout: 15000 });
    await sleep(250);
    const noStories = await page.evaluate(() => ({ title: (document.querySelector('#feed-state .state-title') || {}).textContent || '', copy: (document.querySelector('#feed-state .state-copy') || {}).textContent || '', btn: (document.querySelector('#feed-state .btn') || {}).textContent || '', feeds: document.querySelectorAll('#feeds-list .feed-item').length }));
    check('feeds-but-no-stories empty state: "No reviewed stories yet." with Fetch now CTA', noStories.title === 'No reviewed stories yet.' && noStories.btn === 'Fetch now' && /Fetch your feeds/.test(noStories.copy) && noStories.feeds === 1, JSON.stringify(noStories));
    // Trigger fetch from the empty state: failure must be visible, not silent.
    await page.locator('#feed-state .btn').click();
    await page.waitForFunction(() => { const s = document.getElementById('action-status'); return !s.hidden && /Fetch finished with issues/.test(s.textContent) && !document.getElementById('fetch-now').disabled; }, null, { timeout: 30000 });
    await sleep(350);
    const failedFetch = await page.evaluate(() => ({
      status: document.getElementById('action-status').textContent.replace(/\s+/g, ' ').trim(),
      feedRow: (() => { const row = document.querySelector('#feeds-list .feed-item'); return row ? row.textContent.replace(/\s+/g, ' ').trim() : ''; })(),
      statusDotClass: (() => { const d = document.querySelector('#feeds-list .status-dot'); return d ? d.className : ''; })(),
      stateTitle: (document.querySelector('#feed-state .state-title') || {}).textContent || '',
      listHidden: document.getElementById('article-list').hidden,
    }));
    check('failing feed surfaced in UI: warning banner + failure list + error feed row', /Fetch finished with issues/.test(failedFetch.status) && /0 of 1 feed read/.test(failedFetch.status) && /QA Failing Feed — Feed returned HTTP 500\./.test(failedFetch.status) && /Feed returned HTTP 500\./.test(failedFetch.feedRow) && /feed-status--error/.test((await page.locator('#feeds-list').innerHTML()).includes('feed-status--error') ? 'feed-status--error' : '') && failedFetch.stateTitle === 'No reviewed stories yet.' && failedFetch.listHidden, JSON.stringify(failedFetch));
    await page.evaluate(() => window.scrollTo(0, 0));
    await sleep(200);
    await shoot(page, 'desktop-1440-empty-no-stories-fetch-failed');
    // clean up so offline phase starts from an empty DB
    for (const f of (await api('/api/feeds')).json.feeds) { await api('/api/feeds/' + f.id, { method: 'DELETE' }); }
    evidence.empty = { noFeeds, noStories, failedFetch };
  } else if (phase === 'offline') {
    // Start our own app on 18096, load the dashboard, then kill it and exercise the error UI.
    child = spawnApp('offline');
    if (!(await waitHealthy())) throw new Error('spawned app did not become healthy');
    await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !document.getElementById('feed-state').hidden && /Nothing on the desk yet|No reviewed stories yet/.test(document.getElementById('feed-state').textContent), null, { timeout: 20000 });
    await sleep(300);
    // Kill the app: all subsequent API calls fail while the already-loaded page stays alive.
    child.kill('SIGKILL'); await new Promise(r => child.once('exit', r)); child = null;
    if (!(await waitDown())) throw new Error('app did not go down');
    // Trigger the article load path: click Technology, then All while offline.
    await page.locator('.category-tab[data-category="TECHNOLOGY"]').click();
    await page.waitForFunction(() => { const s = document.getElementById('feed-state'); return !s.hidden && /The briefing couldn’t load/.test(s.textContent) && !document.getElementById('global-banner').hidden; }, null, { timeout: 15000 });
    await page.locator('.category-tab[data-category=""]').click();
    await page.waitForFunction(() => !document.getElementById('global-banner').hidden && /briefing/.test(document.getElementById('global-banner').textContent), null, { timeout: 15000 });
    await sleep(300);
    const offline = await page.evaluate(() => ({
      bannerHidden: document.getElementById('global-banner').hidden, bannerText: document.getElementById('global-banner').textContent.replace(/\s+/g, ' ').trim(),
      stateTitle: (document.querySelector('#feed-state .state-title') || {}).textContent || '', stateCopy: (document.querySelector('#feed-state .state-copy') || {}).textContent || '', stateBtn: (document.querySelector('#feed-state .btn') || {}).textContent || '',
      resultCount: document.getElementById('result-count').textContent, listHidden: document.getElementById('article-list').hidden,
      retryBtn: (document.querySelector('#global-banner [data-action="retry-load"]') || {}).textContent || '',
      engine: document.getElementById('engine-value').textContent,
    }));
    check('offline load failure: global error banner with Retry', offline.bannerHidden === false && /The briefing couldn’t load\./.test(offline.bannerText) && /Can’t reach the server/.test(offline.bannerText) && offline.retryBtn === 'Retry', offline.bannerText);
    check('offline load failure: inline error state with Try again + result count', offline.stateTitle === 'The briefing couldn’t load.' && offline.stateBtn === 'Try again' && /Can’t reach the server/.test(offline.stateCopy) && offline.resultCount === 'Couldn’t load stories' && offline.listHidden, JSON.stringify({ stateTitle: offline.stateTitle, btn: offline.stateBtn, count: offline.resultCount }));
    // Action error while offline: Re-review should surface a clear error, not fail silently.
    await page.locator('#rerun-reviews').click();
    await page.waitForFunction(() => { const s = document.getElementById('action-status'); return !s.hidden && /Re-review failed/.test(s.textContent) && !document.getElementById('rerun-reviews').disabled; }, null, { timeout: 15000 });
    await sleep(250);
    const offlineAction = await page.evaluate(() => ({ status: document.getElementById('action-status').textContent.replace(/\s+/g, ' ').trim(), tone: (document.getElementById('action-status').className.match(/status--(\w+)/) || [])[1] || '', label: document.getElementById('rerun-label').textContent }));
    check('offline action failure: Re-review shows error status + recovers button', /Re-review failed/.test(offlineAction.status) && /Can’t reach the server/.test(offlineAction.status) && offlineAction.tone === 'error' && offlineAction.label === 'Re-review', JSON.stringify(offlineAction));
    await page.evaluate(() => window.scrollTo(0, 0));
    await sleep(200);
    await shoot(page, 'desktop-1440-error-offline');

    // Bring the app back and press Retry in the banner: the page must recover without a reload.
    child = spawnApp('recovered');
    if (!(await waitHealthy())) throw new Error('restarted app did not become healthy');
    await page.locator('#global-banner [data-action="retry-load"]').click();
    await page.waitForFunction(() => document.getElementById('global-banner').hidden && !document.getElementById('feed-state').hidden && /Nothing on the desk yet|No reviewed stories yet/.test(document.getElementById('feed-state').textContent) && !document.getElementById('fetch-now').disabled === false, null, { timeout: 20000 }).catch(() => {});
    await page.waitForFunction(() => document.getElementById('global-banner').hidden && !document.getElementById('feed-state').hidden, null, { timeout: 20000 });
    await sleep(350);
    const recovered = await page.evaluate(() => ({
      bannerHidden: document.getElementById('global-banner').hidden,
      bannerText: document.getElementById('global-banner').textContent.trim(),
      stateTitle: (document.querySelector('#feed-state .state-title') || {}).textContent || '',
      resultCount: document.getElementById('result-count').textContent,
      engine: document.getElementById('engine-value').textContent,
      feedStateTitle: (document.querySelector('#feeds-state .state-title') || {}).textContent || '',
      profileFormHidden: document.getElementById('profile-form').hidden,
      interests: document.getElementById('interests-input').value.split('\n').filter(Boolean).length,
      retryFocusMoved: document.activeElement ? (document.activeElement.id || document.activeElement.tagName) : null,
      xss: window.__xss === undefined ? 'undefined' : String(window.__xss), csp: window.__csp,
    }));
    check('Retry after outage recovers the page without reload (banner clears, panels/empty state load)', recovered.bannerHidden === true && recovered.stateTitle === 'Nothing on the desk yet.' && recovered.resultCount === 'No stories' && recovered.engine === 'Heuristic baseline' && recovered.feedStateTitle === 'No feeds yet.' && recovered.profileFormHidden === false && recovered.interests === 6 && recovered.xss === 'undefined' && recovered.csp.length === 0, JSON.stringify(recovered));
    await page.evaluate(() => window.scrollTo(0, 0));
    await sleep(250);
    await shoot(page, 'desktop-1440-error-recovered');
    evidence.offline = { offline, offlineAction, recovered };
    // Network errors are expected in this phase; report them, do not fail on them.
    evidence.consoleErrors = consoleErrors;
    console.log('INFO offline phase console errors (expected connection failures): ' + consoleErrors.length);
  } else {
    throw new Error('unknown phase: ' + phase);
  }
  check('no external requests during ' + phase + ' phase', external.length === 0, JSON.stringify(external.slice(0, 3)));
  evidence.summary = { pass, fail };
  fs.writeFileSync('.tmp/qa/logs/empty-error-' + phase + '.json', JSON.stringify(evidence, null, 2));
  console.log('\n==== ' + phase.toUpperCase() + ' SUMMARY: ' + pass + ' passed, ' + fail + ' failed ====');
  if (failures.length) { console.log('FAILURES:'); failures.forEach(f => console.log(' - ' + f)); }
  await browser.close();
  if (child) { try { child.kill('SIGKILL'); } catch { /* ignore */ } }
  process.exit(fail ? 1 : 0);
} catch (e) {
  console.error('FATAL: ' + (e && e.stack || e));
  try { fs.writeFileSync('.tmp/qa/logs/empty-error-' + phase + '.json', JSON.stringify({ ...evidence, fatal: String(e && e.stack || e) }, null, 2)); } catch { /* ignore */ }
  try { await browser.close(); } catch { /* ignore */ }
  if (child) { try { child.kill('SIGKILL'); } catch { /* ignore */ } }
  process.exit(2);
}
