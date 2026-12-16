#!/usr/bin/env node
/* End-to-end browser QA for keep-me-informed against a REAL running app (no API mocks).
 *
 * Usage:
 *   node scripts/qa/browser-e2e.mjs
 * Env overrides:
 *   QA_BASE_URL          default http://127.0.0.1:18090
 *   QA_MOCK_FEED_URL     default http://127.0.0.1:18093   (mock feed server for add/remove + 409 tests)
 *   QA_SHOTS_DIR         default .tmp/qa/shots
 *   QA_PLAYWRIGHT_MODULE default <repo>/.tmp/browser/node_modules/playwright
 *   QA_CHROME_PATH       default <repo>/.tmp/chromium/chrome-linux/chrome
 *   QA_AXE_PATH          default .tmp/qa/axe/node_modules/axe-core/axe.min.js (optional)
 *   QA_HOME              default <repo>/.tmp/home
 * This script mutates the target app: adds/removes a feed, edits interests (then restores),
 * triggers fetches/re-reviews and briefly starts a slow fetch. Run it against the QA instance only.
 */
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const ROOT = process.cwd();
const BASE = process.env.QA_BASE_URL || 'http://127.0.0.1:18090';
const MOCK = process.env.QA_MOCK_FEED_URL || 'http://127.0.0.1:18093';
const SHOTS = path.resolve(ROOT, process.env.QA_SHOTS_DIR || '.tmp/qa/shots');
const PLAYWRIGHT = process.env.QA_PLAYWRIGHT_MODULE || '/home/lao/Projects/202612 Pilot Project/.tmp/browser/node_modules/playwright';
const CHROME = process.env.QA_CHROME_PATH || '/home/lao/Projects/202612 Pilot Project/.tmp/chromium/chrome-linux/chrome';
const AXE_PATH = path.resolve(ROOT, process.env.QA_AXE_PATH || '.tmp/qa/axe/node_modules/axe-core/axe.min.js');
const HOME_DIR = process.env.QA_HOME || '/home/lao/Projects/202612 Pilot Project/.tmp/home';
process.env.HOME = HOME_DIR;
fs.mkdirSync(SHOTS, { recursive: true });
const { chromium } = require(PLAYWRIGHT);

const SEED_INTERESTS = ['Artificial Intelligence', 'Software Engineering', 'Technology Policy', 'World Affairs', 'Business and Markets', 'Science and Health'];

let pass = 0; let fail = 0; const failures = []; const evidence = { base: BASE, shots: [], console: [], pageErrors: [], externalRequests: [], badResponses: [], checks: {} };
function check(name, cond, detail) {
  if (cond) { pass += 1; console.log('PASS ' + name + (detail ? '  [' + detail + ']' : '')); }
  else { fail += 1; failures.push(name + (detail ? ' :: ' + detail : '')); console.log('FAIL ' + name + (detail ? '  [' + detail + ']' : '')); }
}
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
async function api(pathname, opts = {}) {
  const init = { method: opts.method || 'GET', headers: {} };
  if (opts.body !== undefined) { init.body = JSON.stringify(opts.body); init.headers['Content-Type'] = 'application/json'; }
  const r = await fetch(BASE + pathname, init);
  const text = await r.text();
  let json = null; try { json = JSON.parse(text); } catch { /* ignore */ }
  return { status: r.status, json, text };
}
let phase = 'boot';
const allRequests = [];
const responseStatuses = [];
function wire(page) {
  page.on('console', msg => {
    const type = msg.type();
    if (type === 'error' || type === 'warning') {
      evidence.console.push({ phase, type, text: msg.text(), location: msg.location() });
    }
  });
  page.on('pageerror', err => { evidence.pageErrors.push({ phase, message: String(err && err.message || err) }); });
  page.on('request', req => {
    const url = req.url();
    allRequests.push(url);
    if (!url.startsWith(BASE + '/') && !url.startsWith('data:')) evidence.externalRequests.push({ phase, url, type: req.resourceType() });
  });
  page.on('requestfailed', req => {
    const failure = req.failure();
    const errText = failure ? failure.errorText : '';
    if (!/ERR_ABORTED/.test(errText)) evidence.badResponses.push({ phase, kind: 'requestfailed', url: req.url(), error: errText });
  });
  page.on('response', resp => {
    const status = resp.status();
    if (status >= 400) responseStatuses.push({ phase, status, url: resp.url(), method: resp.request().method() });
  });
  page.on('dialog', async dialog => {
    evidence.dialogs = evidence.dialogs || [];
    evidence.dialogs.push({ phase, type: dialog.type(), message: dialog.message() });
    try { await dialog.dismiss(); } catch { /* ignore */ }
  });
}
async function shot(page, name, opts = {}) {
  const file = path.join(SHOTS, name + '.png');
  await page.screenshot({ path: file, fullPage: Boolean(opts.fullPage), animations: 'disabled' });
  evidence.shots.push({ name: name + '.png', bytes: fs.statSync(file).size, fullPage: Boolean(opts.fullPage) });
  return file;
}
async function cards(page) {
  return page.evaluate(() => Array.from(document.querySelectorAll('#article-list .brief-item')).map(item => {
    const card = item.querySelector('.brief-card');
    const titleEl = card ? document.getElementById(card.getAttribute('aria-labelledby') || '') : null;
    let title = '';
    if (titleEl) { const clone = titleEl.cloneNode(true); clone.querySelectorAll('.headline-ext, .sr-only').forEach(n => n.remove()); title = clone.textContent.trim(); }
    const num = (sel) => { const el = item.querySelector(sel); if (!el) return null; const m = (el.textContent || '').match(/\d+/); return m ? Number(m[0]) : null; };
    const timeEl = item.querySelector('.brief-meta time');
    const link = item.querySelector('a.brief-headline');
    return {
      title,
      priority: num('.rail-score'), relevance: num('.score--relevance .score-value'), impact: num('.score--impact .score-value'),
      category: (item.querySelector('.category-tag') || {}).textContent || '',
      source: (item.querySelector('.brief-source') || {}).textContent || '',
      datetime: timeEl ? timeEl.getAttribute('datetime') : null,
      href: link ? link.getAttribute('href') : null, target: link ? link.getAttribute('target') : null, rel: link ? link.getAttribute('rel') : null,
    };
  }));
}
const isNonIncreasing = (arr) => arr.every((v, i) => i === 0 || arr[i - 1] >= v);
const filterChipText = (page) => page.evaluate(() => { const el = document.getElementById('active-filters'); if (!el || el.hidden) return ''; const chips = Array.from(el.querySelectorAll('.filter-chip')).map(c => ((c.querySelector('.chip-kind') || {}).textContent || '') + ' ' + ((c.querySelector('.chip-value') || {}).textContent || '')); return chips.join(' | ') + (el.querySelector('.text-btn') ? ' | Clear all' : ''); });
const statusInfo = (page) => page.evaluate(() => { const el = document.getElementById('action-status'); return { hidden: el.hidden, tone: (el.className.match(/status--(\w+)/) || [])[1] || '', title: (el.querySelector('.status-title') || {}).textContent || '', message: (el.querySelector('.status-message') || {}).textContent || '', notes: Array.from(el.querySelectorAll('.status-note')).map(n => n.textContent), failures: Array.from(el.querySelectorAll('.status-failures li')).map(n => n.textContent), text: el.textContent.replace(/\s+/g, ' ').trim() }; });
const cardsReady = (page, min = 1) => page.waitForFunction((m) => { const l = document.getElementById('article-list'); return l && !l.hidden && l.querySelectorAll('.brief-item').length >= m; }, min, { timeout: 25000 });
async function waitListResponse(page, predicate, action, timeout = 20000) {
  const [resp] = await Promise.all([
    page.waitForResponse(r => r.url().startsWith(BASE + '/api/articles') && r.request().method() === 'GET' && predicate(new URL(r.url())), { timeout }),
    action(),
  ]);
  await page.waitForFunction(() => { const region = document.getElementById('feed-region'); return !region || region.getAttribute('aria-busy') !== 'true'; }, null, { timeout: 15000 }).catch(() => {});
  await page.waitForTimeout(120);
  let body = null; try { body = await resp.json(); } catch { /* ignore */ }
  return { status: resp.status(), body };
}

async function withSearch(q) {
  await waitListResponse(page, u => u.searchParams.get('q') === q, () => page.locator('#search-input').fill(q));
}
async function clearSearchChip(pg) {
  if (!(await pg.locator('#active-filters .filter-chip--search').count())) return;
  await waitListResponse(pg, u => !u.searchParams.has('q'), () => pg.locator('#active-filters .filter-chip--search').click());
  await cardsReady(pg, 30);
}

const browser = await chromium.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const desktop = await browser.newContext({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 1, reducedMotion: 'reduce', colorScheme: 'light' });
await desktop.addInitScript(() => {
  window.__xss = undefined;
  window.__dialogs = [];
  window.__cspViolations = [];
  document.addEventListener('securitypolicyviolation', (e) => {
    window.__cspViolations.push({ directive: e.violatedDirective, blockedURI: e.blockedURI, source: e.sourceFile || '', line: e.lineNumber, sample: e.sample || '' });
  });
});
const page = await desktop.newPage();
page.setDefaultTimeout(15000);
wire(page);

