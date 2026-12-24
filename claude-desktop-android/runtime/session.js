'use strict';
const { EventEmitter } = require('node:events'), fs = require('node:fs'), path = require('node:path'), url = require('node:url');
const host = require('./host.js');
let schemes = []; const sessions = new Map();
const glob = (p) => { if (p === '<all_urls>') return /^/; const m = /^(\*|[\w+.-]+):\/\/([^/]*)(\/.*)?$/.exec(p); if (!m) return /$^/; const e = (s) => s.replace(/[.+?^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*');
  return new RegExp(`^${m[1] === '*' ? '(https?|wss?)' : e(m[1])}://${m[2].startsWith('*.') ? '([^/]+\\.)?' + e(m[2].slice(2)) : e(m[2]).replace(/\.\*/g, '[^/]*')}(:\\d+)?${e(m[3] || '/*')}$`); };
// Cookies are owned by the page host (Android's CookieManager), so pages and main-process requests share one jar.
class Cookies extends EventEmitter {
  constructor(s) { super(); this.s = s; }
  get(f = {}) { return host.call({ t: 'cookies.get', partition: this.s.partition, filter: f }).then((r) => r || []); }
  set(c) { return host.call({ t: 'cookies.set', partition: this.s.partition, cookie: c }).then(() => { if (this.known) return this.check(); this.emit('changed', {}, c, 'explicit', false); }); }
  remove(u, name) { return host.call({ t: 'cookies.remove', partition: this.s.partition, url: u, name }).then(() => { if (this.known) return this.check(); }); }
  // Android does not say when a page changes a cookie, and Claude relies on hearing it (sign-in, sign-out, switching
  // organization). So compare after each page change. A cookie counts as gone only if two looks in a row miss it.
  notice() { clearTimeout(this.t1); clearTimeout(this.t2); this.t1 = setTimeout(() => this.check(), 300); this.t2 = setTimeout(() => this.check(), 2500); this.t1.unref(); this.t2.unref(); }
  async check() {
    let l; try { l = await this.get({ url: 'https://claude.ai/' }); } catch { return; }
    const now = new Map(l.map((c) => [`${c.name}|${c.domain}|${c.path}`, c])), old = this.known; if (!old) { this.known = now; this.gone = new Set(); return; }
    for (const [k, c] of old) if (!now.has(k)) { if (this.gone.has(k)) { this.gone.delete(k); old.delete(k); this.emit('changed', {}, c, 'explicit', true); } else { this.gone.add(k); clearTimeout(this.t3); this.t3 = setTimeout(() => this.check(), 1500); this.t3.unref(); } }
    for (const [k, c] of now) { this.gone.delete(k); const b = old.get(k); if (b?.value === c.value) continue; old.set(k, c); if (b) this.emit('changed', {}, b, 'overwrite', true); this.emit('changed', {}, c, 'explicit', false); }
  }
  flushStore() { return Promise.resolve(); }
}
class WebRequest { h = {}; for(k) { return this.h[k]; } } for (const k of ['onBeforeRequest', 'onBeforeSendHeaders', 'onSendHeaders', 'onHeadersReceived', 'onResponseStarted', 'onBeforeRedirect', 'onCompleted', 'onErrorOccurred']) WebRequest.prototype[k] = function (f, l) { if (typeof f === 'function' || f === null) { l = f; f = { urls: ['<all_urls>'] }; } this.h[k] = l ? { l, re: (f.urls || ['<all_urls>']).map(glob), types: f.types } : undefined; };
const run = (w, k, d, block) => { const h = w.h[k]; if (!h || !h.re.some((r) => r.test(d.url)) || (h.types && !h.types.includes(d.resourceType))) return Promise.resolve({}); if (!block) { h.l(d); return Promise.resolve({}); } return new Promise((r) => h.l(d, (x) => r(x || {}))); };
const many = (h) => { const o = {}; for (const [k, v] of h) (o[k] ??= []).push(v); return o; };
class Session extends EventEmitter {
  constructor(partition) {
    super(); this.setMaxListeners(0); this.partition = partition; this.preloads = []; this.webRequest = new WebRequest(); this.cookies = new Cookies(this); this.handlers = new Map(); this.ua = null;
    const S = this; this.protocol = { registerSchemesAsPrivileged: (l) => { schemes = l; }, handle: (k, f) => { if (S.handlers.has(k)) throw new Error(`Failed to register protocol: ${k}`); S.handlers.set(k, f); }, registerSource: (k, o) => S.protocol.handle(k, async (r) => {
      // Static files from the first matching directory route; never outside that directory.
      const u = new URL(r.url), rel = decodeURIComponent(u.pathname); for (const { source: q } of o.routes || []) { if (q?.type !== 'directory') continue; const root = path.resolve(q.root), f = path.join(root, rel); if (!f.startsWith(root + path.sep)) continue;
        const b = await fs.promises.readFile(f).catch(() => null); if (b) return new Response(b, { headers: { 'content-type': mime(f) } }); }
      throw new Error('net::ERR_FILE_NOT_FOUND'); }), unhandle: (k) => { S.handlers.delete(k); }, isProtocolHandled: (k) => S.handlers.has(k), isProtocolRegistered: (k) => S.handlers.has(k), registerFileProtocol: () => true, registerBufferProtocol: () => true, unregisterProtocol: () => true, interceptHttpProtocol: () => true, uninterceptProtocol: () => true };
    this.serviceWorkers = Object.assign(new EventEmitter(), { getAllRunning: () => ({}), getInfoFromVersionID: () => undefined, getWorkerFromVersionID: () => undefined, startWorkerForScope: () => Promise.reject(new Error('unsupported')) });
    this.extensions = Object.assign(new EventEmitter(), { loadExtension: () => Promise.reject(new Error('extensions are not supported')), getAllExtensions: () => [], getExtension: () => null, removeExtension() {} }); this.netLog = { currentlyLogging: false, startLogging: async () => {}, stopLogging: async () => {} };
    this.spellCheckerEnabled = false; this.availableSpellCheckerLanguages = []; this.storagePath = null;
  }
  getPreloads() { return this.preloads.filter((p) => p.type !== 'service-worker').map((p) => p.filePath); } setPreloads(l) { this.preloads = l.map((filePath) => ({ filePath, type: 'frame', id: filePath })); } registerPreloadScript(p) { const id = p.id || String(this.preloads.length); this.preloads.push({ ...p, id }); return id; } unregisterPreloadScript(id) { this.preloads = this.preloads.filter((p) => p.id !== id); } getPreloadScripts() { return this.preloads; }
  getUserAgent() { return this.ua || Session.appUA?.() || ''; } setUserAgent(u) { this.ua = u; host.send({ t: 'ses.ua', partition: this.partition, ua: u }); }
  setPermissionRequestHandler(f) { this.pr = f; } setPermissionCheckHandler(f) { this.pc = f; } setDevicePermissionHandler() {} setDisplayMediaRequestHandler() {} setBluetoothPairingHandler() {} setUSBProtectedClassesHandler() {} setCertificateVerifyProc() {}
  isPersistent() { return this.partition === '' || this.partition.startsWith('persist:'); } getStoragePath() { return this.storagePath; }
  clearCache() { host.send({ t: 'ses.clear', partition: this.partition, what: 'cache' }); return Promise.resolve(); } clearStorageData(o = {}) { return this.__clear(o.storages, o.origin ? [o.origin] : null); }
  clearData(o = {}) { const n = { indexeddb: 'indexdb', filesystems: 'filesystem' }; return o.excludeOrigins?.length ? Promise.reject(new Error('excludeOrigins is not supported')) : this.__clear(o.dataTypes?.map((x) => n[x.toLowerCase()] || x.toLowerCase()), o.origins); }
  // Only ever clear what was asked for: null means everything, a list means just that.
  __clear(kinds, origins) { if ((kinds && !kinds.some((k) => ['cookies', 'localstorage', 'indexdb', 'filesystem', 'websql'].includes(k))) || (origins && !origins.length)) return Promise.resolve(); return host.call({ t: 'ses.clear', partition: this.partition, what: 'storage', kinds: kinds || null, origins: origins || null }).then(() => {}); }
  clearHostResolverCache() { return Promise.resolve(); } clearAuthCache() { return Promise.resolve(); } clearCodeCaches() { return Promise.resolve(); } getCacheSize() { return Promise.resolve(0); } flushStorageData() {} closeAllConnections() { return Promise.resolve(); } forceReloadProxyConfig() { return Promise.resolve(); } setProxy() { return Promise.resolve(); } resolveProxy() { return Promise.resolve('DIRECT'); } resolveHost(h) { return require('./net.js')(Session).resolveHost(h); } preconnect() {} enableNetworkEmulation() {} disableNetworkEmulation() {} setSSLConfig() {} setCodeCachePath() {} setDownloadPath(p) { this.dl = p; } allowNTLMCredentialsForDomains() {} createInterruptedDownload() {} getBlobData() { return Promise.resolve(Buffer.alloc(0)); } downloadURL(u) { host.send({ t: 'download', url: u }); } getSharedDictionaryInfo() { return Promise.resolve([]); } getSharedDictionaryUsageInfo() { return Promise.resolve([]); } clearSharedDictionaryCache() { return Promise.resolve(); }
  isSpellCheckerEnabled() { return false; } setSpellCheckerEnabled() {} setSpellCheckerLanguages() {} getSpellCheckerLanguages() { return []; } listWordsInSpellCheckerDictionary() { return Promise.resolve([]); } addWordToSpellCheckerDictionary() { return true; } removeWordFromSpellCheckerDictionary() { return true; } setSpellCheckerDictionaryDownloadURL() {}
  getAllExtensions() { return []; } getExtension() { return null; } loadExtension() { return Promise.reject(new Error('extensions are not supported')); } removeExtension() {}
  async fetch(input, init = {}) {
    let r = new Request(input instanceof Request ? input : String(input), { ...init, ...(init.body && !init.duplex ? { duplex: 'half' } : {}) });
    const p = new URL(r.url).protocol.slice(0, -1), h = this.handlers.get(p);
    if (h && !init.bypassCustomProtocolHandlers) return h(r);
    if (p === 'file') { const f = url.fileURLToPath(r.url); try { return new Response(await fs.promises.readFile(f), { headers: { 'content-type': mime(f) } }); } catch { throw new Error('net::ERR_FILE_NOT_FOUND'); } }
    return this.__network(r, init.credentials ?? 'include', 'other', null);
  }
  async __network(r, cred, resourceType, wc) {
    const d = { id: ++Session.rid, url: r.url, method: r.method, resourceType, referrer: r.headers.get('referer') || '', timestamp: Date.now(), webContentsId: wc?.id, webContents: wc, frame: wc?.mainFrame, uploadData: [] };
    const a = await run(this.webRequest, 'onBeforeRequest', d, true); if (a.cancel) throw new Error('net::ERR_BLOCKED_BY_CLIENT'); if (a.redirectURL) return this.fetch(new Request(a.redirectURL, { method: r.method, headers: r.headers }));
    let H = Object.fromEntries(r.headers); if (cred !== 'omit' && host.sock) { const c = await host.call({ t: 'cookies.header', partition: this.partition, url: r.url }).catch(() => ''); if (c) H.Cookie = c; }
    if (!H['user-agent'] && this.getUserAgent()) H['User-Agent'] = this.getUserAgent();
    const b = await run(this.webRequest, 'onBeforeSendHeaders', { ...d, requestHeaders: H }, true); if (b.cancel) throw new Error('net::ERR_BLOCKED_BY_CLIENT'); H = b.requestHeaders || H; run(this.webRequest, 'onSendHeaders', { ...d, requestHeaders: H });
    let x; try { x = await fetch(r.url, { method: r.method, headers: H, body: r.body, duplex: r.body ? 'half' : undefined, redirect: r.redirect, signal: r.signal }); } catch (e) { run(this.webRequest, 'onErrorOccurred', { ...d, error: 'net::ERR_FAILED', fromCache: false }); throw e; }
    const sc = x.headers.getSetCookie(); if (sc.length && cred !== 'omit') host.send({ t: 'cookies.store', partition: this.partition, url: r.url, set: sc });
    const st = `HTTP/1.1 ${x.status} ${x.statusText}`, q = { ...d, statusCode: x.status, statusLine: st, responseHeaders: many(x.headers), fromCache: false };
    const g = await run(this.webRequest, 'onHeadersReceived', q, true); if (g.cancel) throw new Error('net::ERR_BLOCKED_BY_CLIENT');
    run(this.webRequest, 'onResponseStarted', q); run(this.webRequest, 'onCompleted', { ...q, error: '' });
    if (!g.responseHeaders) return x; const o = new Headers(); for (const k in g.responseHeaders) for (const v of [].concat(g.responseHeaders[k])) o.append(k, v);
    const y = new Response([101, 204, 205, 304].includes(x.status) ? null : x.body, { status: x.status, statusText: x.statusText, headers: o }); Object.defineProperty(y, 'url', { value: x.url }); return y;
  }
  // A page request the host could not answer itself: custom schemes, file:, and anything webRequest wants to see.
  async __serve(m, wc, h) {
    const end = (x) => h.send({ t: 'fetch.end', rid: m.rid, ...x });
    try {
      const p = new URL(m.url).protocol.slice(0, -1), f = this.handlers.get(p), init = { method: m.method, headers: m.headers }; if (m.body && !/^(GET|HEAD)$/.test(m.method)) { init.body = Buffer.from(m.body, 'base64'); init.duplex = 'half'; }
      let r = new Request(m.url, init), x;
      const d = { id: ++Session.rid, url: m.url, method: m.method, resourceType: m.type || 'other', referrer: '', timestamp: Date.now(), webContentsId: wc?.id, webContents: wc, frame: wc?.mainFrame, uploadData: [] };
      if (f || p === 'file') { const a = await run(this.webRequest, 'onBeforeRequest', d, true); if (a.cancel) throw new Error('net::ERR_BLOCKED_BY_CLIENT'); if (a.redirectURL) { const n = new URL(a.redirectURL).protocol.slice(0, -1); if (n !== p) throw new Error('net::ERR_UNSAFE_REDIRECT'); r = new Request(a.redirectURL, init); } }
      x = f ? await f(r) : p === 'file' ? await this.fetch(r) : await this.__network(r, 'include', m.type || 'other', wc);
      if (x.type === 'error') throw new Error('net::ERR_FAILED');
      h.send({ t: 'fetch.head', rid: m.rid, status: x.status, statusText: x.statusText, headers: [...x.headers].filter(([k]) => !/^(content-encoding|content-length|transfer-encoding)$/.test(k) || f) });
      if (x.body) for await (const c of x.body) h.send({ t: 'fetch.data', rid: m.rid, d: Buffer.from(c).toString('base64') }); end({});
    } catch (e) { if (process.env.CDA_TRACE) console.error('[fetch]', m.url.slice(0, 200), e.message, e.cause?.message || ''); end({ error: e.message }); }
  }
  static fromPartition(p) { let s = sessions.get(p); if (!s) { s = new Session(p); sessions.set(p, s); require('node:process').nextTick(() => {}); } return s; } static defaultSession() { return Session.fromPartition(''); }
} Session.rid = 0;
Session.module = { get defaultSession() { return Session.defaultSession(); }, fromPartition: (p) => Session.fromPartition(p), fromPath: (p) => { const s = Session.fromPartition('persist:' + p); s.storagePath = p; return s; }, Session };
const types = { html: 'text/html', js: 'text/javascript', mjs: 'text/javascript', css: 'text/css', json: 'application/json', svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp', ico: 'image/x-icon', woff2: 'font/woff2', woff: 'font/woff', ttf: 'font/ttf', wasm: 'application/wasm', pdf: 'application/pdf', txt: 'text/plain', mp4: 'video/mp4', webm: 'video/webm' };
const mime = (f) => types[path.extname(f).slice(1).toLowerCase()] || 'application/octet-stream';
module.exports = { Session, protocolSchemes: () => schemes };
