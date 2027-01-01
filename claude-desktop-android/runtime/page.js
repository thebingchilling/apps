// Runs at document start in each page: gives Claude's preload scripts Electron's renderer API.
// Called as (cfg, port, syncUrl) by the script that wrap.js builds. `port` must be unreachable from page script afterwards.
(function (cfg, port, syncUrl) {
  'use strict';
  const post = typeof port === 'function' ? port : port.postMessage.bind(port);
  const T = '$cda', JP = JSON.parse, JS = JSON.stringify, XHR = XMLHttpRequest, B64 = btoa, UNB = atob, EU = encodeURIComponent, xopen = XHR.prototype.open, xsend = XHR.prototype.send, xtext = Object.getOwnPropertyDescriptor(XHR.prototype, 'responseText').get;
  const b64 = (u) => { let s = ''; for (let i = 0; i < u.length; i += 32768) s += String.fromCharCode.apply(null, u.subarray(i, i + 32768)); return B64(s); };
  const enc = (v, seen = new Set()) => {
    if (v === undefined) return { [T]: 'u' }; if (v === null || typeof v === 'string' || typeof v === 'boolean') return v;
    if (typeof v === 'number') return Number.isFinite(v) && !Object.is(v, -0) ? v : { [T]: 'n', v: Object.is(v, -0) ? '-0' : String(v) };
    if (typeof v === 'bigint') return { [T]: 'b', v: String(v) }; if (typeof v === 'function' || typeof v === 'symbol') throw new Error('An object could not be cloned.');
    if (seen.has(v)) throw new Error('Cyclic values are not supported over IPC'); seen.add(v);
    try {
      if (v instanceof Date) return { [T]: 'd', v: v.getTime() }; if (v instanceof RegExp) return { [T]: 'r', v: v.source, f: v.flags }; if (v instanceof Error) return { [T]: 'e', n: v.name, m: v.message, s: v.stack };
      if (v instanceof ArrayBuffer) return { [T]: 'a', k: 'ArrayBuffer', v: b64(new Uint8Array(v)) }; if (ArrayBuffer.isView(v)) return { [T]: 'a', k: v.constructor.name, v: b64(new Uint8Array(v.buffer, v.byteOffset, v.byteLength)) };
      if (v instanceof Map) return { [T]: 'm', v: [...v].map(([a, b]) => [enc(a, seen), enc(b, seen)]) }; if (v instanceof Set) return { [T]: 's', v: [...v].map((x) => enc(x, seen)) }; if (Array.isArray(v)) return v.map((x) => enc(x, seen));
      const o = {}; for (const k of Object.keys(v)) Object.defineProperty(o, k, { value: enc(v[k], seen), writable: true, enumerable: true, configurable: true }); return T in o ? { [T]: 'o', v: Object.entries(o) } : o;
    } finally { seen.delete(v); } };
  const dec = (v) => { if (v === null || typeof v !== 'object') return v; if (Array.isArray(v)) return v.map(dec);
    switch (v[T]) { case undefined: { const o = {}; for (const k of Object.keys(v)) Object.defineProperty(o, k, { value: dec(v[k]), writable: true, enumerable: true, configurable: true }); return o; }
      case 'u': return undefined; case 'n': return v.v === '-0' ? -0 : Number(v.v); case 'b': return BigInt(v.v); case 'd': return new Date(v.v); case 'r': return new RegExp(v.v, v.f); case 'e': { const e = new Error(v.m); e.name = v.n; return e; }
      case 'm': return new Map(v.v.map(([a, b]) => [dec(a), dec(b)])); case 's': return new Set(v.v.map(dec)); case 'o': return Object.fromEntries(v.v.map(([k, x]) => [k, dec(x)]));
      case 'a': { const s = UNB(v.v), u = new Uint8Array(s.length); for (let i = 0; i < s.length; i++) u[i] = s.charCodeAt(i); if (v.k === 'ArrayBuffer') return u.buffer; const C = globalThis[v.k]; return new C(u.buffer); } } };
  class Emitter { #l = new Map(); on(e, f) { (this.#l.get(e) || this.#l.set(e, []).get(e)).push(f); return this; } addListener(e, f) { return this.on(e, f); } once(e, f) { const g = (...a) => { this.off(e, g); f(...a); }; g.f = f; return this.on(e, g); } off(e, f) { const l = this.#l.get(e); if (l) { const i = l.findIndex((x) => x === f || x.f === f); if (i >= 0) this.#l.set(e, l.filter((_, j) => j !== i)); } return this; } removeListener(e, f) { return this.off(e, f); } removeAllListeners(e) { e === undefined ? this.#l.clear() : this.#l.delete(e); return this; } emit(e, ...a) { const l = this.#l.get(e) || []; for (const f of l) try { f(...a); } catch (x) { setTimeout(() => { throw x; }); } return l.length > 0; } listenerCount(e) { return (this.#l.get(e) || []).length; } setMaxListeners() { return this; } }
  const pend = new Map(), ports = new Map(); let n = 0; const doc = cfg.doc;
  const link = (id, p) => { ports.set(id, p); p.onmessage = (e) => post(JS({ t: 'port', id, a: enc(e.data) })); };
  const ipc = new Emitter(); const E = { sender: ipc, senderId: 0, ports: [] };
  Object.assign(ipc, {
    invoke: (c, ...a) => new Promise((res, rej) => { const rid = ++n; let m; try { m = JS({ t: 'ipc', k: 'invoke', c, a: enc(a), rid, doc, href: location.href }); } catch (e) { return rej(e); } pend.set(rid, { res, rej }); post(m); }),
    send: (c, ...a) => post(JS({ t: 'ipc', k: 'send', c, a: enc(a), doc, href: location.href })), sendToHost() {},
    sendSync: (c, ...a) => { const x = new XHR(), body = JS({ c, a: enc(a), doc, href: location.href, secret: cfg.secret }); xopen.call(x, 'POST', cfg.syncInUrl ? `${syncUrl}?${EU(body)}` : syncUrl, false); xsend.call(x, body); const r = JP(xtext.call(x)); if (r.err) throw new Error(r.err); return dec(r.v); },
    postMessage: (c, m, tr = []) => { const ids = tr.map((p) => { const id = `r${++n}`; link(id, p); return id; }); post(JS({ t: 'ipc', k: 'send', c, a: enc([m]), ports: ids, doc, href: location.href })); } });
  const receive = (m) => {
    if (m.k === 'reply') { const p = pend.get(m.rid); if (!p || m.doc !== doc) return; pend.delete(m.rid); m.err ? p.rej(new Error(m.err)) : p.res(dec(m.v)); }
    else if (m.k === 'msg') ipc.emit(m.c, { ...E, ports: (m.ports || []).map((id) => { const c = new MessageChannel(); link(id, c.port1); return c.port2; }) }, ...dec(m.a));
    else if (m.k === 'port') ports.get(m.id)?.postMessage(dec(m.a)); else if (m.k === 'portclose') { ports.get(m.id)?.close(); ports.delete(m.id); } else if (m.k === 'blob') giveBlob(m.url); else if (m.k === 'clip' && m.doc === doc) { pastes.get(m.rid)?.(m); pastes.delete(m.rid); } };
  // Values crossing the bridge are copied and frozen, as Electron does.
  const bridge = (v, d = 0) => { if (d > 100) throw new Error('too deep'); if (typeof v === 'function') { const f = (...a) => { const r = v(...a); return r && typeof r.then === 'function' ? r.then((x) => bridge(x)) : bridge(r); }; return Object.freeze(f); }
    if (v === null || typeof v !== 'object' || v instanceof Element || v instanceof Promise || v instanceof Date || v instanceof Error || v instanceof Blob || v instanceof ArrayBuffer || ArrayBuffer.isView(v) || v instanceof Map || v instanceof Set || v instanceof MessagePort) return v;
    if (Array.isArray(v)) return v.map((x) => bridge(x, d + 1)); const o = {}; for (const k of Object.keys(v)) o[k] = bridge(v[k], d + 1); return Object.freeze(o); };
  Object.defineProperty(window, '__cdaEval', { value: (rid, f) => { Promise.resolve().then(f).then((v) => post(JS({ t: 'eval', rid, v: enc(v) }))).catch((e) => post(JS({ t: 'eval', rid, err: String(e && e.message || e) }))); return '$cda:wait'; } });
  // Android cannot download blob: links by itself, so remember them and hand over the bytes when asked.
  const blobs = new Map(), names = new Map(), mk = URL.createObjectURL, rm = URL.revokeObjectURL, click = HTMLAnchorElement.prototype.click;
  URL.createObjectURL = function createObjectURL(o) { const u = mk.call(URL, o); if (o instanceof Blob) blobs.set(u, o); return u; };
  URL.revokeObjectURL = function revokeObjectURL(u) { rm.call(URL, u); setTimeout(() => { blobs.delete(u); names.delete(u); }, 30000); };
  const bare = (u) => u.split('#')[0]; // Claude adds #save-unasked to some
  const named = (a) => { if (!a?.download) return; if (a.href.startsWith('blob:')) names.set(bare(a.href), a.download); else post(JS({ t: 'named', url: a.href, name: a.download })); };
  HTMLAnchorElement.prototype.click = function () { named(this); return click.call(this); };
  addEventListener('click', (e) => named(e.composedPath().find((x) => x instanceof HTMLAnchorElement)), true);
  // Links that want a window of their own: Claude decides what opens them, so only the address is needed.
  const out = (u) => { try { u = new URL(u, document.baseURI); } catch { return false; } if (!/^(https?|mailto):$/.test(u.protocol)) return false; post(JS({ t: 'open', url: u.href })); return true; };
  const open = window.open; window.open = function (u, t, f) { return u && /\bno(opener|referrer)\b/.test(f || '') && navigator.userActivation?.isActive && out(u) ? null : open.apply(window, arguments); };
  addEventListener('click', (e) => { const a = e.composedPath().find((x) => x instanceof HTMLAnchorElement); if (e.isTrusted && !e.defaultPrevented && a?.href && a.target === '_blank' && !a.hasAttribute('download') && !a.relList.contains('opener') && out(a.href)) e.preventDefault(); });
  const giveBlob = async (url) => { try { const b = blobs.get(bare(url)) || await (await fetch(url)).blob(), N = 393216; for (let i = 0; i === 0 || i < b.size; i += N) post(JS({ t: 'blob', url, name: names.get(bare(url)) || b.name || '', mime: b.type, first: i === 0, last: i + N >= b.size, d: b64(new Uint8Array(await b.slice(i, i + N).arrayBuffer())) })); } catch (e) { post(JS({ t: 'blob', url, err: String(e) })); } };
  // WebView always refuses pages the clipboard. Android hands it to the app, so ask there, and only right after a tap.
  const pastes = new Map(), denied = () => Promise.reject(new DOMException('Read permission denied.', 'NotAllowedError'));
  const paste = () => new Promise((res) => { const id = ++n; pastes.set(id, res); post(JS({ t: 'clip.read', rid: id, doc })); });
  const clip = globalThis.navigator?.clipboard;
  if (clip) {
    const write = clip.write?.bind(clip), bytes = async (b) => b64(new Uint8Array(await b.arrayBuffer()));
    clip.readText = () => (navigator.userActivation?.isActive ? paste().then((m) => m.text || '') : denied());
    clip.read = () => (navigator.userActivation?.isActive ? paste().then((m) => { const o = {}; if (m.text) o['text/plain'] = new Blob([m.text], { type: 'text/plain' }); if (m.html) o['text/html'] = new Blob([m.html], { type: 'text/html' });
      if (m.image) o['image/png'] = new Blob([Uint8Array.from(UNB(m.image), (c) => c.charCodeAt(0))], { type: 'image/png' }); return Object.keys(o).length ? [new ClipboardItem(o)] : []; }) : denied());
    // WebView accepts a picture and then loses it.
    clip.write = async (l) => { const i = [...l].find((x) => x.types.includes('image/png')); if (!i) return write(l); if (!navigator.userActivation?.isActive) throw new DOMException('Write permission denied.', 'NotAllowedError'); post(JS({ t: 'clip.write', image: await bytes(await i.getType('image/png')) })); };
  }
  window.print = () => post(JS({ t: 'print' }));
  const exposed = []; let zoom = 1;
  const electron = { ipcRenderer: ipc,
    contextBridge: { exposeInMainWorld: (k, v) => { exposed.push(k); Object.defineProperty(window, k, { value: bridge(v), enumerable: true, configurable: false, writable: false }); }, exposeInIsolatedWorld() {}, executeInMainWorld: ({ func, args = [] }) => func(...args) },
    webFrame: { top: window === window.top ? { routingId: 1 } : null, routingId: 1, frameToken: cfg.frameToken || 'main', getZoomFactor: () => zoom, setZoomFactor: (z) => { zoom = z; }, getZoomLevel: () => Math.log(zoom) / Math.log(1.2), setZoomLevel() {}, setVisualZoomLevelLimits() {}, clearCache() {}, getResourceUsage: () => ({}), insertCSS: (c) => { const s = document.createElement('style'); s.textContent = c; (document.head || document.documentElement)?.append(s); return String(++n); }, removeInsertedCSS() {}, executeJavaScript: async (c) => (0, eval)(c), setSpellCheckProvider() {}, isWordMisspelled: () => false, getWordSuggestions: () => [] },
    webUtils: { getPathForFile: (f) => cfg.paths?.[f.name] || '' }, crashReporter: { addExtraParameter() {}, getParameters: () => ({}) }, nativeImage: {}, clipboard: undefined };
  if (cfg.env) {
    const p = Object.assign(new Emitter(), { type: 'renderer', sandboxed: true, contextIsolated: true, isMainFrame: window === window.top, platform: cfg.env.platform, arch: cfg.env.arch, versions: cfg.env.versions, version: 'v' + cfg.env.versions.node, resourcesPath: cfg.env.resourcesPath, env: {}, argv: ['claude-desktop', '--type=renderer', ...(cfg.args || [])], execPath: '', pid: 1, cwd: () => '/', uptime: () => performance.now() / 1000, hrtime: Object.assign(() => [0, 0], { bigint: () => 0n }), nextTick: (f, ...a) => queueMicrotask(() => f(...a)), getHeapStatistics: () => ({}), getBlinkMemoryInfo: () => ({}), getProcessMemoryInfo: async () => ({}), getSystemMemoryInfo: () => ({}), getCPUUsage: () => ({}), getCreationTime: () => performance.timeOrigin, getSystemVersion: () => '' });
    const mods = { electron, 'electron/renderer': electron, events: Object.assign(Emitter, { EventEmitter: Emitter }), timers: { setTimeout: setTimeout.bind(window), setInterval: setInterval.bind(window), clearTimeout: clearTimeout.bind(window), clearInterval: clearInterval.bind(window), setImmediate: (f, ...a) => setTimeout(f, 0, ...a) }, url: { URL, URLSearchParams } };
    const require = (id) => { const m = mods[id.replace(/^node:/, '')]; if (!m) throw new Error(`module not found: ${id}`); return m; };
    for (const s of cfg.preload || []) { const module = { exports: {} }; try { s.run(require, p, module, module.exports, window, undefined, mods.timers.setImmediate, clearTimeout.bind(window)); } catch (e) { post(JS({ t: 'preload-error', file: s.file, message: String(e && e.stack || e) })); } }
  }
  if (typeof port !== 'function') port.onmessage = (e) => receive(JP(e.data));
  post(JS({ t: 'ready', exposed, doc }));
  return receive;
})
