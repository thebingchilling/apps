'use strict';
// The stand-in's main-process side against a scripted host: each case is a bug that once existed.
const assert = require('node:assert'), host = require('../runtime/host.js'), codec = require('../runtime/codec.js'); const wait = (ms) => new Promise((r) => setTimeout(r, ms));
module.exports = async () => {
  const out = []; let jar = [], evalReply = () => null; const reply = { 'cookies.get': () => jar, 'wc.eval': (m) => evalReply(m) };
  host.send = (m) => { out.push(m); if (m.id !== undefined && m.t !== undefined) { const f = reply[m.t]; Promise.resolve().then(() => { const p = host.pending.get(m.id); host.pending.delete(m.id); p?.resolve(f ? f(m) : true); }); } };
  const e = require('../runtime/electron.js')({ appPath: '/tmp', resources: '/tmp', pkg: { productName: 'Claude', version: '1.0.0' } }), ses = e.session.defaultSession, cleared = () => out.filter((m) => m.t === 'ses.clear').splice(0);
  // Clearing service workers must never touch cookies or storage.
  await ses.clearData({ dataTypes: ['serviceWorkers'], origins: ['https://claude.ai'] }); await ses.clearStorageData({ origin: 'app://x', storages: ['serviceworkers'] }); await ses.clearStorageData({ storages: ['cachestorage'] }); await ses.clearData({ dataTypes: ['localStorage'], origins: [] }); assert.equal(cleared().length, 0, 'a narrow clear must not wipe data');
  await ses.clearData({ dataTypes: ['localStorage', 'indexedDB'], origins: ['https://a.b'] }); assert.deepEqual(cleared().map((m) => [m.kinds, m.origins]), [[['localstorage', 'indexdb'], ['https://a.b']]]); await assert.rejects(ses.clearData({ excludeOrigins: ['https://a.b'] })); out.length = 0;
  await ses.clearStorageData(); assert.deepEqual(cleared().map((m) => [m.kinds, m.origins]), [[null, null]]);
  // Cookie changes made by the page are reported; one missed look is not a sign-out.
  const seen = []; ses.cookies.on('changed', (_e, c, why, gone) => seen.push(`${c.name}=${c.value} ${why} ${gone}`)); const k = (value) => ({ name: 'sessionKey', value, domain: '.claude.ai', path: '/' });
  await ses.cookies.check(); assert.equal(seen.length, 0); jar = [k('a')]; await ses.cookies.check(); jar = [k('b')]; await ses.cookies.check(); assert.deepEqual(seen.splice(0), ['sessionKey=a explicit false', 'sessionKey=a overwrite true', 'sessionKey=b explicit false']);
  jar = []; await ses.cookies.check(); assert.equal(seen.length, 0); jar = [k('b')]; await ses.cookies.check(); assert.equal(seen.length, 0, 'a blip is not a sign-out'); jar = []; await ses.cookies.check(); await ses.cookies.check(); assert.deepEqual(seen.splice(0), ['sessionKey=b explicit true']);
  // Keep-awake is tracked per kind.
  const P = e.powerSaveBlocker, a = P.start('prevent-app-suspension'), d = P.start('prevent-display-sleep'); out.length = 0; P.stop(a); assert.deepEqual(out.filter((m) => m.t === 'wake').map((m) => [m.on, m.type]), [[false, 'prevent-app-suspension']]); P.stop(d);
  // Promises from executeJavaScript are awaited, errors arrive, and navigation ends the wait.
  const wc = new e.BrowserWindow({ width: 900 }).webContents; evalReply = () => '$cda:wait'; const code = () => out.filter((m) => m.t === 'wc.eval').at(-1).code, rid = () => +/__cdaEval\((\d+)/.exec(code())[1];
  let p = wc.executeJavaScript('new Promise((r)=>r(5));'); await wait(5); wc.__evalDone({ rid: rid(), v: codec.encode(5) }); assert.equal(await p, 5); p = wc.executeJavaScript('x()'); await wait(5); wc.__evalDone({ rid: rid(), err: 'nope' }); await assert.rejects(p, /nope/); p = wc.executeJavaScript('later()'); await wait(5); wc.__event({ e: 'commit', url: 'https://claude.ai/x' }); await assert.rejects(p, /went away/);
  p = wc.executeJavaScript('slow()'); await wait(5); let who; e.app.once('render-process-gone', (_e, w, d) => (who = [w, d.reason])); wc.__event({ e: 'gone', reason: 'oom' }); await assert.rejects(p, /crashed/); assert.deepEqual([who[0] === wc, who[1]], [true, 'oom']);
  evalReply = () => 7; assert.equal(await wc.executeJavaScript('const q = 7; q'), 7); assert.equal(code(), 'const q = 7; q');
  // Back and forward follow the page's real history.
  wc.__event({ e: 'inpage', url: 'https://claude.ai/a', at: 0, hist: [{ url: 'https://claude.ai/a', title: '' }, { url: 'https://claude.ai/b', title: '' }] }); assert.equal(wc.canGoForward(), true); assert.equal(wc.canGoBack(), false);
};
