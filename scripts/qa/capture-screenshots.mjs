#!/usr/bin/env node
/* Capture clean, README-ready screenshots from a populated real-feed instance.
 * Usage: node scripts/qa/capture-screenshots.mjs
 * Env: QA_BASE_URL (default http://127.0.0.1:18090), QA_SHOTS_DIR (default .tmp/qa/shots),
 *      QA_PLAYWRIGHT_MODULE, QA_CHROME_PATH, QA_HOME.
 * Does not mutate the app. Captures to .tmp/qa/shots/readme-*.png.
 */
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const ROOT = process.cwd();
const BASE = process.env.QA_BASE_URL || 'http://127.0.0.1:18090';
const SHOTS = path.resolve(ROOT, process.env.QA_SHOTS_DIR || '.tmp/qa/shots');
const PLAYWRIGHT = process.env.QA_PLAYWRIGHT_MODULE || '/home/lao/Projects/202612 Pilot Project/.tmp/browser/node_modules/playwright';
const CHROME = process.env.QA_CHROME_PATH || '/home/lao/Projects/202612 Pilot Project/.tmp/chromium/chrome-linux/chrome';
process.env.HOME = process.env.QA_HOME || '/home/lao/Projects/202612 Pilot Project/.tmp/home';
fs.mkdirSync(SHOTS, { recursive: true });
const { chromium } = require(PLAYWRIGHT);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
let pass = 0; let fail = 0; const failures = [];
function check(name, cond, detail) { if (cond) { pass += 1; console.log('PASS ' + name + (detail ? '  [' + detail + ']' : '')); } else { fail += 1; failures.push(name + ' :: ' + (detail || '')); console.log('FAIL ' + name + (detail ? '  [' + detail + ']' : '')); } }
const shots = [];
const consoleErrors = []; const external = []; const pageErrors = [];
const wire = (p) => {
  p.on('console', m => { if (m.type() === 'error') consoleErrors.push(m.text()); });
  p.on('pageerror', e => pageErrors.push(String(e && e.message || e)));
  p.on('request', r => { if (!r.url().startsWith(BASE + '/') && !r.url().startsWith('data:')) external.push(r.url()); });
};
async function shot(p, name, fullPage) {
  const file = path.join(SHOTS, name + '.png');
  await p.screenshot({ path: file, fullPage: Boolean(fullPage), animations: 'disabled' });
  const bytes = fs.statSync(file).size;
  shots.push({ name: name + '.png', bytes, fullPage: Boolean(fullPage) });
  console.log('shot ' + name + '.png (' + Math.round(bytes / 1024) + ' KB)');
}
const browser = await chromium.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'] });
try {
  const desktop = await browser.newContext({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 1, reducedMotion: 'reduce', colorScheme: 'light' });
  await desktop.addInitScript(() => { window.__xss = undefined; window.__csp = []; document.addEventListener('securitypolicyviolation', e => window.__csp.push(e.violatedDirective)); });
  const dp = await desktop.newPage(); dp.setDefaultTimeout(20000); wire(dp);
  await dp.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  await dp.waitForFunction(() => document.querySelectorAll('#article-list .brief-item').length === 30 && !document.getElementById('article-list').hidden, null, { timeout: 25000 });
  await dp.waitForFunction(() => !document.getElementById('engine-value').textContent.includes('Checking'), null, { timeout: 10000 });
  await sleep(500);
  const state = await dp.evaluate(() => ({
    total: (document.getElementById('result-count').textContent.match(/of (\d+) stories/) || [])[1],
    cards: document.querySelectorAll('#article-list .brief-item').length,
    feeds: Array.from(document.querySelectorAll('#feeds-list .feed-name')).map(n => n.textContent),
    hasQA: /QA Hostile|QA Atom|QA Browser|QA Slow|QA LLM|example\.com\/hostile/.test(document.body.innerText),
    engine: document.getElementById('engine-value').textContent,
    width: document.querySelector('.briefing').getBoundingClientRect().width,
    overflow: document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1,
    xss: window.__xss === undefined ? 'undefined' : String(window.__xss), csp: window.__csp,
    height: document.documentElement.scrollHeight,
  }));
  check('clean populated state: 5 seeded feeds, 30 cards, no QA fixture text', state.feeds.length === 5 && state.cards === 30 && state.hasQA === false && Number(state.total) >= 100, JSON.stringify({ feeds: state.feeds, cards: state.cards, total: state.total, hasQA: state.hasQA }));
  check('heuristic engine, no overflow, no XSS/CSP', state.engine === 'Heuristic baseline' && state.overflow && state.xss === 'undefined' && state.csp.length === 0, JSON.stringify({ engine: state.engine, overflow: state.overflow }));
  await shot(dp, 'readme-desktop-1440-home');
  check('desktop full-page height reasonable for docs capture', state.height <= 16000, 'height=' + state.height);
  if (state.height <= 16000) await shot(dp, 'readme-desktop-1440-full', true);
  // Why these scores open on the top story
  await dp.locator('#article-list .why-summary').first().click();
  await dp.waitForFunction(() => { const d = document.querySelector('#article-list details.why'); return d && d.open; });
  await dp.evaluate(() => window.scrollTo(0, 0));
  await sleep(250);
  await shot(dp, 'readme-desktop-1440-why');
  await dp.locator('#article-list .why-summary').first().click();
  await dp.waitForFunction(() => { const d = document.querySelector('#article-list details.why'); return d && !d.open; });
  // Technology category
  await Promise.all([
    dp.waitForResponse(r => r.url().startsWith(BASE + '/api/articles') && r.url().includes('category=TECHNOLOGY'), { timeout: 15000 }),
    dp.locator('.category-tab[data-category="TECHNOLOGY"]').click(),
  ]);
  await dp.waitForFunction(() => { const items = Array.from(document.querySelectorAll('#article-list .brief-item')); return items.length > 0 && items.every(i => (i.querySelector('.category-tag') || {}).textContent === 'Technology'); }, null, { timeout: 10000 });
  await dp.evaluate(() => window.scrollTo(0, 0));
  await sleep(300);
  await shot(dp, 'readme-desktop-1440-technology');
  const tech = await dp.evaluate(() => ({ total: (document.getElementById('result-count').textContent.match(/(?:of )?(\d+) stor/) || [])[1], count: document.getElementById('result-count').textContent, n: document.querySelectorAll('#article-list .brief-item').length }));
  check('technology filter populated for screenshot', tech.n > 0 && Number(tech.total) > 0, JSON.stringify(tech));
  check('desktop: no console errors, page errors, external requests', consoleErrors.length === 0 && pageErrors.length === 0 && external.length === 0, JSON.stringify({ c: consoleErrors, p: pageErrors, e: external }));

  // Mobile
  const mobile = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, reducedMotion: 'reduce', colorScheme: 'light' });
  await mobile.addInitScript(() => { window.__xss = undefined; });
  const mp = await mobile.newPage(); mp.setDefaultTimeout(20000); wire(mp);
  await mp.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  await mp.waitForFunction(() => document.querySelectorAll('#article-list .brief-item').length === 30 && !document.getElementById('article-list').hidden, null, { timeout: 25000 });
  await sleep(500);
  const mInfo = await mp.evaluate(() => ({ overflow: document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1, cards: document.querySelectorAll('#article-list .brief-item').length, xss: window.__xss === undefined ? 'undefined' : String(window.__xss) }));
  check('mobile: 30 cards, no overflow, no XSS', mInfo.cards === 30 && mInfo.overflow && mInfo.xss === 'undefined', JSON.stringify(mInfo));
  await shot(mp, 'readme-mobile-390-home');
  await mp.locator('#interests-panel').scrollIntoViewIfNeeded();
  await sleep(400);
  await shot(mp, 'readme-mobile-390-profile');
  await mp.locator('#feeds-panel').scrollIntoViewIfNeeded();
  await sleep(400);
  const mFeeds = await mp.evaluate(() => ({ overflow: document.documentElement.scrollWidth <= document.documentElement.clientWidth + 1, feeds: document.querySelectorAll('#feeds-list .feed-item').length }));
  check('mobile: profile/feeds panels render without overflow', mFeeds.overflow && mFeeds.feeds === 5, JSON.stringify(mFeeds));
  await shot(mp, 'readme-mobile-390-feeds');
  check('mobile: no console errors / external requests', consoleErrors.length === 0 && external.length === 0 && pageErrors.length === 0, JSON.stringify({ c: consoleErrors, e: external, p: pageErrors }));
  fs.writeFileSync('.tmp/qa/logs/readme-shots-evidence.json', JSON.stringify({ state, tech, mInfo, mFeeds, shots, consoleErrors, external, pageErrors }, null, 2));
  console.log('\n==== SHOTS SUMMARY: ' + pass + ' passed, ' + fail + ' failed ====');
  if (failures.length) { console.log('FAILURES:'); failures.forEach(f => console.log(' - ' + f)); }
  await browser.close();
  process.exit(fail ? 1 : 0);
} catch (e) {
  console.error('FATAL: ' + (e && e.stack || e));
  try { await browser.close(); } catch { /* ignore */ }
  process.exit(2);
}
