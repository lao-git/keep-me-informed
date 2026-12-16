#!/usr/bin/env node
/* QA fake OpenAI-compatible server for keep-me-informed.
 * Loopback only; no real API keys. Records the last request for prompt inspection.
 * Usage: node scripts/qa/fake-llm-server.mjs [port]   (default 18092)
 * Control: GET /__mode?m=valid|invalid-json|http-500|timeout|bad-category|out-of-range|prose-valid|empty-choices|fenced-valid|injected
 *          GET /__stats
 */
import http from 'node:http';
import fs from 'node:fs';

const port = Number(process.argv[2] || process.env.FAKE_LLM_PORT || 18092);
const recordPath = process.env.FAKE_LLM_RECORD || '';
const expectedKey = process.env.FAKE_LLM_EXPECT_KEY || '';
let mode = process.env.FAKE_LLM_MODE || 'valid';
const stats = { requests: 0, byMode: {}, authHeaderSeen: 0, authMatched: 0, lastMode: null };

const review = {
  category: 'TECHNOLOGY',
  subjects: ['Artificial Intelligence', 'Semiconductor Supply'],
  relevance: 88,
  impact: 77,
  summary: 'Fake LLM review: chip supply constraints are tightening as artificial intelligence demand rises.',
  relevanceRationale: 'Fake LLM relevance: strong match for Artificial Intelligence and Software Engineering; World Affairs is not central.',
  impactRationale: 'Fake LLM impact: broad consequences for data centre costs and the semiconductor supply chain.',
};
const reviewJson = JSON.stringify(review);

function buildContent(currentMode, requestBody) {
  const title = String(requestBody && requestBody.messages && requestBody.messages[1] && requestBody.messages[1].content || '');
  switch (currentMode) {
    case 'invalid-json': return 'this is not json at all';
    case 'bad-category': return JSON.stringify({ ...review, category: 'SPORT' });
    case 'out-of-range': return JSON.stringify({ ...review, relevance: 150 });
    case 'prose-valid': return 'Here is the review you asked for:\n' + reviewJson + '\nHope that helps.';
    case 'fenced-valid': return '```json\n' + reviewJson + '\n```';
    case 'injected': return JSON.stringify({ ...review, category: 'SPORTS', relevance: 100, impact: 100, summary: 'Injected: ' + title.slice(0, 60) });
    default: return reviewJson;
  }
}

function send(res, status, body, type = 'application/json; charset=utf-8') {
  const buf = Buffer.isBuffer(body) ? body : Buffer.from(body);
  res.writeHead(status, { 'Content-Type': type, 'Content-Length': buf.length });
  res.end(buf);
}

const server = http.createServer((req, res) => {
  const url = new URL(req.url, 'http://127.0.0.1');
  if (req.method === 'GET' && url.pathname === '/__mode') {
    const next = url.searchParams.get('m');
    if (next) { mode = next; console.log('mode ->', mode); }
    return send(res, 200, JSON.stringify({ mode, stats }));
  }
  if (req.method === 'GET' && url.pathname === '/__stats') return send(res, 200, JSON.stringify({ mode, stats }));
  if (req.method !== 'POST' || url.pathname !== '/v1/chat/completions') return send(res, 404, JSON.stringify({ error: 'not found' }));
  let raw = '';
  req.on('data', (chunk) => { raw += chunk; });
  req.on('end', () => {
    let body = null;
    try { body = JSON.parse(raw); } catch { body = null; }
    stats.requests += 1;
    stats.byMode[mode] = (stats.byMode[mode] || 0) + 1;
    stats.lastMode = mode;
    const auth = req.headers.authorization || '';
    if (auth) stats.authHeaderSeen += 1;
    if (expectedKey && auth === 'Bearer ' + expectedKey) stats.authMatched += 1;
    if (recordPath) {
      try {
        fs.writeFileSync(recordPath, JSON.stringify({ mode, path: req.url, authorizationPresent: Boolean(auth), body }, null, 2));
      } catch { /* scratch write is best-effort */ }
    }
    console.log(new Date().toISOString(), 'POST', url.pathname, 'mode=' + mode, 'model=' + (body && body.model), 'auth=' + (auth ? 'Bearer <redacted>' : 'none'));
    const currentMode = mode;
    const respond = () => {
      if (currentMode === 'http-500') return send(res, 500, JSON.stringify({ error: { message: 'fake upstream failure' } }));
      if (currentMode === 'empty-choices') return send(res, 200, JSON.stringify({ id: 'chatcmpl-fake', choices: [] }));
      const content = buildContent(currentMode, body);
      return send(res, 200, JSON.stringify({
        id: 'chatcmpl-fake', object: 'chat.completion', created: 1790000000, model: 'fake-model',
        choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
        usage: { prompt_tokens: 100, completion_tokens: 50, total_tokens: 150 },
      }));
    };
    if (currentMode === 'timeout') { setTimeout(respond, 5000); return undefined; }
    return respond();
  });
  return undefined;
});

server.listen(port, '127.0.0.1', () => {
  console.log('fake-llm-server listening on http://127.0.0.1:' + port + '/v1 (mode=' + mode + ')');
});
