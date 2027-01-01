'use strict';
// Test window host: plays the Android app's part, drawing each Electron WebContents as a Chromium page.
// Custom schemes become https://<host>.<scheme>.cda.invalid because a stock browser cannot register them.
const net = require('node:net'), fs = require('node:fs'), path = require('node:path'), crypto = require('node:crypto');
const { chromium } = require('playwright');
const codec = require('../runtime/codec.js');
const map = (u) => { const m = /^([a-z][a-z0-9+.-]*):\/\/([^/?#]*)(.*)$/i.exec(u); return !m || /^https?$/.test(m[1]) ? u : `https://${m[2] || 'local'}.${m[1]}.cda.invalid${m[3] || '/'}`; };
const unmap = (u) => { const m = /^https:\/\/(.*)\.([a-z0-9+-]+)\.cda\.invalid(.*)$/.exec(u); return m ? `${m[2]}://${m[1] === 'local' ? '' : m[1]}${m[3]}` : u; };
module.exports = async (sock, { stub, log = () => {}, viewport = { width: 1200, height: 800 }, mobile = false, more = {} }) => {
  const s = net.connect(sock), views = new Map(), wins = new Map(), fetches = new Map(), asks = new Map(), jar = []; let n = 0;
  const send = (m) => s.write(JSON.stringify(m) + '\n'); const browser = await chromium.launch(); const ctx = await browser.newContext({ viewport, hasTouch: mobile, deviceScaleFactor: mobile ? 2 : 1, ignoreHTTPSErrors: true, serviceWorkers: 'block' });
  const mk = async (m) => {
    const page = await ctx.newPage(); const setUa = async (ua) => { if (ua) await (await ctx.newCDPSession(page)).send('Emulation.setUserAgentOverride', { userAgent: ua }); }; await setUa(m.ua); const v = { page, cfg: m, doc: 0, exposed: [], errors: [], sync: new Map(), url: '' };
    page.on('console', (c) => send({ t: 'wc.event', wc: m.wc, e: 'console', level: c.type(), message: c.text() })); page.on('pageerror', (e) => { v.errors.push(String(e)); send({ t: 'wc.event', wc: m.wc, e: 'console', level: 'error', message: 'uncaught ' + e }); });
    page.on('framenavigated', (f) => { if (f === page.mainFrame() && f.url() !== 'about:blank') { v.url = unmap(f.url()); send({ t: 'wc.event', wc: m.wc, e: 'commit', url: v.url }); } });
    page.on('domcontentloaded', () => send({ t: 'wc.event', wc: m.wc, e: 'dom' })); page.on('load', () => { send({ t: 'wc.event', wc: m.wc, e: 'finish' }); send({ t: 'wc.event', wc: m.wc, e: 'paint' }); });
    if (!m.direct) await page.exposeBinding('__cdaPost', ({ frame }, text) => { if (frame !== page.mainFrame()) return; const x = JSON.parse(text); if (x.t === 'ready') { v.exposed = x.exposed; return; } if (x.t === 'preload-error') { v.errors.push(x.message); log('preload error', x.message); return; } if (x.t === 'open') return send({ t: 'wc.open', wc: m.wc, url: x.url, top: true }); send({ ...x, wc: m.wc, url: unmap(frame.url()) }); });
    await page.addInitScript(m.script);
    await page.route('**/*', async (route) => { const q = route.request(), u = unmap(q.url());
      if (u.endsWith('/__cda_sync__')) { const b = JSON.parse(q.postData()), rid = `s${++n}`; if (b.secret !== m.secret) return route.abort(); v.sync.set(rid, (r) => route.fulfill({ contentType: 'application/json', body: JSON.stringify(r) }).catch(() => {})); return send({ t: 'ipc', k: 'sync', wc: m.wc, c: b.c, a: b.a, rid, doc: b.doc, url: v.url }); }
      if (!m.direct && q.isNavigationRequest() && q.frame() === page.mainFrame() && v.url && v.url !== u) { const id = `n${++n}`; const ok = await new Promise((y) => { asks.set(id, y); send({ t: 'ask.navigate', rid: id, wc: m.wc, url: u }); }); if (!ok) return route.fulfill({ status: 204 }).catch(() => {}); }
      if (!m.direct && u.startsWith('https://claude.ai/') && stub) return stub(route, u);
      if (m.direct) { const rid = `q${++n}`, main = q.isNavigationRequest() && q.frame() === page.mainFrame(); const r = await new Promise((y) => { asks.set(rid, y); send({ t: 'ask.request', rid, wc: m.wc, url: u, method: q.method(), headers: q.headers(), type: main ? 'mainFrame' : q.isNavigationRequest() ? 'subFrame' : q.resourceType() }); }); if (r !== 'ok') return route.fulfill({ status: 403, body: '' }); const to = await stub(route, u, q);
        if (to?.redirect) { const id = `n${++n}`, ok = await new Promise((y) => { asks.set(id, y); send({ t: 'ask.navigate', rid: id, wc: m.wc, url: to.redirect, redirect: true }); }); await route.fulfill({ status: 204 }).catch(() => {}); if (ok) page.goto(to.redirect).catch(() => {}); } return; }
      const rid = `f${++n}`; fetches.set(rid, { route, d: [] }); send({ t: 'fetch', rid, wc: m.wc, url: u, method: q.method(), headers: q.headers(), type: { document: 'mainFrame' }[q.resourceType()] || q.resourceType(), body: q.postDataBuffer()?.toString('base64') }); });
    return v; };
  const on = { 'wc.create': (m) => views.set(m.wc, mk(m)),
    'wc.load': async (m) => { const v = await views.get(m.wc); send({ t: 'wc.event', wc: m.wc, e: 'start', url: m.url }); try { await v.page.goto(map(m.url), { waitUntil: 'load', timeout: 15000 }); send({ re: m.id, result: {} }); } catch (e) { log('load failed', m.url, e.message.split('\n')[0]); send({ re: m.id, result: { error: 'ERR_FAILED' } }); } },
    'wc.post': async (m) => { const v = await views.get(m.wc); v?.page.evaluate((x) => window.__cdaReceive?.(x), m.m).catch(() => {}); },
    'ipc.reply': async (m) => { const v = await views.get(m.wc), y = v?.sync.get(m.rid); if (y) { v.sync.delete(m.rid); return y({ v: m.v, err: m.err }); } v?.page.evaluate((x) => window.__cdaReceive?.(x), { k: 'reply', rid: m.rid, v: m.v, err: m.err, doc: m.doc }).catch(() => {}); },
    'request.answer': (m) => { asks.get(m.rid)?.(m.r); asks.delete(m.rid); }, answer: (m) => { asks.get(m.rid)?.(m.ok); asks.delete(m.rid); },
    'wc.eval': async (m) => { const v = await views.get(m.wc); try { const r = await v.page.evaluate((c) => (0, eval)(c), m.code); send({ re: m.id, result: codec.encode(r) }); } catch (e) { send({ re: m.id, error: e.message }); } }, 'wc.css': (m) => send({ re: m.id, result: true }),
    'wc.destroy': async (m) => { const v = await views.get(m.wc); views.delete(m.wc); v?.page.close().catch(() => {}); }, 'wc.place': async (m) => { const v = await views.get(m.wc); if (v) v.place = m; },
    'win.create': (m) => wins.set(m.win, m), 'win.show': (m) => { const w = wins.get(m.win); if (w) w.shown = true; }, 'win.destroy': (m) => wins.delete(m.win),
    'fetch.head': (m) => { const f = fetches.get(m.rid); if (f) f.h = m; }, 'fetch.data': (m) => fetches.get(m.rid)?.d.push(Buffer.from(m.d, 'base64')), 'fetch.end': (m) => { const f = fetches.get(m.rid); if (!f) return; fetches.delete(m.rid); if (m.error || !f.h) { log('fetch failed', unmap(f.route.request().url()).slice(0, 140), m.error); return f.route.abort().catch(() => {}); } const h = {}; for (const [k, x] of f.h.headers) h[k] = h[k] ? h[k] + '\n' + x : x; f.route.fulfill({ status: f.h.status, headers: h, body: Buffer.concat(f.d) }).catch(() => {}); },
    'cookies.get': (m) => send({ re: m.id, result: jar.filter((c) => !m.filter.name || c.name === m.filter.name) }), 'cookies.set': (m) => { jar.push(m.cookie); send({ re: m.id, result: true }); }, 'cookies.header': (m) => send({ re: m.id, result: '' }) };
  Object.assign(on, more);
  let buf = ''; s.setEncoding('utf8'); s.on('data', (d) => { buf += d; const l = buf.split('\n'); buf = l.pop(); for (const x of l) { const m = JSON.parse(x); if (on[m.t]) on[m.t](m); else if (m.id) send({ re: m.id, result: null }); } }); s.on('error', () => {});
  return { views, wins, send, close: () => { s.destroy(); return browser.close(); } };
};