try {
  // ============================================================ 1. initial load
  console.log('\n== 1. Desktop initial load (1440x1000) ==');
  const apiAll = await api('/api/articles?limit=100&page=0');
  const total = apiAll.json.total;
  const apiTop = (await api('/api/articles?limit=30&sort=priority')).json;
  await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  await cardsReady(page, 30);
  await page.waitForFunction(() => /Showing 30 of|stories|story/.test(document.getElementById('result-count').textContent), null, { timeout: 15000 });
  await sleep(250);
  const title = await page.title();
  check('document title', title === 'Keep Me Informed — your editorial intelligence brief', title);
  check('h1 brand', (await page.locator('h1').textContent()).trim() === 'Keep Me Informed');
  check('engine badge shows Heuristic baseline + auto/no LLM', (await page.locator('#engine-value').textContent()) === 'Heuristic baseline' && (await page.locator('#engine-detail').textContent()) === 'Auto mode · no LLM configured', (await page.locator('#engine-value').textContent()) + ' / ' + (await page.locator('#engine-detail').textContent()));
  check('today label rendered', (await page.locator('#today-label').textContent()).length > 5, await page.locator('#today-label').textContent());
  check('30 cards rendered', (await page.locator('#article-list .brief-item').count()) === 30);
  const totalShown = await page.locator('#result-count').textContent();
  check('result count reflects total', totalShown === 'Showing 30 of ' + total + ' stories', totalShown);
  const top = await cards(page);
  check('cards ordered by priority', isNonIncreasing(top.map(c => c.priority)), top.slice(0, 5).map(c => c.priority).join(','));
  check('top 5 titles match API priority order', JSON.stringify(top.slice(0, 5).map(c => c.title)) === JSON.stringify(apiTop.items.slice(0, 5).map(a => a.title)), JSON.stringify(top.slice(0, 2).map(c => c.title)));
  const catLabel = (v) => v.charAt(0) + v.slice(1).toLowerCase();
  check('top card scores match API', top[0].priority === apiTop.items[0].priority && top[0].relevance === apiTop.items[0].relevance && top[0].impact === apiTop.items[0].impact && top[0].category === catLabel(apiTop.items[0].category) && top[0].source === apiTop.items[0].source, JSON.stringify({ dom: { p: top[0].priority, r: top[0].relevance, i: top[0].impact, c: top[0].category }, api: { p: apiTop.items[0].priority, r: apiTop.items[0].relevance, i: apiTop.items[0].impact, c: apiTop.items[0].category } }));
  check('cards expose source, time, engine badge, subjects, why-scores', await page.evaluate(() => {
    const items = Array.from(document.querySelectorAll('#article-list .brief-item'));
    return items.every(item => {
      const card = item.querySelector('.brief-card');
      return item.querySelector('.category-tag') && item.querySelector('.brief-source') && item.querySelector('.brief-meta time[datetime]') &&
        (item.querySelector('.engine-badge') || {}).textContent && item.querySelectorAll('.subject-chip').length >= 1 &&
        item.querySelector('progress.score-bar[aria-label="Relevance score"]') && item.querySelector('progress.score-bar[aria-label="Impact score"]') &&
        item.querySelector('details.why > summary') && (item.querySelector('details.why > summary').textContent || '').includes('Why these scores') &&
        card.getAttribute('aria-labelledby') && document.getElementById(card.getAttribute('aria-labelledby'));
    });
  }));
  check('visible page has no horizontal overflow at 1440', await page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1), await page.evaluate(() => document.documentElement.scrollWidth + ' vs ' + document.documentElement.clientWidth));
  check('desktop layout: sidebar beside briefing', await page.evaluate(() => { const b = document.querySelector('.briefing').getBoundingClientRect(); const s = document.querySelector('.sidebar').getBoundingClientRect(); return s.left >= b.right - 2 && Math.abs(s.top - b.top) < 40; }), await page.evaluate(() => { const b = document.querySelector('.briefing').getBoundingClientRect(); const s = document.querySelector('.sidebar').getBoundingClientRect(); return JSON.stringify({ briefing: [Math.round(b.left), Math.round(b.top), Math.round(b.width)], sidebar: [Math.round(s.left), Math.round(s.top), Math.round(s.width)] }); }));
  await shot(page, 'desktop-1440-home');
  const pageHeight = await page.evaluate(() => document.documentElement.scrollHeight);
  evidence.initial = { total, shown: totalShown, pageHeight };
  if (pageHeight <= 16000) await shot(page, 'desktop-1440-full', { fullPage: true });

  // ============================================================ 2. hostile rendering
  console.log('\n== 2. Hostile content rendered as text (no XSS) ==');
  await withSearch('Second story');
  await page.waitForFunction(() => document.querySelectorAll('#article-list .brief-item').length === 1, null, { timeout: 10000 });
  const hostile = await page.evaluate(() => {
    const item = document.querySelector('#article-list .brief-item');
    const card = item.querySelector('.brief-card');
    const titleEl = document.getElementById(card.getAttribute('aria-labelledby'));
    const rawTitle = titleEl.textContent;
    const clone = titleEl.cloneNode(true); clone.querySelectorAll('.headline-ext, .sr-only').forEach(n => n.remove());
    const link = item.querySelector('a.brief-headline');
    const feedNames = Array.from(document.querySelectorAll('#feeds-list .feed-name')).map(n => n.textContent);
    return {
      rawTitle, title: clone.textContent.trim(), linkHref: link ? link.getAttribute('href') : null, linkTarget: link ? link.getAttribute('target') : null, linkRel: link ? link.getAttribute('rel') : null,
      scriptsInList: document.querySelectorAll('#article-list script').length, imgsInList: document.querySelectorAll('#article-list img').length,
      inlineHandlers: document.querySelectorAll('#article-list [onerror], #article-list [onload], #article-list [onclick], #feeds-list [onerror], #feeds-list [onload], #feeds-list [onclick]').length,
      scriptsInFeeds: document.querySelectorAll('#feeds-list script, #feeds-list img').length,
      xss: window.__xss === undefined ? 'undefined' : String(window.__xss), xssSet: 'xss' in window ? ('__xss' in window && window.__xss !== undefined) : false,
      csp: window.__cspViolations || [], dialogs: (window.__dialogs || []).length,
      feedNames, resourceEntries: performance.getEntriesByType('resource').map(e => e.name).filter(u => !u.startsWith(location.origin)),
    };
  });
  check('literal <script> in article title is rendered as text, not markup', hostile.title === 'Second story <script>window.__xss=4</script> on fuel prices' && hostile.rawTitle.includes('↗') && hostile.scriptsInList === 0, JSON.stringify(hostile.title));
  check('hostile article link is http(s), opens new tab with noopener noreferrer', hostile.linkHref && hostile.linkHref.startsWith('https://example.com/hostile/markup-text') && hostile.linkTarget === '_blank' && /noopener/.test(hostile.linkRel || '') && /noreferrer/.test(hostile.linkRel || ''), JSON.stringify({ href: hostile.linkHref, target: hostile.linkTarget, rel: hostile.linkRel }));
  check('no script/img/inline-handler nodes injected from hostile feed', hostile.scriptsInList === 0 && hostile.imgsInList === 0 && hostile.inlineHandlers === 0 && hostile.scriptsInFeeds === 0, JSON.stringify({ scriptsInList: hostile.scriptsInList, imgsInList: hostile.imgsInList, inlineHandlers: hostile.inlineHandlers, scriptsInFeeds: hostile.scriptsInFeeds }));
  check('window.__xss never set and no dialogs fired', hostile.xss === 'undefined' && hostile.dialogs === 0, JSON.stringify({ xss: hostile.xss, dialogs: hostile.dialogs }));
  check('hostile feed names rendered as text (script/img in feed name inert)', hostile.feedNames.includes('QA Hostile <script>window.__xss=feed</script>') && hostile.feedNames.some(n => n === 'QA Atom <img src=x onerror="window.__xss=feed">'), JSON.stringify(hostile.feedNames));
  const feedText = await page.locator('#feeds-list').innerText();
  check('feed list shows hostile names literally as text', feedText.includes('QA Hostile <script>window.__xss=feed</script>') && feedText.includes('QA Atom <img src=x onerror="window.__xss=feed">'));
  check('no CSP violations on hostile rendering', hostile.csp.length === 0, JSON.stringify(hostile.csp));
  await shot(page, 'desktop-1440-hostile-text');
  await page.locator('#feeds-panel').scrollIntoViewIfNeeded();
  await sleep(200);
  await shot(page, 'desktop-1440-hostile-feed-names');
  evidence.hostile = hostile;
  // cleaned script title
  await clearSearchChip(page);
  await withSearch('chip shortage');
  await page.waitForFunction(() => document.querySelectorAll('#article-list .brief-item').length === 1, null, { timeout: 10000 });
  const chipTitle = await page.evaluate(() => { const c = document.querySelector('#article-list .brief-card'); const el = document.getElementById(c.getAttribute('aria-labelledby')); const clone = el.cloneNode(true); clone.querySelectorAll('.headline-ext, .sr-only').forEach(n => n.remove()); return clone.textContent.trim(); });
  check('script block stripped from hostile title at ingestion', chipTitle === 'Global chip shortage and AI demand hits automakers', chipTitle);
  check('hostile article categories/scores not forced by prompt injection', await page.evaluate(() => { const t = document.querySelector('#article-list .category-tag').textContent; const n = (s) => Number((document.querySelector(s).textContent.match(/\d+/) || [0])[0]); return t !== 'Sports' && !(n('.score--relevance .score-value') === 100 && n('.score--impact .score-value') === 100); }));
  await clearSearchChip(page);

  // ============================================================ 3. why these scores
  console.log('\n== 3. Why these scores ==');
  await page.locator('#article-list .brief-item .why-summary').first().click();
  await page.waitForFunction(() => document.querySelector('#article-list .brief-item details.why').open === true);
  const why = await page.evaluate(() => {
    const d = document.querySelector('#article-list .brief-item details.why');
    return { open: d.open, rationales: Array.from(d.querySelectorAll('.rationale-text')).map(n => n.textContent), footnote: (d.querySelector('.why-footnote') || {}).textContent || '', ariaExpanded: d.querySelector('summary').getAttribute('aria-expanded') };
  });
  check('details opens and shows two non-empty rationales', why.open && why.rationales.length === 2 && why.rationales.every(t => t.length > 20 && !/No .* rationale was recorded/.test(t)), JSON.stringify(why.rationales.map(t => t.slice(0, 60))));
  check('rationales name formula/signals and engine footnote', /Formula|matched|Matched|signals/.test(why.rationales.join(' ')) && /Engine: Heuristic · Reviewed/.test(why.footnote), why.footnote);
  await page.locator('#main').scrollIntoViewIfNeeded();
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-why-open');
  await page.locator('#article-list .brief-item .why-summary').first().click();
  await page.waitForFunction(() => document.querySelector('#article-list .brief-item details.why').open === false);

  // ============================================================ 4. subject chips
  console.log('\n== 4. Subject chip filter ==');
  const subj = await page.evaluate(() => { const c = document.querySelector('#article-list .subject-chip'); return { subject: c.getAttribute('data-subject'), pressed: c.getAttribute('aria-pressed'), label: c.getAttribute('aria-label') }; });
  const subjResp = await waitListResponse(page, u => u.searchParams.get('subject') === subj.subject, () => page.locator('#article-list .subject-chip').first().click());
  await page.waitForFunction((s) => { const items = Array.from(document.querySelectorAll('#article-list .brief-item')); return items.length > 0 && items.every(i => Array.from(i.querySelectorAll('.subject-chip')).some(c => c.getAttribute('data-subject') === s && c.getAttribute('aria-pressed') === 'true')); }, subj.subject, { timeout: 10000 });
  const subjAfter = await cards(page);
  check('subject chip click filters by exact subject', subjResp.status === 200 && subjResp.body.total === subjAfter.length && subjAfter.length > 0 && subjAfter.every(c => c.title.length > 0), 'subject=' + subj.subject + ' total=' + subjResp.body.total + ' shown=' + subjAfter.length);
  check('subject chip is a labelled toggle', subj.label === 'Filter by subject: ' + subj.subject && subj.pressed === 'false');
  check('active filter chip shows Subject + value', /Subject:/.test(await filterChipText(page)) && (await filterChipText(page)).includes(subj.subject), await filterChipText(page));
  await shot(page, 'desktop-1440-subject-filter');
  // remove via the active filter chip
  await waitListResponse(page, u => !u.searchParams.has('subject'), () => page.locator('#active-filters .filter-chip--subject').click());
  await cardsReady(page, 30);
  check('removing subject filter restores full briefing', (await page.locator('#article-list .brief-item').count()) === 30 && (await filterChipText(page)) === '', await filterChipText(page));

  // ============================================================ 5. category filter
  console.log('\n== 5. Category filter ==');
  const catResp = await waitListResponse(page, u => u.searchParams.get('category') === 'TECHNOLOGY', () => page.locator('.category-tab[data-category="TECHNOLOGY"]').click());
  await page.waitForFunction(() => { const items = Array.from(document.querySelectorAll('#article-list .brief-item')); return items.length > 0 && items.every(i => (i.querySelector('.category-tag') || {}).textContent === 'Technology'); }, null, { timeout: 10000 });
  const catCards = await cards(page);
  check('category tab filters to Technology (API + UI)', catResp.status === 200 && catCards.length > 0 && catCards.every(c => c.category === 'Technology') && catCards.length === Math.min(30, catResp.body.total), 'total=' + catResp.body.total + ' shown=' + catCards.length);
  check('category tab aria-pressed + active filter chip', (await page.locator('.category-tab[data-category="TECHNOLOGY"]').getAttribute('aria-pressed')) === 'true' && (await page.locator('.category-tab[data-category=""]').getAttribute('aria-pressed')) === 'false' && /Category: Technology/.test(await filterChipText(page)), await filterChipText(page));
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-technology-filter');
  await waitListResponse(page, u => !u.searchParams.has('category'), () => page.locator('.category-tab[data-category=""]').click());
  await cardsReady(page, 30);
  check('All tab restores the full briefing', (await page.locator('#article-list .brief-item').count()) === 30 && (await filterChipText(page)) === '');

  // ============================================================ 6. sorting
  console.log('\n== 6. Sorting (impact, newest, priority) ==');
  const impApi = (await api('/api/articles?limit=30&sort=impact')).json;
  await waitListResponse(page, u => u.searchParams.get('sort') === 'impact', () => page.locator('#sort-select').selectOption('impact'));
  await page.waitForFunction((t) => { const a = document.querySelector('#article-list a.brief-headline'); return a && a.textContent.includes(t.slice(0, 20)); }, impApi.items[0].title, { timeout: 10000 }).catch(() => {});
  const impCards = await cards(page);
  check('sort=impact reorders cards (DOM non-increasing, matches API)', impCards.length === 30 && isNonIncreasing(impCards.map(c => c.impact)) && impCards[0].title === impApi.items[0].title && JSON.stringify(impCards.slice(0, 5).map(c => c.title)) === JSON.stringify(impApi.items.slice(0, 5).map(a => a.title)), 'impacts=' + impCards.slice(0, 5).map(c => c.impact).join(','));
  const newestApi = (await api('/api/articles?limit=30&sort=newest')).json;
  await waitListResponse(page, u => u.searchParams.get('sort') === 'newest', () => page.locator('#sort-select').selectOption('newest'));
  await page.waitForFunction((t) => { const a = document.querySelector('#article-list a.brief-headline'); return a && a.textContent.includes(t.slice(0, 20)); }, newestApi.items[0].title, { timeout: 10000 }).catch(() => {});
  const newCards = await cards(page);
  const times = newCards.map(c => c.datetime ? Date.parse(c.datetime) : -Infinity);
  check('sort=newest orders newest first (matches API)', newCards.length === 30 && isNonIncreasing(times) && JSON.stringify(newCards.slice(0, 5).map(c => c.title)) === JSON.stringify(newestApi.items.slice(0, 5).map(a => a.title)), newCards.slice(0, 3).map(c => c.datetime).join(' | '));
  await waitListResponse(page, u => u.searchParams.get('sort') === 'priority', () => page.locator('#sort-select').selectOption('priority'));
  await cardsReady(page, 30);
  const backCards = await cards(page);
  check('sort=priority restores priority order', JSON.stringify(backCards.slice(0, 5).map(c => c.title)) === JSON.stringify(apiTop.items.slice(0, 5).map(a => a.title)) && isNonIncreasing(backCards.map(c => c.priority)));

  // ============================================================ 7. search + empty filter state
  console.log('\n== 7. Search, empty filter state, clear ==');
  const searchApi = (await api('/api/articles?limit=30&q=OpenAI')).json;
  await waitListResponse(page, u => u.searchParams.get('q') === 'OpenAI', () => page.locator('#search-input').fill('OpenAI'));
  await page.waitForFunction((n) => document.querySelectorAll('#article-list .brief-item').length === n, Math.min(30, searchApi.total), { timeout: 10000 });
  const searchCards = await cards(page);
  check('search "OpenAI" filters to matching stories (API total)', searchCards.length === Math.min(30, searchApi.total) && searchCards.length > 0 && /Search: OpenAI/.test(await filterChipText(page)), 'total=' + searchApi.total + ' chip=' + await filterChipText(page));
  await waitListResponse(page, u => u.searchParams.get('q') === 'zzzznotfound', () => page.locator('#search-input').fill('zzzznotfound'));
  await page.waitForFunction(() => !document.getElementById('feed-state').hidden && /No stories match this brief/.test(document.getElementById('feed-state').textContent), null, { timeout: 10000 });
  const emptyState = await page.evaluate(() => ({ title: (document.querySelector('#feed-state .state-title') || {}).textContent || '', copy: (document.querySelector('#feed-state .state-copy') || {}).textContent || '', button: (document.querySelector('#feed-state .btn') || {}).textContent || '', resultCount: document.getElementById('result-count').textContent, cards: document.querySelectorAll('#article-list .brief-item').length, listHidden: document.getElementById('article-list').hidden }));
  check('no-match search shows clear empty state with Clear filters', emptyState.title === 'No stories match this brief.' && emptyState.button === 'Clear filters' && emptyState.cards === 0 && emptyState.listHidden && emptyState.resultCount === 'No stories', JSON.stringify(emptyState));
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-empty-filter');
  await waitListResponse(page, u => !u.searchParams.has('q') && !u.searchParams.has('category') && !u.searchParams.has('subject'), () => page.locator('#feed-state .btn').click());
  await cardsReady(page, 30);
  check('Clear filters restores briefing + clears search input + focuses search', (await page.locator('#search-input').inputValue()) === '' && (await page.locator('#article-list .brief-item').count()) === 30 && await page.evaluate(() => document.activeElement && document.activeElement.id === 'search-input'), await page.evaluate(() => document.activeElement && document.activeElement.id));

  // ============================================================ 8. load more
  console.log('\n== 8. Load more to end of briefing ==');
  const loadedTotal = (await api('/api/articles?limit=1')).json.total;
  let clicks = 0;
  while (clicks < 8 && (await page.locator('#load-more').isVisible()) && !(await page.locator('#feed-more').isHidden())) {
    const nextPage = clicks + 1;
    await waitListResponse(page, u => u.searchParams.get('page') === String(nextPage), () => page.locator('#load-more').click(), 20000);
    clicks += 1;
    const expected = Math.min(loadedTotal, 30 * (clicks + 1));
    await page.waitForFunction((n) => document.querySelectorAll('#article-list .brief-item').length === n, expected, { timeout: 10000 }).catch(() => {});
  }
  const afterMore = await cards(page);
  const endInfo = await page.evaluate(() => ({ cards: document.querySelectorAll('#article-list .brief-item').length, feedMoreHidden: document.getElementById('feed-more').hidden, feedEndHidden: document.getElementById('feed-end').hidden, feedEnd: document.getElementById('feed-end').textContent, resultCount: document.getElementById('result-count').textContent, xss: window.__xss === undefined ? 'undefined' : String(window.__xss), scripts: document.querySelectorAll('#article-list script').length, dialogs: (window.__dialogs || []).length }));
  check('Load more appends until the end', afterMore.length === loadedTotal && new Set(afterMore.map(c => c.title)).size === loadedTotal && endInfo.feedMoreHidden && !endInfo.feedEndHidden && endInfo.feedEnd === 'End of the briefing — ' + loadedTotal + ' stories shown' && endInfo.resultCount === loadedTotal + ' stories', JSON.stringify(endInfo) + ' uniqueTitles=' + new Set(afterMore.map(c => c.title)).size);
  check('every loaded headline link is http(s) with safe target/rel', afterMore.every(c => c.href && /^https?:\/\//.test(c.href) && c.target === '_blank' && /noopener/.test(c.rel || '') && /noreferrer/.test(c.rel || '')), JSON.stringify(afterMore.filter(c => !c.href || !/^https?:/.test(c.href)).slice(0, 2)));
  check('no XSS after rendering every story', endInfo.xss === 'undefined' && endInfo.scripts === 0 && endInfo.dialogs === 0, JSON.stringify(endInfo));

  // ============================================================ 9. interests
  console.log('\n== 9. Interests editor, validation, re-review feedback ==');
  phase = 'interests';
  await page.reload({ waitUntil: 'domcontentloaded' });
  await cardsReady(page, 30);
  await sleep(250);
  const beforeInterests = await cards(page);
  const beforeMap = Object.fromEntries(beforeInterests.map(c => [c.title, c.relevance]));
  await page.locator('#interests-panel').scrollIntoViewIfNeeded();
  check('interest form loaded with 6 seeded interests', (await page.locator('#interests-input').inputValue()).split('\n').length === 6 && /6 of 20 topics/.test(await page.locator('#interests-count').textContent()), await page.locator('#interests-count').textContent());
  // empty validation
  let putCount = 0;
  const countPut = (req) => { if (req.url().endsWith('/api/profile') && req.method() === 'PUT') putCount += 1; };
  page.on('request', countPut);
  await page.locator('#interests-input').fill('');
  await page.locator('#profile-save').click();
  await page.waitForFunction(() => !document.getElementById('interests-error').hidden, null, { timeout: 5000 });
  const emptyErr = await page.evaluate(() => ({ text: document.getElementById('interests-error').textContent, invalid: document.getElementById('interests-input').getAttribute('aria-invalid'), focused: document.activeElement && document.activeElement.id }));
  check('empty interests blocked client-side with readable error + focus', /Add at least one interest/.test(emptyErr.text) && emptyErr.invalid === 'true' && emptyErr.focused === 'interests-input' && putCount === 0, JSON.stringify(emptyErr));
  // 21 topics validation
  await page.locator('#interests-input').fill(Array.from({ length: 21 }, (_, i) => 'topic ' + i).join('\n'));
  await page.locator('#profile-save').click();
  await page.waitForFunction(() => /at most 20/.test(document.getElementById('interests-error').textContent), null, { timeout: 5000 });
  check('21 topics blocked client-side with readable error', /Add at most 20 interests/.test(await page.locator('#interests-error').textContent()) && putCount === 0, await page.locator('#interests-error').textContent());
  // valid save (7 interests)
  const seven = SEED_INTERESTS.concat(['Climate Policy']);
  await page.locator('#interests-input').fill(seven.join('\n'));
  const [putResp] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/profile') && r.request().method() === 'PUT', { timeout: 20000 }),
    page.locator('#profile-save').click(),
  ]);
  const putBody = await putResp.json();
  const duringSave = await page.evaluate(() => ({ label: document.getElementById('profile-save-label').textContent, disabled: document.getElementById('profile-save').disabled, feedback: document.getElementById('profile-feedback').textContent, busy: document.getElementById('profile-feedback').getAttribute('aria-busy'), hidden: document.getElementById('profile-feedback').hidden }));
  await page.waitForFunction(() => /re-reviewed/.test(document.getElementById('profile-feedback').textContent) && !document.getElementById('profile-save').disabled, null, { timeout: 20000 });
  await page.waitForFunction(() => { const region = document.getElementById('feed-region'); return region && region.getAttribute('aria-busy') !== 'true'; }, null, { timeout: 15000 }).catch(() => {});
  await page.waitForTimeout(200);
  const savedFeedback = await page.evaluate(() => ({ text: document.getElementById('profile-feedback').textContent, tone: document.getElementById('profile-feedback').className, count: document.getElementById('interests-count').textContent, updated: document.getElementById('interests-updated').textContent, feedbackHidden: document.getElementById('profile-feedback').hidden, saveDisabled: document.getElementById('profile-save').disabled }));
  const totalAtSave = beforeInterests.length ? (await api('/api/articles?limit=1')).json.total : 0;
  check('PUT /api/profile re-reviews all stories (response)', putResp.status() === 200 && putBody.changed === true && putBody.review.attempted === totalAtSave && putBody.review.reviewed === totalAtSave && putBody.review.failed === 0, JSON.stringify(putBody.review) + ' total=' + totalAtSave);
  check('saving shows in-progress then success feedback', duringSave.label === 'Saving & re-reviewing…' || /Saving interests/.test(duringSave.feedback), JSON.stringify(duringSave));
  check('success feedback states stories were re-reviewed', /Interests saved & stories re-reviewed\./.test(savedFeedback.text) && savedFeedback.text.includes(totalAtSave + ' of ' + totalAtSave + ' existing stories re-reviewed') && savedFeedback.count === '7 of 20 topics' && /Last saved/.test(savedFeedback.updated) && !savedFeedback.feedbackHidden, savedFeedback.text + ' | ' + savedFeedback.count);
  const afterInterests = await cards(page);
  const afterMap = Object.fromEntries(afterInterests.map(c => [c.title, c.relevance]));
  const changedCount = Object.keys(beforeMap).filter(t => t in afterMap && beforeMap[t] !== afterMap[t]).length + Object.keys(beforeMap).filter(t => !(t in afterMap)).length;
  check('UI relevance reflects new profile after save (list changed and re-fetched)', changedCount > 0, 'changed=' + changedCount + ' before0=' + beforeInterests[0].title + '(' + beforeInterests[0].relevance + ') after0=' + afterInterests[0].title + '(' + afterInterests[0].relevance + ')');
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-interests-saved');
  // no-change save
  const [noChangeResp] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/profile') && r.request().method() === 'PUT', { timeout: 10000 }),
    page.locator('#profile-save').click(),
  ]);
  const noChangeBody = await noChangeResp.json();
  await page.waitForFunction(() => /No changes to save/.test(document.getElementById('profile-feedback').textContent), null, { timeout: 5000 });
  check('unchanged save reports no changes and does not re-review', noChangeBody.changed === false && noChangeBody.review.attempted === 0 && /No changes to save\./.test(await page.locator('#profile-feedback').textContent()) && /nothing was re-reviewed/.test(await page.locator('#profile-feedback').textContent()), (await page.locator('#profile-feedback').textContent()));
  // restore seeded interests
  await page.locator('#interests-panel').scrollIntoViewIfNeeded();
  await page.locator('#interests-input').fill(SEED_INTERESTS.join('\n'));
  const [restoreResp] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/profile') && r.request().method() === 'PUT', { timeout: 20000 }),
    page.locator('#profile-save').click(),
  ]);
  const restoreBody = await restoreResp.json();
  await page.waitForFunction((n) => /re-reviewed/.test(document.getElementById('profile-feedback').textContent) && !document.getElementById('profile-save').disabled && document.querySelectorAll('#article-list .brief-item').length === 30, totalAtSave, { timeout: 20000 }).catch(() => {});
  await page.waitForFunction(() => { const region = document.getElementById('feed-region'); return region && region.getAttribute('aria-busy') !== 'true'; }, null, { timeout: 15000 }).catch(() => {});
  await sleep(300);
  const restoredCards = await cards(page);
  const restoredMap = Object.fromEntries(restoredCards.map(c => [c.title, c.relevance]));
  check('restoring seeded interests re-reviews and restores original scores', restoreBody.changed === true && restoreBody.review.failed === 0 && JSON.stringify(restoredCards.slice(0, 10).map(c => c.title)) === JSON.stringify(beforeInterests.slice(0, 10).map(c => c.title)) && Object.keys(beforeMap).filter(t => t in restoredMap).every(t => beforeMap[t] === restoredMap[t]), 'before0=' + beforeInterests[0].title + '(' + beforeInterests[0].relevance + ') restored0=' + restoredCards[0].title + '(' + restoredCards[0].relevance + ')');
  page.off('request', countPut);
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);

  // ============================================================ 10. feeds add/remove
  console.log('\n== 10. Feed add validation, add+fetch, remove confirm ==');
  phase = 'feeds';
  await page.reload({ waitUntil: 'domcontentloaded' });
  await cardsReady(page, 30);
  await page.locator('#feeds-panel').scrollIntoViewIfNeeded();
  await page.waitForFunction(() => document.querySelectorAll('#feeds-list .feed-item').length >= 7, null, { timeout: 10000 });
  const feedsBefore = (await api('/api/feeds')).json.feeds.length;
  let postCount = 0;
  const countPost = (req) => { if (req.url().endsWith('/api/feeds') && req.method() === 'POST') postCount += 1; };
  page.on('request', countPost);
  // empty submit
  await page.locator('#feed-add').click();
  await page.waitForFunction(() => !document.getElementById('feed-name-error').hidden && !document.getElementById('feed-url-error').hidden, null, { timeout: 5000 });
  check('empty feed form shows both field errors', /Give the feed a name/.test(await page.locator('#feed-name-error').textContent()) && /Paste the feed/.test(await page.locator('#feed-url-error').textContent()) && postCount === 0 && (await page.locator('#feed-name').getAttribute('aria-invalid')) === 'true' && (await page.locator('#feed-url').getAttribute('aria-invalid')) === 'true', (await page.locator('#feed-name-error').textContent()) + ' | ' + (await page.locator('#feed-url-error').textContent()));
  // non-http URL
  await page.locator('#feed-name').fill('QA Bad URL');
  await page.locator('#feed-url').fill('ftp://example.com/feed.xml');
  await page.locator('#feed-add').click();
  await page.waitForFunction(() => /Enter a full address starting with http/.test(document.getElementById('feed-url-error').textContent), null, { timeout: 5000 });
  check('non-http feed URL rejected client-side before any request', postCount === 0 && await page.evaluate(() => document.activeElement && document.activeElement.id === 'feed-url'), await page.locator('#feed-url-error').textContent());
  // duplicate -> real 409
  phase = 'feed-dup';
  await page.locator('#feed-name').fill('QA Duplicate');
  await page.locator('#feed-url').fill('https://feeds.bbci.co.uk/news/rss.xml');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/api/feeds') && r.request().method() === 'POST', { timeout: 10000 }),
    page.locator('#feed-add').click(),
  ]);
  await page.waitForFunction(() => /already exists/.test(document.getElementById('feed-url-error').textContent), null, { timeout: 5000 });
  check('duplicate feed URL shows server 409 message on the URL field + focus', /already exists/.test(await page.locator('#feed-url-error').textContent()) && (await page.locator('#feed-url').getAttribute('aria-invalid')) === 'true' && await page.evaluate(() => document.activeElement && document.activeElement.id === 'feed-url') && (await api('/api/feeds')).json.feeds.length === feedsBefore, await page.locator('#feed-url-error').textContent());
  // valid add -> 201 + fetch + review
  phase = 'feed-add';
  const addUrl = MOCK + '/llm-feed.xml';
  const totalBeforeAdd = (await api('/api/articles?limit=1')).json.total;
  await page.locator('#feed-name').fill('QA Browser Feed');
  await page.locator('#feed-url').fill(addUrl);
  const addRespPromise = page.waitForResponse(r => r.url().endsWith('/api/feeds') && r.request().method() === 'POST', { timeout: 10000 });
  await page.locator('#feed-add').click();
  const addResp = await addRespPromise;
  const addBody = await addResp.json();
  const addingState = await page.evaluate(() => ({ label: document.getElementById('feed-add-label').textContent, disabled: document.getElementById('feed-add').disabled }));
  await page.waitForFunction(() => /is now in your briefing/.test(document.getElementById('feed-feedback').textContent), null, { timeout: 30000 });
  await page.waitForFunction(() => { const s = document.getElementById('action-status'); return !s.hidden && /Fetch complete|Fetch finished with issues/.test(s.textContent) && !document.getElementById('fetch-now').disabled; }, null, { timeout: 30000 });
  await sleep(200);
  const addState = await page.evaluate(() => ({ feedback: document.getElementById('feed-feedback').textContent, status: document.getElementById('action-status').textContent.replace(/\s+/g, ' ').trim(), feedsNote: document.getElementById('feeds-note').textContent, feedNames: Array.from(document.querySelectorAll('#feeds-list .feed-name')).map(n => n.textContent), addedRow: (() => { const row = Array.from(document.querySelectorAll('#feeds-list .feed-item')).find(i => /QA Browser Feed/.test(i.textContent)); return row ? row.textContent.replace(/\s+/g, ' ').trim() : null; })(), focusedFeedId: document.activeElement ? document.activeElement.getAttribute('data-feed-id') : null, total: document.getElementById('result-count').textContent }));
  const totalAfterAdd = (await api('/api/articles?limit=1')).json.total;
  check('valid feed add -> 201, appears in list, fetched+reviewed', addResp.status() === 201 && addState.feedNames.includes('QA Browser Feed') && /Fetched 2 items, 2 new/.test(addState.addedRow || '') && totalAfterAdd === totalBeforeAdd + 2, 'status=' + addResp.status() + ' total ' + totalBeforeAdd + '->' + totalAfterAdd + ' row=' + addState.addedRow);
  check('add feed shows busy label then success feedback + status banner', addingState.label === 'Adding…' || addingState.disabled, JSON.stringify(addingState));
  const addFetchComplete = /Fetch complete/.test(addState.status) && /8 of 8 feeds read/.test(addState.status);
  const addFetchIssues = /Fetch finished with issues/.test(addState.status) && /7 of 8 feeds read/.test(addState.status) && /Hacker News — Feed request timed out/.test(addState.status);
  check('feed-add success feedback and status banner', /Feed added\./.test(addState.feedback) && /is now in your briefing/.test(addState.feedback) && (addFetchComplete || addFetchIssues) && /2 new stories/.test(addState.status), addState.feedback + ' || ' + addState.status);
  if (addFetchIssues) { evidence.realFeedFlake = 'Hacker News timed out during add-feed refresh; UI correctly showed Fetch finished with issues + failure list'; console.log('NOTE real-feed flake during add-feed fetch: Hacker News timed out; UI surfaced it as a warning with the failure list.'); }
  check('focus moves to the newly added feed remove button', addState.focusedFeedId === String(addBody.id), 'focused=' + addState.focusedFeedId + ' newId=' + addBody.id);
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-feed-added');
  // remove: confirm -> cancel -> confirm -> remove
  await page.locator('#feeds-panel').scrollIntoViewIfNeeded();
  const feedRow = page.locator('#feeds-list .feed-item').filter({ hasText: 'QA Browser Feed' });
  await feedRow.locator('[data-action="remove"]').click();
  await page.waitForFunction(() => !!document.querySelector('#feeds-list .feed-confirm'), null, { timeout: 5000 });
  const confirmState = await page.evaluate(() => ({ text: (document.querySelector('#feeds-list .feed-confirm-text') || {}).textContent || '', focusedAction: document.activeElement ? document.activeElement.getAttribute('data-action') : null, groupLabel: (document.querySelector('#feeds-list .feed-confirm') || {}).getAttribute ? document.querySelector('#feeds-list .feed-confirm').getAttribute('aria-label') : null }));
  check('Remove shows explicit confirm group, focuses Cancel', /Remove “QA Browser Feed” and its stories from the briefing\?/.test(confirmState.text) && confirmState.focusedAction === 'cancel-remove' && /Confirm removing feed: QA Browser Feed/.test(confirmState.groupLabel || ''), JSON.stringify(confirmState));
  await shot(page, 'desktop-1440-feed-confirm');
  await page.locator('#feeds-list [data-action="cancel-remove"]').click();
  await page.waitForFunction(() => !document.querySelector('#feeds-list .feed-confirm'), null, { timeout: 5000 });
  const cancelState = await page.evaluate(() => ({ focusedAction: document.activeElement ? document.activeElement.getAttribute('data-action') : null, focusedName: document.activeElement ? document.activeElement.getAttribute('aria-label') : null, feeds: document.querySelectorAll('#feeds-list .feed-item').length }));
  check('Cancel closes confirm and returns focus to the Remove button', cancelState.focusedAction === 'remove' && /Remove feed: QA Browser Feed/.test(cancelState.focusedName || '') && (await api('/api/feeds')).json.feeds.length === feedsBefore + 1, JSON.stringify(cancelState));
  await feedRow.locator('[data-action="remove"]').click();
  await page.waitForFunction(() => !!document.querySelector('#feeds-list .feed-confirm'), null, { timeout: 5000 });
  const [delResp] = await Promise.all([
    page.waitForResponse(r => r.url().includes('/api/feeds/') && r.request().method() === 'DELETE', { timeout: 10000 }),
    page.locator('#feeds-list [data-action="confirm-remove"]').click(),
  ]);
  await page.waitForFunction(() => /Feed removed\./.test(document.getElementById('feed-feedback').textContent), null, { timeout: 15000 });
  await page.waitForFunction(() => { const region = document.getElementById('feed-region'); return region && region.getAttribute('aria-busy') !== 'true' && !Array.from(document.querySelectorAll('#feeds-list .feed-name')).some(n => /QA Browser Feed/.test(n.textContent)); }, null, { timeout: 15000 }).catch(() => {});
  await page.waitForFunction((n) => { const s = document.getElementById('result-count'); return s && !/Updating|Loading/.test(s.textContent) && document.querySelectorAll('#article-list .brief-item').length > 0 && document.querySelectorAll('#article-list .brief-item').length <= 30; }, null, { timeout: 10000 }).catch(() => {});
  await sleep(250);
  const removedState = await page.evaluate(() => ({ feedback: document.getElementById('feed-feedback').textContent, feedNames: Array.from(document.querySelectorAll('#feeds-list .feed-name')).map(n => n.textContent), feedsNote: document.getElementById('feeds-note').textContent, focusedAction: document.activeElement ? document.activeElement.getAttribute('data-action') : null, total: document.getElementById('result-count').textContent }));
  const totalAfterRemove = (await api('/api/articles?limit=1')).json.total;
  check('Remove feed deletes it and its stories, restores focus, shows feedback', delResp.status() === 204 && /Feed removed\./.test(removedState.feedback) && /are out of the briefing/.test(removedState.feedback) && !removedState.feedNames.includes('QA Browser Feed') && removedState.feedsNote === '7 feeds in your briefing.' && totalAfterRemove === totalAfterAdd - 2 && removedState.focusedAction === 'remove', 'total=' + totalAfterRemove + ' note=' + removedState.feedsNote + ' focus=' + removedState.focusedAction);
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-feed-removed');
  page.off('request', countPost);

  // ============================================================ 11. Fetch now / Re-review
  console.log('\n== 11. Fetch now / Re-review busy + feedback ==');
  phase = 'fetch';
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.locator('#fetch-now').click();
  await page.waitForFunction(() => { const b = document.getElementById('fetch-now'); return b.disabled && document.getElementById('fetch-label').textContent === 'Fetching…'; }, null, { timeout: 5000 }).catch(() => {});
  const fetchBusy = await page.evaluate(() => ({ disabled: document.getElementById('fetch-now').disabled, label: document.getElementById('fetch-label').textContent, spinnerHidden: document.getElementById('fetch-spinner').hidden, ariaBusy: document.getElementById('fetch-now').getAttribute('aria-busy'), status: document.getElementById('action-status').textContent.replace(/\s+/g, ' ').trim(), statusHidden: document.getElementById('action-status').hidden }));
  check('Fetch now enters busy state (disabled, label, spinner, live status)', fetchBusy.disabled && fetchBusy.label === 'Fetching…' && fetchBusy.spinnerHidden === false && fetchBusy.ariaBusy === 'true' && /Fetching feeds/.test(fetchBusy.status) && !fetchBusy.statusHidden, JSON.stringify(fetchBusy));
  await page.waitForFunction(() => { const b = document.getElementById('fetch-now'); const s = document.getElementById('action-status'); return !s.hidden && !b.disabled && /Fetch complete|Fetch finished with issues/.test(s.textContent); }, null, { timeout: 40000 });
  await page.waitForFunction(() => { const region = document.getElementById('feed-region'); return region && region.getAttribute('aria-busy') !== 'true'; }, null, { timeout: 15000 }).catch(() => {});
  await sleep(250);
  const fetchDone = await statusInfo(page);
  const fetchAfter = await cards(page);
  check('Fetch now completes with clear summary and re-enabled button', /^Fetch (complete|finished with issues)$/.test(fetchDone.title) && /\d+ of 7 feeds read/.test(fetchDone.message) && (await page.locator('#fetch-now').isEnabled()) && (await page.locator('#fetch-label').textContent()) === 'Fetch now', fetchDone.title + ' :: ' + fetchDone.message + ' notes=' + JSON.stringify(fetchDone.notes));
  check('article list still renders after fetch', fetchAfter.length === 30 && (await page.locator('#result-count').textContent()).includes('stories'));
  await shot(page, 'desktop-1440-fetch-complete');
  // re-review
  const beforeRerunCount = (await api('/api/articles?limit=1')).json.total;
  await page.locator('#rerun-reviews').click();
  const rerunBusy = await page.evaluate(() => ({ label: document.getElementById('rerun-label').textContent, disabled: document.getElementById('rerun-reviews').disabled, status: document.getElementById('action-status').textContent.replace(/\s+/g, ' ').trim() }));
  check('Re-review enters busy state', rerunBusy.label === 'Re-reviewing…' && rerunBusy.disabled && /Re-reviewing stories/.test(rerunBusy.status), JSON.stringify(rerunBusy));
  await page.waitForFunction(() => { const b = document.getElementById('rerun-reviews'); const s = document.getElementById('action-status'); return !s.hidden && !b.disabled && /Re-review complete|Re-review finished with issues|Re-review failed/.test(s.textContent); }, null, { timeout: 30000 });
  await page.waitForFunction(() => { const region = document.getElementById('feed-region'); return region && region.getAttribute('aria-busy') !== 'true'; }, null, { timeout: 15000 }).catch(() => {});
  await sleep(200);
  const rerunDone = await statusInfo(page);
  const rerunMatch = (rerunDone.message || '').match(/(\d+) of (\d+) stories re-reviewed/);
  check('Re-review completes with counts feedback', rerunDone.title === 'Re-review complete' && rerunMatch && Number(rerunMatch[1]) === beforeRerunCount && Number(rerunMatch[2]) === beforeRerunCount && (await page.locator('#rerun-reviews').isEnabled()), rerunDone.title + ' :: ' + rerunDone.message);
  await shot(page, 'desktop-1440-rerun-complete');

  // ============================================================ 12. 409 busy handling (real slow feed)
  console.log('\n== 12. 409 handling: Fetch now while a real refresh is running ==');
  const slowFeed = await api('/api/feeds', { method: 'POST', body: { name: 'QA Slow E2E', url: MOCK + '/slow' } });
  check('added slow feed for 409 test', slowFeed.status === 201, 'status=' + slowFeed.status);
  const slowId = slowFeed.json.id;
  phase = 'fetch-409';
  const backgroundRun = fetch(BASE + '/api/ingestion/run', { method: 'POST' }).then(async r => ({ status: r.status, body: await r.json() }));
  await sleep(1300);
  await page.locator('#fetch-now').click();
  await page.waitForFunction(() => { const s = document.getElementById('action-status'); return !s.hidden && /A refresh is already running/.test(s.textContent) && !document.getElementById('fetch-now').disabled; }, null, { timeout: 15000 });
  const busy409 = await statusInfo(page);
  const busyBtn = await page.evaluate(() => ({ label: document.getElementById('fetch-label').textContent, disabled: document.getElementById('fetch-now').disabled }));
  check('409 busy response is surfaced clearly and button recovers', /A refresh is already running/.test(busy409.title) && /A feed refresh is already running/.test(busy409.message) && busy409.tone === 'info' && busyBtn.label === 'Fetch now' && busyBtn.disabled === false, JSON.stringify({ status: busy409, button: busyBtn }));
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(150);
  await shot(page, 'desktop-1440-fetch-409');
  const bg = await backgroundRun;
  check('background refresh finished and reported the slow feed failure', bg.status === 200 && bg.body.ingestion.feedsFailed >= 1 && bg.body.ingestion.failures.some(f => f.feed === 'QA Slow E2E' && /timed out/i.test(f.message)), 'status=' + bg.status + ' failed=' + (bg.body.ingestion && bg.body.ingestion.feedsFailed) + ' failures=' + JSON.stringify((bg.body.ingestion && bg.body.ingestion.failures || []).map(f => [f.feed, f.message])));
  evidence.fetch409 = { ui: busy409, background: bg };
  await api('/api/feeds/' + slowId, { method: 'DELETE' });
  phase = 'after-409';
  await page.reload({ waitUntil: 'domcontentloaded' });
  await cardsReady(page, 30);
  await sleep(250);
  const after409 = await page.evaluate(() => ({ feeds: Array.from(document.querySelectorAll('#feeds-list .feed-name')).map(n => n.textContent), note: document.getElementById('feeds-note').textContent, fetchDisabled: document.getElementById('fetch-now').disabled }));
  check('slow feed removed; dashboard healthy again (7 feeds, fetch enabled)', after409.feeds.length === 7 && !after409.feeds.includes('QA Slow E2E') && after409.note === '7 feeds in your briefing.' && after409.fetchDisabled === false, JSON.stringify(after409));

  // ============================================================ 13. keyboard + labels + axe
  console.log('\n== 13. Keyboard basics, accessible labels, axe-core audit ==');
  phase = 'a11y';
  await page.evaluate(() => { window.scrollTo(0, 0); if (document.activeElement) document.activeElement.blur(); });
  await page.keyboard.press('Tab');
  await sleep(300);
  const firstFocus = await page.evaluate(() => ({ cls: document.activeElement.className, text: document.activeElement.textContent.trim(), rect: (() => { const r = document.activeElement.getBoundingClientRect(); return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)]; })() }));
  check('first Tab reaches the visible skip link', /skip-link/.test(firstFocus.cls) && /Skip to the briefing/.test(firstFocus.text) && firstFocus.rect[1] >= 0, JSON.stringify(firstFocus));
  await page.keyboard.press('Enter');
  await sleep(150);
  const afterSkip = await page.evaluate(() => ({ id: document.activeElement.id, tag: document.activeElement.tagName }));
  check('activating skip link moves focus to main', afterSkip.id === 'main', JSON.stringify(afterSkip));
  await page.keyboard.press('Tab');
  const secondFocus = await page.evaluate(() => ({ id: document.activeElement.id, tag: document.activeElement.tagName, outline: getComputedStyle(document.activeElement).outlineStyle + ' ' + getComputedStyle(document.activeElement).outlineWidth }));
  check('next Tab reaches the search input with a visible focus ring', secondFocus.id === 'search-input' && secondFocus.outline !== 'none 0px' && !/none/.test(secondFocus.outline), JSON.stringify(secondFocus));
  await page.keyboard.press('Tab');
  await page.keyboard.press('Tab');
  const thirdFocus = await page.evaluate(() => ({ cls: document.activeElement.className, text: document.activeElement.textContent.trim(), outline: getComputedStyle(document.activeElement).outlineStyle + ' ' + getComputedStyle(document.activeElement).outlineWidth, outlineColor: getComputedStyle(document.activeElement).outlineColor }));
  check('keyboard focus ring visible on category tab', /category-tab/.test(thirdFocus.cls) && /solid/.test(thirdFocus.outline) && !/0px/.test(thirdFocus.outline), JSON.stringify(thirdFocus));
  // keyboard activation of a category tab
  const techTabFocused = await page.evaluate(() => { const b = document.querySelector('.category-tab[data-category="TECHNOLOGY"]'); b.focus(); return document.activeElement === b; });
  const kbResp = await waitListResponse(page, u => u.searchParams.get('category') === 'TECHNOLOGY', () => page.keyboard.press('Enter'));
  await page.waitForFunction(() => Array.from(document.querySelectorAll('#article-list .brief-item')).every(i => (i.querySelector('.category-tag') || {}).textContent === 'Technology'), null, { timeout: 10000 }).catch(() => {});
  check('Enter on a focused category tab applies the filter', techTabFocused && kbResp.status === 200 && /Category: Technology/.test(await filterChipText(page)) && await page.evaluate(() => document.activeElement && document.activeElement.getAttribute('data-category') === 'TECHNOLOGY'), 'chip=' + await filterChipText(page));
  await waitListResponse(page, u => !u.searchParams.has('category'), () => page.locator('.category-tab[data-category=""]').click());
  await cardsReady(page, 30);
  // labels
  const labels = await page.evaluate(() => {
    const nameFor = (id) => {
      const el = document.getElementById(id);
      if (!el) return null;
      const byFor = Array.from(document.querySelectorAll('label[for]')).find(l => l.getAttribute('for') === id);
      return byFor ? byFor.textContent.trim() : (el.getAttribute('aria-label') || null);
    };
    const buttons = Array.from(document.querySelectorAll('button')).filter(b => b.offsetParent !== null || b.classList.contains('skip-link'));
    const unnamedButtons = buttons.filter(b => !(b.getAttribute('aria-label') || b.textContent || '').trim()).length;
    return {
      search: nameFor('search-input'), sort: nameFor('sort-select'), interests: nameFor('interests-input'), feedName: nameFor('feed-name'), feedUrl: nameFor('feed-url'),
      categoryRail: (document.getElementById('category-rail') || {}).getAttribute ? document.getElementById('category-rail').getAttribute('aria-label') : null,
      feedList: (document.getElementById('feeds-list') || {}).getAttribute ? document.getElementById('feeds-list').getAttribute('aria-label') : null,
      unnamedButtons,
      progressLabels: Array.from(document.querySelectorAll('#article-list progress')).slice(0, 4).map(p => p.getAttribute('aria-label')),
      cardLabelled: (() => { const c = document.querySelector('#article-list .brief-card'); return !!(c && c.getAttribute('aria-labelledby') && document.getElementById(c.getAttribute('aria-labelledby'))); })(),
      liveRegions: ['result-count', 'action-status', 'profile-feedback', 'feed-feedback'].map(id => { const e = document.getElementById(id); return [id, e ? e.getAttribute('aria-live') : null, e ? e.getAttribute('role') : null]; }),
      lang: document.documentElement.lang, main: !!document.querySelector('main#main'), footer: !!document.querySelector('footer'), aside: (document.querySelector('aside') || {}).getAttribute ? document.querySelector('aside').getAttribute('aria-label') : null,
      headings: Array.from(document.querySelectorAll('h1,h2,h3')).slice(0, 8).map(h => h.tagName + ':' + h.textContent.trim().slice(0, 34)),
      searchEmptyValidation: document.getElementById('search-input').getAttribute('aria-describedby'),
    };
  });
  check('form controls have accessible labels', labels.search === 'Search stories' && labels.sort === 'Sort by' && labels.interests === 'Topics you care about' && labels.feedName === 'Feed name' && labels.feedUrl === 'Feed URL', JSON.stringify({ search: labels.search, sort: labels.sort, interests: labels.interests, feedName: labels.feedName, feedUrl: labels.feedUrl }));
  check('buttons all have accessible names; progress bars + cards labelled', labels.unnamedButtons === 0 && labels.progressLabels.every(l => /score$/.test(l || '')) && labels.cardLabelled, JSON.stringify({ unnamedButtons: labels.unnamedButtons, progress: labels.progressLabels, cardLabelled: labels.cardLabelled }));
  check('landmarks, live regions and language set', labels.lang === 'en' && labels.main && labels.footer && labels.aside === 'Briefing settings' && labels.categoryRail === 'Filter by category' && labels.feedList === 'Configured feeds' && labels.liveRegions.filter(([, live]) => live === 'polite').length >= 3, JSON.stringify({ lang: labels.lang, main: labels.main, footer: labels.footer, aside: labels.aside, live: labels.liveRegions }));
  evidence.a11y = { labels };
  // interactive target size measurements
  const targets = await page.evaluate(() => {
    const els = Array.from(document.querySelectorAll('a, button, input, select, textarea, summary')).filter(el => {
      const r = el.getBoundingClientRect(); const s = getComputedStyle(el);
      return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' && !el.closest('.sr-only') && !el.classList.contains('skip-link');
    });
    const small = [];
    for (const el of els) { const r = el.getBoundingClientRect(); if (r.width < 24 || r.height < 24) small.push({ tag: el.tagName, cls: el.className, text: (el.getAttribute('aria-label') || el.textContent || '').trim().slice(0, 40), w: Math.round(r.width), h: Math.round(r.height) }); }
    return { total: els.length, small };
  });
  evidence.a11y.targets = targets;
  check('interactive targets meet 24x24 CSS px (WCAG 2.2 AA 2.5.8)', targets.small.length === 0, 'total=' + targets.total + ' small=' + JSON.stringify(targets.small.slice(0, 8)));
  // axe-core
  if (fs.existsSync(AXE_PATH)) {
    const axeSource = fs.readFileSync(AXE_PATH, 'utf8');
    await page.evaluate(axeSource);
    const axe = await page.evaluate(async () => {
      const res = await window.axe.run(document, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'] }, resultTypes: ['violations'] });
      return res.violations.map(v => ({ id: v.id, impact: v.impact, help: v.help, tags: v.tags, nodes: v.nodes.length, samples: v.nodes.slice(0, 3).map(n => ({ target: n.target, summary: n.failureSummary ? n.failureSummary.slice(0, 240) : '' })) }));
    });
    evidence.axe = axe;
    const wcag = axe.filter(v => v.tags.some(t => /^wcag/.test(t)));
    check('axe-core: no WCAG A/AA violations', wcag.length === 0, wcag.map(v => v.id + ':' + v.impact + ':' + v.nodes).join(', ') || 'none');
    if (axe.length !== wcag.length) console.log('INFO axe best-practice findings: ' + axe.filter(v => !v.tags.some(t => /^wcag/.test(t))).map(v => v.id + ':' + v.impact + ':' + v.nodes).join(', '));
  } else {
    console.log('INFO axe-core not available at ' + AXE_PATH + '; skipped automated axe audit');
    evidence.axe = 'skipped';
  }

  // ============================================================ 14. global assertions for desktop
  console.log('\n== 14. Desktop global: console, CSP, requests, XSS ==');
  const bootConsole = evidence.console.filter(e => ['boot', 'interests', 'feeds', 'feed-add', 'fetch', 'after-409', 'a11y'].includes(e.phase) && !(e.phase === 'feed-dup'));
  const consoleErrors = evidence.console.filter(e => e.type === 'error');
  const unexpectedErrors = consoleErrors.filter(e => !((e.phase === 'feed-dup' || e.phase === 'fetch-409') && /409|Conflict/.test(e.text)));
  check('no unexpected console errors (page errors / CSP / JS)', unexpectedErrors.length === 0 && evidence.pageErrors.length === 0, JSON.stringify(unexpectedErrors.concat(evidence.pageErrors).slice(0, 4)));
  check('expected 409 resource errors occurred only in 409 phases', consoleErrors.every(e => /409|Conflict/.test(e.text) || !['feed-dup', 'fetch-409'].includes(e.phase)), consoleErrors.map(e => e.phase + ':' + e.text.slice(0, 60)).join(' | '));
  evidence.consoleErrors = consoleErrors;
  const cspViolations = await page.evaluate(() => window.__cspViolations || []);
  check('no CSP violations reported by the browser', cspViolations.length === 0, JSON.stringify(cspViolations));
  const external = evidence.externalRequests.filter(r => r.phase !== 'boot' || true);
  check('no unexpected external requests (all same-origin)', external.length === 0, JSON.stringify(external.slice(0, 5)));
  const badResponses = evidence.badResponses.filter(b => !/ERR_ABORTED/.test(b.error || ''));
  check('no failed network requests beyond expected 409s', badResponses.length === 0, JSON.stringify(badResponses.slice(0, 5)));
  const unexpectedHttp = responseStatuses.filter(r => r.status >= 400 && !((r.phase === 'feed-dup' || r.phase === 'fetch-409') && r.status === 409));
  check('no unexpected 4xx/5xx responses', unexpectedHttp.length === 0, JSON.stringify(unexpectedHttp.slice(0, 8)));
  check('no dialogs fired during entire desktop journey', (evidence.dialogs || []).length === 0, JSON.stringify(evidence.dialogs || []));

  // ============================================================ 15. mobile 390
  console.log('\n== 15. Mobile (390x844): layout, overflow, interactions ==');
  phase = 'mobile';
  const mobile = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, reducedMotion: 'reduce', colorScheme: 'light' });
  await mobile.addInitScript(() => { window.__xss = undefined; window.__cspViolations = []; document.addEventListener('securitypolicyviolation', (e) => { window.__cspViolations.push({ directive: e.violatedDirective, blockedURI: e.blockedURI }); }); });
  const mp = await mobile.newPage();
  mp.setDefaultTimeout(15000);
  wire(mp);
  await mp.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  await cardsReady(mp, 30);
  await sleep(350);
  const mobileInfo = await mp.evaluate(() => {
    const vw = window.innerWidth;
    const doc = document.documentElement;
    const offenders = [];
    for (const el of Array.from(document.querySelectorAll('body *'))) {
      const r = el.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0) continue;
      if (r.right <= vw + 1 && r.left >= -1) continue;
      const s = getComputedStyle(el);
      if (s.position === 'fixed' || s.visibility === 'hidden' || s.display === 'none') continue;
      if (el.closest('.sr-only') || el.classList.contains('sr-only') || el.classList.contains('skip-link')) continue;
      let scrollable = false;
      for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) { const ox = getComputedStyle(p).overflowX; if (ox === 'auto' || ox === 'scroll' || ox === 'hidden' || ox === 'clip') { scrollable = true; break; } }
      if (scrollable) continue;
      offenders.push({ tag: el.tagName, cls: String(el.className).slice(0, 50), left: Math.round(r.left), right: Math.round(r.right), w: Math.round(r.width) });
    }
    return {
      innerWidth: vw, clientWidth: doc.clientWidth, scrollWidth: doc.scrollWidth, bodyScrollWidth: document.body.scrollWidth,
      noPageOverflow: doc.scrollWidth <= doc.clientWidth + 1,
      offenders: offenders.slice(0, 10),
      briefing: (() => { const r = document.querySelector('.briefing').getBoundingClientRect(); return [Math.round(r.left), Math.round(r.top), Math.round(r.width)]; })(),
      sidebar: (() => { const r = document.querySelector('.sidebar').getBoundingClientRect(); return [Math.round(r.left), Math.round(r.top), Math.round(r.width)]; })(),
      stacked: (() => { const b = document.querySelector('.briefing').getBoundingClientRect(); const s = document.querySelector('.sidebar').getBoundingClientRect(); return s.top >= b.bottom - 2; })(),
      mastheadVisible: (() => { const r = document.querySelector('.masthead').getBoundingClientRect(); return r.height > 0 && r.width <= window.innerWidth + 1; })(),
      actionsVisible: ['fetch-now', 'rerun-reviews'].every(id => { const r = document.getElementById(id).getBoundingClientRect(); return r.width > 0 && r.height > 0 && r.right <= window.innerWidth + 1; }),
      titleWraps: (() => { const a = document.querySelector('#article-list a.brief-headline'); if (!a) return false; const r = a.getBoundingClientRect(); return r.right <= window.innerWidth + 1; })(),
      searchVisible: (() => { const r = document.getElementById('search-input').getBoundingClientRect(); return r.width > 100 && r.right <= window.innerWidth + 1; })(),
    };
  });
  evidence.mobile = mobileInfo;
  check('mobile: no page-level horizontal overflow', mobileInfo.noPageOverflow && mobileInfo.offenders.length === 0, JSON.stringify({ vw: mobileInfo.innerWidth, cw: mobileInfo.clientWidth, sw: mobileInfo.scrollWidth, offenders: mobileInfo.offenders }));
  check('mobile: layout stacks briefing above sidebar, actions visible', mobileInfo.stacked && mobileInfo.mastheadVisible && mobileInfo.actionsVisible && mobileInfo.searchVisible && mobileInfo.titleWraps, JSON.stringify({ stacked: mobileInfo.stacked, masthead: mobileInfo.mastheadVisible, actions: mobileInfo.actionsVisible, search: mobileInfo.searchVisible, title: mobileInfo.titleWraps }));
  await mp.screenshot({ path: path.join(SHOTS, 'mobile-390-home.png'), animations: 'disabled' });
  evidence.shots.push({ name: 'mobile-390-home.png', bytes: fs.statSync(path.join(SHOTS, 'mobile-390-home.png')).size });
  // mobile filter interaction
  const mCat = await waitListResponse(mp, u => u.searchParams.get('category') === 'TECHNOLOGY', () => mp.locator('.category-tab[data-category="TECHNOLOGY"]').click());
  await mp.waitForFunction(() => { const items = Array.from(document.querySelectorAll('#article-list .brief-item')); return items.length > 0 && items.every(i => (i.querySelector('.category-tag') || {}).textContent === 'Technology'); }, null, { timeout: 10000 });
  check('mobile: category filter works via tap', mCat.status === 200 && await mp.evaluate(() => Array.from(document.querySelectorAll('#article-list .brief-item')).every(i => (i.querySelector('.category-tag') || {}).textContent === 'Technology')), 'total=' + mCat.body.total);
  await sleep(200);
  const mOverflowFiltered = await mp.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1);
  check('mobile: no overflow after category filter', mOverflowFiltered);
  await mp.screenshot({ path: path.join(SHOTS, 'mobile-390-technology-filter.png'), animations: 'disabled' });
  evidence.shots.push({ name: 'mobile-390-technology-filter.png', bytes: fs.statSync(path.join(SHOTS, 'mobile-390-technology-filter.png')).size });
  // open why + search on mobile
  await mp.locator('#article-list .why-summary').first().click();
  await mp.waitForFunction(() => { const d = document.querySelector('#article-list details.why'); return d && d.open; });
  const mWhy = await mp.evaluate(() => { const d = document.querySelector('#article-list details.why'); return { open: d.open, text: d.textContent.replace(/\s+/g, ' ').trim().length, overflow: document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1 }; });
  check('mobile: Why these scores opens and causes no overflow', mWhy.open && mWhy.text > 120 && mWhy.overflow, JSON.stringify(mWhy));
  await mp.locator('#article-list .why-summary').first().click();
  // scroll to sidebar and screenshot
  await mp.locator('#feeds-panel').scrollIntoViewIfNeeded();
  await sleep(350);
  const mSidebar = await mp.evaluate(() => ({ overflow: document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1, feeds: document.querySelectorAll('#feeds-list .feed-item').length, feedNames: Array.from(document.querySelectorAll('#feeds-list .feed-name')).map(n => n.textContent), xss: window.__xss === undefined ? 'undefined' : String(window.__xss), csp: window.__cspViolations, imgsInFeeds: document.querySelectorAll('#feeds-list img').length }));
  check('mobile: sidebar/feed manager renders safely inside viewport', mSidebar.overflow && mSidebar.feeds === 7 && mSidebar.imgsInFeeds === 0 && mSidebar.xss === 'undefined' && mSidebar.csp.length === 0 && mSidebar.feedNames.some(n => n.includes('<script>window.__xss=feed</script>')), JSON.stringify(mSidebar));
  await mp.screenshot({ path: path.join(SHOTS, 'mobile-390-sidebar.png'), animations: 'disabled' });
  evidence.shots.push({ name: 'mobile-390-sidebar.png', bytes: fs.statSync(path.join(SHOTS, 'mobile-390-sidebar.png')).size });
  // mobile axe
  if (fs.existsSync(AXE_PATH)) {
    const axeSource = fs.readFileSync(AXE_PATH, 'utf8');
    await mp.evaluate(axeSource);
    const mAx = await mp.evaluate(async () => { const res = await window.axe.run(document, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'] }, resultTypes: ['violations'] }); return res.violations.map(v => ({ id: v.id, impact: v.impact, nodes: v.nodes.length, targets: v.nodes.slice(0, 2).map(n => n.target) })); });
    evidence.axeMobile = mAx;
    check('mobile axe-core: no WCAG A/AA violations', mAx.length === 0, mAx.map(v => v.id + ':' + v.impact + ':' + v.nodes).join(', ') || 'none');
  }
  const mConsoleErrors = evidence.console.filter(e => e.phase === 'mobile' && e.type === 'error');
  const mCsp = await mp.evaluate(() => window.__cspViolations || []);
  check('mobile: no console errors, CSP violations or external requests', mConsoleErrors.length === 0 && mCsp.length === 0 && evidence.externalRequests.filter(r => r.phase === 'mobile').length === 0 && evidence.pageErrors.filter(e => e.phase === 'mobile').length === 0, JSON.stringify({ errors: mConsoleErrors, csp: mCsp }));
  if (mobileInfo.offenders.length) console.log('mobile offenders: ' + JSON.stringify(mobileInfo.offenders));

  evidence.summary = { pass, fail };
  fs.writeFileSync('.tmp/qa/logs/browser-evidence.json', JSON.stringify(evidence, null, 2));
  console.log('\n==== SUMMARY: ' + pass + ' passed, ' + fail + ' failed ====');
  if (failures.length) { console.log('FAILURES:'); failures.forEach(f => console.log(' - ' + f)); }
  console.log('screenshots: ' + evidence.shots.map(s => s.name + ' (' + Math.round(s.bytes / 1024) + 'KB)').join(', '));
  await browser.close();
  process.exit(fail ? 1 : 0);
} catch (err) {
  console.error('E2E FATAL: ' + (err && err.stack || err));
  evidence.fatal = String(err && err.stack || err);
  try { fs.writeFileSync('.tmp/qa/logs/browser-evidence.json', JSON.stringify(evidence, null, 2)); } catch { /* ignore */ }
  try { await shot(page, 'fatal-state'); } catch { /* ignore */ }
  try { await browser.close(); } catch { /* ignore */ }
  process.exit(2);
}
