'use strict';
// Boot test: real Claude Desktop package on the stand-in, drawn by Chromium. usage: node boot.js <resources> <node 24> <out dir>
const cp = require('node:child_process'), fs = require('node:fs'), path = require('node:path'); const [, , res, node, out] = process.argv;
(async () => {
  fs.rmSync(out, { recursive: true, force: true }); fs.mkdirSync(path.join(out, 'home'), { recursive: true }); const sock = path.join(out, 's'), logf = fs.openSync(path.join(out, 'main.txt'), 'w');
  const p = cp.spawn(node, [path.join(__dirname, '../runtime/boot.js'), res], { env: { ...process.env, HOME: path.join(out, 'home'), CDA_SOCKET: sock, CDA_KEY: 'test', CDA_TRACE: '1', CDA_REPORT: path.join(out, 'missing.txt') }, stdio: ['ignore', logf, logf] });
  let dead = null; p.on('exit', (c, s) => (dead = c ?? s)); while (!fs.existsSync(sock) && dead === null) await new Promise((r) => setTimeout(r, 50));
  const h = await require('./chromium-host.js')(sock, { log: (...a) => console.log('  ', ...a), stub: (r) => r.request().resourceType() === 'document' ? r.fulfill({ contentType: 'text/html', headers: { 'content-security-policy': "default-src 'none'; script-src 'self'; connect-src 'self'" }, body: '<!doctype html><title>placeholder</title><body>Local placeholder for claude.ai' }) : r.fulfill({ status: 404, body: '' }) });
  await new Promise((r) => setTimeout(r, +process.env.WAIT || 20000));
  console.log('main process', dead === null ? 'running' : `exited ${dead}`); console.log('windows', [...h.wins.values()].map((w) => ({ id: w.win, main: w.main, shown: !!w.shown, ...w.bounds })));
  for (const [id, vp] of h.views) { const v = await vp; console.log(`view ${id}`, v.url, 'visible', v.place?.visible, JSON.stringify(v.place?.bounds), '\n   exposed:', v.exposed.join(' ').slice(0, 700), '\n   errors:', v.errors.map((e) => e.slice(0, 200))); await v.page.screenshot({ path: path.join(out, `view${id}.png`), timeout: 4000 }).catch(() => {}); }
  // Round trip: call read-only desktop APIs from the page, through Claude's own preload, to the real backend.
  const main = [...(await Promise.all(h.views.values()))].find((v) => v.url.startsWith('https://claude.ai'));
  if (main) console.log('round trips', JSON.stringify(await main.page.evaluate(async () => { const out = { leaked: typeof window.__cdaPost, evalBlocked: (() => { try { eval('1'); return false; } catch { return true; } })(), ok: [], failed: [] };
    for (const ns of Object.keys(window).filter((k) => k.startsWith('claude.'))) for (const [i, api] of Object.entries(window[ns])) for (const [f, fn] of Object.entries(api || {})) if (typeof fn === 'function' && /^(get|is|has|list)[A-Z]\w*$/.test(f) && out.ok.length + out.failed.length < 400) {
      const r = await Promise.race([Promise.resolve().then(() => fn()).then((v) => ['ok', JSON.stringify(v)?.slice(0, 60)], (e) => ['failed', e.message.slice(0, 110)]), new Promise((r) => setTimeout(() => r(['failed', 'timeout']), 400))]); out[r[0]].push(`${ns}.${i}.${f} ${r[1]}`); }
    return out; }), null, 1));
  await h.close(); p.kill(); await new Promise((r) => setTimeout(r, 800)); if (dead === null) p.kill('SIGKILL'); process.exit(0);
})();
