'use strict';
const assert = require('node:assert'), vm = require('node:vm'), fs = require('node:fs'), path = require('node:path'); const main = require('../runtime/codec.js');
// Load the page's own encoder/decoder from page.js by running it with a fake browser.
const sent = []; const port = { postMessage: (s) => sent.push(JSON.parse(s)), onmessage: null }; class XHR { open() {} send() {} get responseText() { return ''; } } class El {} const win = { XMLHttpRequest: XHR, Element: El, Blob, MessagePort, btoa, atob, location: { href: 'https://claude.ai/' }, setTimeout, clearTimeout, setInterval, clearInterval, HTMLAnchorElement: class { click() {} }, addEventListener() {}, URL: class extends URL {}, URLSearchParams, MessageChannel, performance, queueMicrotask, Uint8Array, Float64Array, ArrayBuffer, Map, Set, Date, RegExp, Error, BigInt, encodeURIComponent, console }; win.window = win.top = win.globalThis = win; vm.createContext(win);
let api; const cfg = { doc: 'D', secret: 'S', env: { platform: 'linux', arch: 'x', versions: { node: '1' } }, preload: [{ file: 'p', run: (require) => { api = require('electron'); api.contextBridge.exposeInMainWorld('x', { a: { f: async () => ({ n: 1 }) } }); } }] };
vm.runInContext(fs.readFileSync(path.join(__dirname, '../runtime/page.js'), 'utf8').trim(), win)(cfg, port, 'https://claude.ai/s');
const values = [undefined, null, 0, -0, NaN, Infinity, 'é\u2028"', true, 12n, new Date(5), /a+/gi, new Uint8Array([0, 255, 128]), new Float64Array([1.5, -2]), new Map([['k', { z: undefined }]]), new Set([1, [2]]), { a: [1, { b: null }], ['__proto__x']: 1 }, { $cda: 'spoof', v: 1 }, JSON.parse('{"__proto__":{"polluted":1}}')];
(async () => {
  for (const v of values) { const p = api.ipcRenderer.invoke('c', v); p.catch(() => {}); const m = sent.at(-1); assert.deepEqual(main.decode(m.a)[0], v); assert.equal(m.href, 'https://claude.ai/'); port.onmessage({ data: JSON.stringify({ k: 'reply', rid: m.rid, doc: 'D', v: main.encode(v) }) }); const back = await p; assert.deepEqual(main.encode(back), main.encode(v)); }
  assert.equal({}.polluted, undefined); assert.throws(() => main.encode(() => {}));
  const late = api.ipcRenderer.invoke('c'); let done = false; late.then(() => (done = true)); port.onmessage({ data: JSON.stringify({ k: 'reply', rid: sent.at(-1).rid, doc: 'OTHER', v: 1 }) }); await new Promise((r) => setTimeout(r, 5)); assert(!done, 'a reply for a previous page must be ignored');
  let got; api.ipcRenderer.on('ev', (e, a) => (got = a)); port.onmessage({ data: JSON.stringify({ k: 'msg', c: 'ev', a: main.encode([new Date(9)]) }) }); assert.equal(+got, 9); assert(Object.isFrozen(win.x.a)); assert.equal((await win.x.a.f()).n, 1);
  await require('./electron-unit.js')();
  console.log('unit ok:', values.length, 'value kinds'); process.exit(0);
})().catch((e) => { console.error('FAIL', e.message); process.exit(1); });
