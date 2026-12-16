#!/usr/bin/env node
/* LLM engine visibility check on the second QA instance (18091, auto mode + fake OpenAI on 18092):
 *   - LLM failures in auto mode -> every card shows the "Heuristic fallback" badge, the masthead says
 *     "LLM review / Auto mode · heuristic fallback ready", and "Why these scores" names the fallback engine;
 *   - valid LLM JSON -> cards show the "LLM" badge and the footnote names the model;
 *   - hostile literal <script> text in an LLM-reviewed title is still rendered as text (no XSS).
 * Usage: node scripts/qa/llm-badge-check.mjs   (requires app 18091 in auto mode + fake LLM 18092)
 */
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const ROOT = process.cwd();
const BASE = process.env.QA_LLM_BASE_URL || 'http://127.0.0.1:18091';
const FAKE = process.env.QA_FAKE_LLM_URL || 'http://127.0.0.1:18092';
const SHOTS = path.resolve(ROOT, process.env.QA_SHOTS_DIR || '.tmp/qa/shots');
const PLAYWRIGHT = process.env.QA_PLAYWRIGHT_MODULE || '/home/lao/Projects/202612 Pilot Project/.tmp/browser/node_modules/playwright';
const CHROME = process.env.QA_CHROME_PATH || '/home/lao/Projects/202612 Pilot Project/.tmp/chromium/chrome-linux/chrome';
process.env.HOME = process.env.QA_HOME || '/home/lao/Projects/202612 Pilot Project/.tmp/home';
fs.mkdirSync(SHOTS, { recursive: true });
const { chromium } = require(PLAYWRIGHT);
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
let pass = 0; let fail = 0; const failures = []; const evidence = { shots: [] };
function check(name, cond, detail) { if (cond) { pass += 1; console.log('PASS ' + name + (detail ? '  [' + detail + ']' : '')); } else { fail += 1; failures.push(name + ' :: ' + (detail || '')); console.log('FAIL ' + name + (detail ? '  [' + detail + ']' : '')); } }
async function req(url, opts = {}) {
  const init = { method: opts.method || 'GET', headers: {} };
  if (opts.body !== undefined) { init.body = JSON.stringify(opts.body); init.headers['Content-Type'] = 'application/json'; }
  const r = await fetch(url, init); const text = await r.text(); let json = null; try { json = JSON.parse(text); } catch { /* ignore */ }
  return { status: r.status, json, text };
}
const api = (p, o) => req(BASE + p, o);
const setFake = async (m) => (await req(FAKE + '/__mode?m=' + encodeURIComponent(m))).json.mode;
const total = (await api('/api/articles?limit=1')).json.total;
const browser = await chromium.launch({ executablePath: CHROME, headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const ctx = await browser.newContext({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 1, reducedMotion: 'reduce', colorScheme: 'light' });
await ctx.addInitScript(() => { window.__xss = undefined; window.__csp = []; window.__dialogs = []; document.addEventListener('securitypolicyviolation', e => window.__csp.push(e.violatedDirective)); });
const page = await ctx.newPage(); page.setDefaultTimeout(15000);
const consoleErrors = []; const external = []; const pageErrors = [];
page.on('console', m => { if (m.type() === 'error') consoleErrors.push(m.text()); });
page.on('pageerror', e => pageErrors.push(String(e && e.message || e)));
page.on('request', r => { if (!r.url().startsWith(BASE + '/') && !r.url().startsWith('data:')) external.push(r.url()); });
page.on('dialog', async d => { evidence.dialogs = evidence.dialogs || []; evidence.dialogs.push(d.message()); try { await d.dismiss(); } catch { /* ignore */ } });
try {
  // ---------- 1. auto fallback: invalid LLM JSON ----------
  console.log('== 1. Auto mode with a failing LLM endpoint ==');
  await setFake('invalid-json');
  const fallbackRerun = await api('/api/reviews/rerun', { method: 'POST' });
  check('auto fallback rerun: all ' + total + ' stories reviewed via heuristic fallback (failed=0)', fallbackRerun.status === 200 && fallbackRerun.json.attempted === total && fallbackRerun.json.reviewed === total && fallbackRerun.json.failed === 0 && fallbackRerun.json.fallbackUsed === total, JSON.stringify(fallbackRerun.json));
  await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  await page.waitForFunction((n) => document.querySelectorAll('#article-list .brief-item').length === n, total, { timeout: 20000 });
  await sleep(350);
  const fb = await page.evaluate(() => ({
    cards: document.querySelectorAll('#article-list .brief-item').length,
    badges: Array.from(document.querySelectorAll('#article-list .engine-badge')).map(b => ({ cls: b.className, text: b.textContent.trim() })),
    engineValue: document.getElementById('engine-value').textContent,
    engineDetail: document.getElementById('engine-detail').textContent,
    summary: (document.querySelector('#article-list .brief-summary') || {}).textContent || '',
  }));
  check('masthead shows LLM review + fallback ready', fb.engineValue === 'LLM review' && fb.engineDetail === 'Auto mode · heuristic fallback ready', fb.engineValue + ' / ' + fb.engineDetail);
  check('every card badge says "Heuristic fallback" (engine-badge--fallback)', fb.cards === total && fb.badges.length === total && fb.badges.every(b => /engine-badge--fallback/.test(b.cls) && /Heuristic fallback/.test(b.text)), JSON.stringify(fb.badges.slice(0, 2)));
  check('fallback review content is the heuristic result, not the fake LLM output', /^Heuristic baseline review/.test(fb.summary) && !/^Fake LLM/.test(fb.summary), fb.summary.slice(0, 70));
  await page.locator('#article-list .why-summary').first().click();
  await page.waitForFunction(() => { const d = document.querySelector('#article-list details.why'); return d && d.open; });
  const whyFb = await page.evaluate(() => { const d = document.querySelector('#article-list details.why'); return { footnote: (d.querySelector('.why-footnote') || {}).textContent || '', rationales: Array.from(d.querySelectorAll('.rationale-text')).map(n => n.textContent) }; });
  check('"Why these scores" footnote names the fallback engine (and no model)', /Engine: Heuristic fallback/.test(whyFb.footnote) && !/fake-model/.test(whyFb.footnote) && /Matched interests|Formula/.test(whyFb.rationales.join(' ')), whyFb.footnote);
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(200);
  await page.screenshot({ path: path.join(SHOTS, 'llm-18091-fallback.png'), animations: 'disabled' });
  evidence.shots.push('llm-18091-fallback.png');
  evidence.fallback = { rerun: fallbackRerun.json, ui: { engineValue: fb.engineValue, engineDetail: fb.engineDetail, badges: fb.badges.slice(0, 2), why: whyFb } };

  // hostile literal markup on an LLM-reviewed card: search for it and confirm text-only rendering
  await Promise.all([
    page.waitForResponse(r => r.url().startsWith(BASE + '/api/articles') && r.url().includes('q='), { timeout: 15000 }),
    page.locator('#search-input').fill('AI policy briefing'),
  ]);
  await page.waitForFunction(() => document.querySelectorAll('#article-list .brief-item').length === 1, null, { timeout: 10000 });
  await sleep(250);
  const inj = await page.evaluate(() => {
    const item = document.querySelector('#article-list .brief-item'); const card = item.querySelector('.brief-card');
    const el = document.getElementById(card.getAttribute('aria-labelledby')); const clone = el.cloneNode(true); clone.querySelectorAll('.headline-ext, .sr-only').forEach(n => n.remove());
    return { title: clone.textContent.trim(), scripts: document.querySelectorAll('#article-list script').length, xss: window.__xss === undefined ? 'undefined' : String(window.__xss), csp: window.__csp, dialogs: (window.__dialogs || []).length, badge: (item.querySelector('.engine-badge') || {}).textContent || '' };
  });
  check('LLM-reviewed card with literal <script> title renders as text (no XSS, no CSP violation)', inj.title === 'AI policy briefing <script>window.__xss=llm</script> for regulators' && inj.scripts === 0 && inj.xss === 'undefined' && inj.csp.length === 0 && inj.dialogs === 0 && /Heuristic fallback/.test(inj.badge), JSON.stringify({ title: inj.title, scripts: inj.scripts, xss: inj.xss, badge: inj.badge }));
  await page.screenshot({ path: path.join(SHOTS, 'llm-18091-fallback-injection-text.png'), animations: 'disabled' });
  evidence.shots.push('llm-18091-fallback-injection-text.png');
  evidence.injection = inj;
  await page.locator('#active-filters .filter-chip--search').click();
  await page.waitForFunction((n) => document.querySelectorAll('#article-list .brief-item').length === n, total, { timeout: 10000 });
  await sleep(300);

  // ---------- 2. valid LLM JSON: engine llm + model visible ----------
  console.log('== 2. Auto mode with a valid LLM endpoint ==');
  await setFake('valid');
  const llmRerun = await api('/api/reviews/rerun', { method: 'POST' });
  check('valid LLM rerun: all ' + total + ' stories reviewed by LLM (fallbackUsed=0)', llmRerun.status === 200 && llmRerun.json.attempted === total && llmRerun.json.reviewed === total && llmRerun.json.failed === 0 && llmRerun.json.fallbackUsed === 0, JSON.stringify(llmRerun.json));
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForFunction((n) => document.querySelectorAll('#article-list .brief-item').length === n, total, { timeout: 20000 });
  await sleep(350);
  const llm = await page.evaluate(() => ({
    cards: document.querySelectorAll('#article-list .brief-item').length,
    badges: Array.from(document.querySelectorAll('#article-list .engine-badge')).map(b => ({ cls: b.className, text: b.textContent.trim() })),
    engineValue: document.getElementById('engine-value').textContent,
    engineDetail: document.getElementById('engine-detail').textContent,
    summary: (document.querySelector('#article-list .brief-summary') || {}).textContent || '',
  }));
  check('every card badge says "LLM" after a valid review (engine-badge--llm)', llm.cards === total && llm.badges.length === total && llm.badges.every(b => /engine-badge--llm/.test(b.cls) && /^Review engine: LLM$/.test(b.text)), JSON.stringify(llm.badges.slice(0, 2)));
  check('LLM review content is the fake LLM output with model recorded', /^Fake LLM review:/.test(llm.summary) && llm.engineValue === 'LLM review', llm.summary.slice(0, 70));
  await page.locator('#article-list .why-summary').first().click();
  await page.waitForFunction(() => { const d = document.querySelector('#article-list details.why'); return d && d.open; });
  const whyLlm = await page.evaluate(() => { const d = document.querySelector('#article-list details.why'); return { footnote: (d.querySelector('.why-footnote') || {}).textContent || '', rationales: Array.from(d.querySelectorAll('.rationale-text')).map(n => n.textContent) }; });
  check('"Why these scores" footnote names Engine: LLM (fake-model)', /Engine: LLM \(fake-model\)/.test(whyLlm.footnote) && /Fake LLM relevance:/.test(whyLlm.rationales.join(' ')), whyLlm.footnote);
  await page.evaluate(() => window.scrollTo(0, 0));
  await sleep(200);
  await page.screenshot({ path: path.join(SHOTS, 'llm-18091-valid.png'), animations: 'disabled' });
  evidence.shots.push('llm-18091-valid.png');
  evidence.llm = { rerun: llmRerun.json, ui: { engineValue: llm.engineValue, engineDetail: llm.engineDetail, badges: llm.badges.slice(0, 2), why: whyLlm } };

  check('no console errors, page errors or external requests on 18091', consoleErrors.length === 0 && pageErrors.length === 0 && external.length === 0, JSON.stringify({ c: consoleErrors, p: pageErrors, e: external }));
  await setFake('valid');
  evidence.summary = { pass, fail };
  fs.writeFileSync('.tmp/qa/logs/llm-badge-evidence.json', JSON.stringify(evidence, null, 2));
  console.log('\n==== LLM BADGE SUMMARY: ' + pass + ' passed, ' + fail + ' failed ====');
  if (failures.length) { console.log('FAILURES:'); failures.forEach(f => console.log(' - ' + f)); }
  await browser.close();
  process.exit(fail ? 1 : 0);
} catch (e) {
  console.error('FATAL: ' + (e && e.stack || e));
  try { fs.writeFileSync('.tmp/qa/logs/llm-badge-evidence.json', JSON.stringify({ ...evidence, fatal: String(e && e.stack || e) }, null, 2)); } catch { /* ignore */ }
  try { await browser.close(); } catch { /* ignore */ }
  process.exit(2);
}
