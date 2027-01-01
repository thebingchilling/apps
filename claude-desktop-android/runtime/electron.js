'use strict';
// Electron's main-process API, implemented on Node plus a remote window host.
const { EventEmitter } = require('node:events');
const path = require('node:path'), fs = require('node:fs'), os = require('node:os'), cp = require('node:child_process');
const { MessageChannel } = require('node:worker_threads');
const crypto = require('node:crypto'), vm = require('node:vm');
const host = require('./host.js');
const { Session, protocolSchemes } = require('./session.js');
const { nativeImage, NativeImage } = require('./image.js');

module.exports = ({ appPath, pkg, resources }) => {
  // Anything not implemented is reported once, by name, instead of crashing silently.
  const missing = new Map();
  const note = (n) => { if (!missing.has(n)) { missing.set(n, 1); if (process.env.CDA_TRACE) console.error('[missing]', n); } };
  const strict = (name, o) => new Proxy(o, { get(t, k, r) {
    const v = Reflect.get(t, k, r);
    if (v === undefined && typeof k === 'string' && !(k in t) && !['then', 'toJSON', 'inspect'].includes(k)) note(`${name}.${k}`);
    return v; } });
  const noop = () => {};

  // ---- app
  const home = os.homedir();
  const config = process.env.XDG_CONFIG_HOME || path.join(home, '.config');
  const paths = { home, appData: config, userData: path.join(config, 'Claude'), sessionData: null, temp: os.tmpdir(),
    exe: process.argv[0], module: process.argv[0], logs: null, crashDumps: null,
    desktop: path.join(home, 'Desktop'), documents: path.join(home, 'Documents'), downloads: path.join(home, 'Downloads'),
    music: path.join(home, 'Music'), pictures: path.join(home, 'Pictures'), videos: path.join(home, 'Videos'), assets: resources, cache: path.join(home, '.cache') };
  let ready = false, quitting = false, markReady; const readyP = new Promise((r) => (markReady = r));
  const switches = new Map();
  class App extends EventEmitter {
    name = pkg.productName; isPackaged = true; userAgentFallback = (process.env.CDA_UA || 'Mozilla/5.0 (X11; Linux) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/0 Safari/537.36').replace(/ (?=Safari\/|Mobile Safari\/)/, ` ${pkg.productName}/${pkg.version} Electron/${process.versions.electron} `); accessibilitySupportEnabled = false; badgeCount = 0; applicationMenu = null;
    commandLine = { appendSwitch: (k, v = '') => switches.set(k, String(v)), appendArgument: noop, hasSwitch: (k) => switches.has(k), getSwitchValue: (k) => switches.get(k) || '', removeSwitch: (k) => switches.delete(k) };
    getPath(k) { if (!(k in paths)) throw new Error(`Failed to get '${k}' path`);
      const p = paths[k] ?? { sessionData: paths.userData, logs: path.join(paths.userData, 'logs'), crashDumps: path.join(paths.userData, 'Crashpad') }[k];
      if (k === 'userData' || k === 'sessionData') fs.mkdirSync(p, { recursive: true }); return p; }
    setPath(k, v) { paths[k] = v; } setAppLogsPath(p) { paths.logs = p || null; }
    getAppPath() { return appPath; } getVersion() { return pkg.version; } getName() { return this.name; } setName(n) { this.name = n; }
    getLocale() { return (process.env.CDA_LOCALE || 'en-US'); } getSystemLocale() { return this.getLocale(); } getLocaleCountryCode() { return this.getLocale().split('-')[1] || ''; }
    getPreferredSystemLanguages() { return [this.getLocale()]; }
    isReady() { return ready; } whenReady() { return readyP; }
    requestSingleInstanceLock() { return true; } hasSingleInstanceLock() { return true; } releaseSingleInstanceLock() {}
    quit() { if (quitting) return; const e = ev(); this.emit('before-quit', e); if (e.defaultPrevented) return; quitting = true;
      for (const w of [...windows.values()]) { w.close(); if (!w.isDestroyed()) { quitting = false; return; } }
      const w = ev(); this.emit('will-quit', w); if (w.defaultPrevented) { quitting = false; return; } this.exit(0); }
    exit(c = 0) { this.emit('quit', ev(), c); host.send({ t: 'exit', code: c }); setTimeout(() => process.exit(c), 50); }
    relaunch() { host.send({ t: 'relaunch' }); }
    focus() { host.send({ t: 'app.focus' }); } hide() {} show() {} isHidden() { return false; } isActive() { return true; }
    getAppMetrics() { return [{ pid: process.pid, type: 'Browser', creationTime: Date.now() - process.uptime() * 1e3, cpu: { percentCPUUsage: 0, idleWakeupsPerSecond: 0 }, memory: { workingSetSize: process.memoryUsage.rss() >> 10, peakWorkingSetSize: process.memoryUsage.rss() >> 10 } }]; }
    getGPUFeatureStatus() { return { gpu_compositing: 'enabled', rasterization: 'enabled', webgl: 'enabled' }; } getGPUInfo() { return Promise.resolve({ gpuDevice: [] }); }
    disableHardwareAcceleration() {} isHardwareAccelerationEnabled() { return true; } disableDomainBlockingFor3DAPIs() {}
    setAsDefaultProtocolClient() { return true; } removeAsDefaultProtocolClient() { return true; } isDefaultProtocolClient() { return true; }
    getApplicationNameForProtocol() { return 'Browser'; } getApplicationInfoForProtocol() { return Promise.reject(new Error('not available')); }
    getFileIcon() { return Promise.resolve(nativeImage.createEmpty()); }
    setBadgeCount(n) { this.badgeCount = n; return true; } getBadgeCount() { return this.badgeCount; }
    setLoginItemSettings() {} getLoginItemSettings() { return { openAtLogin: false, openAsHidden: false, wasOpenedAtLogin: false, wasOpenedAsHidden: false, executableWillLaunchAtLogin: false, launchItems: [] }; }
    setAppUserModelId() {} setUserActivity() {} setAboutPanelOptions() {} showAboutPanel() {} addRecentDocument() {} clearRecentDocuments() {} setJumpList() { return 'ok'; } setUserTasks() { return true; }
    isAccessibilitySupportEnabled() { return false; } setAccessibilitySupportEnabled() {} getAccessibilitySupportFeatures() { return []; } setAccessibilitySupportFeatures() {}
    enableSandbox() {} isInApplicationsFolder() { return true; } isEmojiPanelSupported() { return false; } isSecureKeyboardEntryEnabled() { return false; } setSecureKeyboardEntryEnabled() {}
    setProxy() { return Promise.resolve(); } resolveProxy() { return Promise.resolve('DIRECT'); } configureHostResolver() {} importCertificate() {}
    __start() { setImmediate(() => { this.emit('will-finish-launching'); ready = true; markReady(); this.emit('ready', ev(), {}); }); }
  }
  const ev = (x = {}) => { let p = false; return { preventDefault() { p = true; }, get defaultPrevented() { return p; }, ...x }; };
  const app = new App(); Session.appUA = () => app.userAgentFallback;

  // ---- ipc
  class IpcMain extends EventEmitter {
    handlers = new Map(); constructor() { super(); this.setMaxListeners(0); }
    handle(c, f) { if (this.handlers.has(c)) throw new Error(`Attempted to register a second handler for '${c}'`); this.handlers.set(c, f); }
    handleOnce(c, f) { this.handle(c, (...a) => { this.removeHandler(c); return f(...a); }); }
    removeHandler(c) { this.handlers.delete(c); }
  }
  const ipcMain = new IpcMain();
  const codec = require('./codec.js');

  // ---- frames and web contents
  const contents = new Map(), windows = new Map(); let nextWc = 0, nextWin = 0;
  class WebFrameMain extends EventEmitter {
    ipc = new IpcMain(); url = ''; name = ''; frames = []; detached = false; visibilityState = 'visible'; processId; osProcessId = process.pid;
    constructor(wc, routingId, parent = null) { super(); this.wc = wc; this.routingId = routingId; this.processId = wc.id; this.frameTreeNodeId = wc.id * 1000 + routingId; this.frameToken = crypto.randomUUID(); this.parent = parent; }
    get origin() { try { const u = new URL(this.url); return u.origin === 'null' ? `${u.protocol}//${u.host}` : u.origin; } catch { return 'null'; } }
    get top() { return this.parent ? this.parent.top : this; } get framesInSubtree() { return [this, ...this.frames.flatMap((f) => f.framesInSubtree)]; }
    isDestroyed() { return this.detached || this.wc.isDestroyed(); }
    send(c, ...a) { this.wc.__post(this, { k: 'msg', c, a: codec.encode(a) }); }
    postMessage(c, m, ports = []) { this.wc.__post(this, { k: 'msg', c, a: codec.encode([m]), ports: ports.map((p) => this.wc.__addPort(p)) }); }
    executeJavaScript(code) { return this.parent ? Promise.reject(new Error('subframe scripting is not supported')) : this.wc.executeJavaScript(code); }
    reload() { this.wc.reload(); return true; } collectJavaScriptCallStack() { return Promise.resolve(''); }
  }
  class WebContents extends EventEmitter {
    #dead = false; #url = ''; #title = ''; #loading = false; #zoom = 1; #open = null; #ports = new Map(); #port = 0;
    history = []; index = -1; ipc = new IpcMain();
    constructor(prefs = {}, type = 'window') {
      super(); this.setMaxListeners(0); this.id = ++nextWc; this.type = type; this.prefs = prefs;
      this.session = prefs.session || (prefs.partition ? Session.fromPartition(prefs.partition) : Session.defaultSession());
      this.mainFrame = new WebFrameMain(this, 1); this.frameRate = 60; this.backgroundThrottling = prefs.backgroundThrottling !== false; this.audioMuted = false; this.userAgent = null;
      contents.set(this.id, this);
      const preload = [...this.session.getPreloads(), ...(prefs.preload ? [prefs.preload] : [])].map((f) => { try { return { file: f, code: fs.readFileSync(f, 'utf8') }; } catch (e) { console.error('[preload]', e.message); return null; } }).filter(Boolean);
      const secret = crypto.randomBytes(24).toString('base64url'); this.secret = secret;
      // Claude's approval and sign-in windows load like in a browser: nothing added to the page, and its requests go out
      // unchanged. Relaying them would lose what the page sends, which is how a captcha hands in its answer.
      const direct = this.session.partition.startsWith('silent-authorize:') && !preload.length;
      if (!prefs.ghost) host.send({ t: 'wc.create', wc: this.id, partition: this.session.partition, direct, ua: this.session.getUserAgent(), secret, script: direct ? '' : require('./wrap.js')(preload, { secret, syncInUrl: process.env.CDA_SYNC_URL === '1', args: prefs.additionalArguments || [], frameToken: this.mainFrame.frameToken, env: { platform: 'linux', arch: process.arch, versions: { electron: process.versions.electron, chrome: process.versions.chrome, node: process.versions.node }, resourcesPath: resources } }), transparent: !!prefs.transparent });
      this.navigationHistory = { canGoBack: () => this.index > 0, canGoForward: () => this.index < this.history.length - 1, canGoToOffset: (o) => !!this.history[this.index + o],
        goBack: () => this.navigationHistory.goToOffset(-1), goForward: () => this.navigationHistory.goToOffset(1), goToIndex: (i) => this.navigationHistory.goToOffset(i - this.index),
        goToOffset: (o) => { if (this.history[this.index + o]) host.send({ t: 'wc.go', wc: this.id, offset: o }); },
        getActiveIndex: () => this.index, getEntryAtIndex: (i) => this.history[i], getAllEntries: () => this.history.map((e) => ({ ...e })), length: () => this.history.length,
        clear: () => { this.history = this.history.slice(this.index, this.index + 1); this.index = this.history.length - 1; }, removeEntryAtIndex: () => false,
        restore: ({ index, entries }) => { const e = entries[index ?? entries.length - 1]; return e ? this.loadURL(e.url) : Promise.resolve(); } };
      this.debugger = Object.assign(new EventEmitter(), { attach() { throw new Error('debugger is not supported'); }, detach() {}, isAttached: () => false, sendCommand: () => Promise.reject(new Error('debugger is not supported')) });
      app.emit('web-contents-created', ev(), this); // synchronous in Electron, and the app depends on that order
    }
    // host -> us
    __event(m) {
      const f = this.mainFrame; if (m.hist) { this.history = m.hist; this.index = m.at; }
      if (this.session.partition === '' && ['commit', 'inpage', 'finish', 'cookies'].includes(m.e)) this.session.cookies.notice();
      switch (m.e) {
        case 'start': this.#loading = true; this.emit('did-start-loading'); this.emit('did-start-navigation', ev({ url: m.url, isSameDocument: false, isMainFrame: true, frame: f }), m.url, false, true, f.processId, f.routingId); break;
        case 'commit': { for (const p of this.#ports.values()) p.close(); this.#ports.clear(); this.__dropEvals('the page went away'); this.#url = f.url = m.url; f.frames = [];
          if (m.go) this.index += m.go; else if (this.history[this.index]?.url !== m.url) { this.history.splice(++this.index); this.history.push({ url: m.url, title: '' }); }
          this.emit('did-navigate', ev(), m.url, m.status ?? 200, m.statusText ?? 'OK'); this.emit('did-frame-navigate', ev(), m.url, m.status ?? 200, '', true, f.processId, f.routingId); break; }
        case 'inpage': this.#url = f.url = m.url; if (m.hist) { /* already exact */ } else if (m.replace && this.index >= 0) this.history[this.index].url = m.url; else { this.history.splice(++this.index); this.history.push({ url: m.url, title: this.#title }); }
          this.emit('did-start-navigation', ev({ url: m.url, isSameDocument: true, isMainFrame: true, frame: f }), m.url, true, true, f.processId, f.routingId); this.emit('did-navigate-in-page', ev(), m.url, true, f.processId, f.routingId); break;
        case 'dom': this.emit('dom-ready', ev()); break;
        case 'finish': this.#loading = false; this.emit('did-frame-finish-load', ev(), true, f.processId, f.routingId); this.emit('did-finish-load', ev()); this.emit('did-stop-loading', ev()); this.emit('ready'); break;
        case 'fail': this.#loading = false; this.emit('did-fail-load', ev(), m.code, m.desc, m.url, true, f.processId, f.routingId); this.emit('did-stop-loading', ev()); break;
        case 'title': this.#title = m.title; { const e = ev(); this.emit('page-title-updated', e, m.title, true); if (!e.defaultPrevented) this.owner?.emit('page-title-updated', ev(), m.title, true); } break;
        case 'input': this.__input(m); break;
        case 'focus': this.emit('focus', ev()); break; case 'blur': this.emit('blur', ev()); break;
        case 'paint': this.owner?.__ready(); break;
        case 'console': this.emit('console-message', { level: m.level, message: m.message, lineNumber: m.line || 0, sourceId: m.source || '', frame: f, preventDefault() {}, defaultPrevented: false }); if (process.env.CDA_TRACE) console.error(`[page ${this.id} ${m.level}]`, String(m.message).slice(0, 600)); break;
        case 'gone': { this.#loading = false; this.__dropEvals('the page crashed'); const d = { reason: m.reason || 'crashed', exitCode: m.code || 1 }; this.emit('render-process-gone', ev(), d); app.emit('render-process-gone', ev(), this, d); break; }
      }
    }
    // Claude opens a link only after a touch, click or key it has seen itself, and counts none that a page made up.
    __input(m) {
      const i = { type: m.type, modifiers: m.modifiers || [] };
      if (m.key !== undefined) return this.__key(m);
      Object.assign(i, { x: m.x, y: m.y, globalX: m.x, globalY: m.y }); if (m.button) Object.assign(i, { button: m.button, clickCount: 1 });
      if (m.button) this.emit('before-mouse-event', ev(), i); this.emit('input-event', ev(), i);
    }
    /** True if Claude took the key for itself, so the page must not get it. */
    __key(m) {
      const has = (k) => (m.modifiers || []).includes(k), k = { type: m.type, key: m.key, code: m.code || '', isAutoRepeat: !!m.repeat, isComposing: false, shift: has('shift'), control: has('control'), alt: has('alt'), meta: has('meta'), location: 0, modifiers: m.modifiers || [] };
      const e = ev(); this.emit('before-input-event', e, k); if (e.defaultPrevented) return true;
      this.emit('input-event', ev(), { type: m.type === 'keyDown' ? 'rawKeyDown' : 'keyUp', modifiers: [...k.modifiers, ...(k.isAutoRepeat ? ['isAutoRepeat'] : [])] });
      return m.type === 'keyDown' && Menu.__press(k, this);
    }
    // Asked before the main frame leaves for a new URL; false cancels it.
    #hop = null; /** The relay met a redirect: ask once here, then let the page's own move there pass. */
    __redirected(url) { if (!this.__willRedirect(url)) return false; this.#hop = url; return true; }
    __willNavigate(url) { if (this.#hop === url) { this.#hop = null; return true; } this.#hop = null; const e = ev({ url, isMainFrame: true, isSameDocument: false, frame: this.mainFrame, initiator: this.mainFrame }); this.emit('will-frame-navigate', e); this.emit('will-navigate', e, url); return !e.defaultPrevented; }
    __willRedirect(url) { const e = ev({ url, isMainFrame: true, isSameDocument: false, isInPlace: false, frame: this.mainFrame }); this.emit('will-redirect', e, url, false, true, this.mainFrame.processId, this.mainFrame.routingId); return !e.defaultPrevented; }
    /** A request the page is about to make by itself: 'ok', 'block', or 'relay' when only the main process can answer it. */
    async __mayRequest(m) {
      if (m.type === 'subFrame') { const e = ev({ url: m.url, isMainFrame: false, isSameDocument: false }); this.emit('will-frame-navigate', e); if (e.defaultPrevented) return 'block'; }
      return this.session.__may(m, this); }
    __windowOpen(url, frameName, features, top) {
      const d = this.#open ? this.#open({ url, frameName, features, disposition: 'foreground-tab', referrer: { url: this.#url, policy: 'default' } }) : { action: 'allow' };
      if (d?.action !== 'allow') return;
      if (d.createWindow) {
        // Claude looks at where the new window is headed and who asked for it, then closes it and decides. So it gets one that is never drawn.
        const o = d.overrideBrowserWindowOptions || {}, g = new WebContents({ ...o.webPreferences, session: this.session, ghost: true }); g.opener = top ? this.mainFrame : null;
        try { d.createWindow({ ...o, webContents: g }); } catch (e) { console.error('[window]', e.message); }
        if (!g.isDestroyed()) g.emit('will-frame-navigate', ev({ url, isMainFrame: true, isSameDocument: false, frame: g.mainFrame, initiator: g.opener }));
        setTimeout(() => g.destroy(), 3000).unref(); return;
      }
      const w = new BrowserWindow({ ...d.overrideBrowserWindowOptions });
      this.emit('did-create-window', w, { url, frameName, options: {} }); w.loadURL(url).catch(noop);
    }
    async __ipc(m) {
      // `m.url` is the origin-bearing frame URL reported by the host, never by page script.
      const frame = this.mainFrame; if (m.url) frame.url = m.url; let settled = false;
      const reply = (r) => { if (!settled) { settled = true; host.send({ t: 'ipc.reply', wc: this.id, rid: m.rid, doc: m.doc, ...r }); } };
      let args; try { args = codec.decode(m.a); } catch (e) { return reply({ err: e.message }); }
      const e = { sender: this, senderFrame: frame, frameId: frame.routingId, processId: frame.processId, type: 'frame', ports: [], preventDefault() {}, defaultPrevented: false, reply: (c, ...a) => frame.send(c, ...a) };
      if (m.k === 'invoke') {
        const h = frame.ipc.handlers.get(m.c) || this.ipc.handlers.get(m.c) || ipcMain.handlers.get(m.c);
        if (!h) { note(`ipc handler ${m.c}`); return reply({ err: `Error invoking remote method '${m.c}': Error: No handler registered for '${m.c}'` }); }
        try { reply({ v: codec.encode(await h(e, ...args)) }); } catch (x) { reply({ err: `Error invoking remote method '${m.c}': ${x}` }); }
      } else if (m.k === 'sync') {
        let set = false, val; Object.defineProperty(e, 'returnValue', { get: () => val, set: (v) => { val = v; set = true; reply({ v: codec.encode(v) }); } });
        const n = [frame.ipc, this.ipc, ipcMain].map((t) => t.emit(m.c, e, ...args)).some(Boolean);
        if (!n && !set) { note(`sync ipc ${m.c}`); reply({ v: codec.encode(null) }); }
      } else {
        for (const p of m.ports || []) e.ports.push(this.__remotePort(p));
        this.emit('ipc-message', e, m.c, ...args); for (const t of [frame.ipc, this.ipc, ipcMain]) t.emit(m.c, e, ...args);
      }
    }
    __post(_f, msg) { if (!this.#dead) host.send({ t: 'wc.post', wc: this.id, m: msg }); }
    __addPort(p) { const id = `m${++this.#port}`; this.#ports.set(id, p); p.on('message', (e) => this.__post(null, { k: 'port', id, a: codec.encode(e.data) })); p.on('close', () => { this.#ports.delete(id); this.__post(null, { k: 'portclose', id }); }); p.start(); return id; }
    __remotePort(id) { const { port1, port2 } = new MessageChannelMain(); this.#ports.set(id, port2); port2.on('message', (e) => this.__post(null, { k: 'port', id, a: codec.encode(e.data) })); port2.start(); return port1; }
    __portMessage(m) { const p = this.#ports.get(m.id); if (!p) return; m.close ? p.close() : p.postMessage(codec.decode(m.a)); }

    loadURL(url, o = {}) {
      if (this.#dead) return Promise.reject(new Error('Object has been destroyed'));
      this.#url ||= url; this.mainFrame.url ||= url; this.#loading = true;
      return host.call({ t: 'wc.load', wc: this.id, url, headers: o.extraHeaders, ua: o.userAgent, base: o.baseURLForDataURL }).then((r) => {
        if (r?.error) throw Object.assign(new Error(`${r.error} (${r.code ?? -2}) loading '${url}'`), { code: r.error, errno: r.code ?? -2, url }); });
    }
    loadFile(f, o = {}) { const u = require('node:url').pathToFileURL(path.resolve(appPath, f)); if (o.query) for (const k in o.query) u.searchParams.set(k, o.query[k]); if (o.hash) u.hash = o.hash; if (o.search) u.search = o.search; return this.loadURL(u.href); }
    downloadURL(u) { host.send({ t: 'download', url: u }); }
    getURL() { return this.#url; } getTitle() { return this.#title || this.#url; } isDestroyed() { return this.#dead; }
    isLoading() { return this.#loading; } isLoadingMainFrame() { return this.#loading; } isWaitingForResponse() { return false; }
    reload() { host.send({ t: 'wc.reload', wc: this.id }); } reloadIgnoringCache() { this.reload(); } stop() { host.send({ t: 'wc.stop', wc: this.id }); }
    canGoBack() { return this.navigationHistory.canGoBack(); } canGoForward() { return this.navigationHistory.canGoForward(); } goBack() { this.navigationHistory.goBack(); } goForward() { this.navigationHistory.goForward(); }
    send(c, ...a) { this.mainFrame.send(c, ...a); } postMessage(...a) { this.mainFrame.postMessage(...a); } sendToFrame(_f, c, ...a) { this.send(c, ...a); }
    #evals = new Map(); #eval = 0;
    // WebView returns only plain values. Expressions go through the page's helper, so promises are awaited and errors arrive.
    executeJavaScript(code) {
      if (this.#dead) return Promise.reject(new Error('Object has been destroyed')); const c = String(code).replace(/[;\s]+$/, ''); let expr = true; try { new vm.Script(`(()=>(\n${c}\n))`); } catch { expr = false; }
      if (!expr) return host.call({ t: 'wc.eval', wc: this.id, code: String(code) }).then((r) => codec.decode(r));
      const rid = ++this.#eval, done = new Promise((res, rej) => this.#evals.set(rid, { res, rej })); done.catch(noop);
      return host.call({ t: 'wc.eval', wc: this.id, code: `(()=>{const f=()=>(\n${c}\n);return typeof __cdaEval==='function'?__cdaEval(${rid},f):f()})()` }).then((r) => { if (r === '$cda:wait') return done; this.#evals.delete(rid); return codec.decode(r); }, (e) => { this.#evals.delete(rid); throw e; });
    }
    __evalDone(m) { const p = this.#evals.get(m.rid); if (!p) return; this.#evals.delete(m.rid); m.err === undefined ? p.res(codec.decode(m.v)) : p.rej(new Error(m.err)); }
    __dropEvals(why) { for (const p of this.#evals.values()) p.rej(new Error(`Script failed to execute: ${why}`)); this.#evals.clear(); }
    executeJavaScriptInIsolatedWorld(_i, s) { return this.executeJavaScript(s.map((x) => x.code).join(';\n')); }
    insertCSS(css) { const key = crypto.randomUUID(); return host.call({ t: 'wc.css', wc: this.id, key, css }).then(() => key); } removeInsertedCSS(key) { return host.call({ t: 'wc.css', wc: this.id, key, css: null }).then(noop); }
    setWindowOpenHandler(f) { this.#open = f; }
    focus() { host.send({ t: 'wc.focus', wc: this.id }); } isFocused() { return focused?.webContents === this || focused?.__views().includes(this); }
    setZoomFactor(z) { this.#zoom = z; host.send({ t: 'wc.zoom', wc: this.id, zoom: z }); } getZoomFactor() { return this.#zoom; } get zoomFactor() { return this.#zoom; } set zoomFactor(z) { this.setZoomFactor(z); }
    setZoomLevel(l) { this.setZoomFactor(1.2 ** l); } getZoomLevel() { return Math.log(this.#zoom) / Math.log(1.2); } get zoomLevel() { return this.getZoomLevel(); } set zoomLevel(l) { this.setZoomLevel(l); } setVisualZoomLevelLimits() { return Promise.resolve(); } setZoomMode() {}
    setUserAgent(u) { this.userAgent = u; host.send({ t: 'wc.ua', wc: this.id, ua: u }); } getUserAgent() { return this.userAgent ?? app.userAgentFallback; }
    openDevTools() {} closeDevTools() {} isDevToolsOpened() { return false; } isDevToolsFocused() { return false; } toggleDevTools() {} inspectElement() {}
    setBackgroundThrottling(b) { this.backgroundThrottling = b; } getBackgroundThrottling() { return this.backgroundThrottling; } setAudioMuted(b) { this.audioMuted = b; } isAudioMuted() { return this.audioMuted; } isCurrentlyAudible() { return false; }
    findInPage(text, o = {}) { const r = ++this.findId || (this.findId = 1); host.send({ t: 'wc.find', wc: this.id, text, forward: o.forward !== false, rid: r }); return r; } stopFindInPage() { host.send({ t: 'wc.find', wc: this.id, text: null }); }
    capturePage(rect) { return host.call({ t: 'wc.capture', wc: this.id, rect: rect && typeof rect === 'object' ? rect : null }).then((r) => nativeImage.createFromBuffer(Buffer.from(r || '', 'base64'))); }
    print(o, cb) { host.call({ t: 'wc.print', wc: this.id, title: this.getTitle() }).then((ok) => (cb || (typeof o === 'function' ? o : null))?.(!!ok, ok ? '' : 'cancelled'), (e) => cb?.(false, e.message)); } printToPDF() { return Promise.reject(new Error('printing is not supported')); }
    getOSProcessId() { return process.pid; } getProcessId() { return this.id; } getType() { return this.type; } getPrintersAsync() { return Promise.resolve([]); } getMediaSourceId() { return `web:${this.id}`; }
    undo() { this.#cmd('undo'); } redo() { this.#cmd('redo'); } cut() { this.#cmd('cut'); } copy() { this.#cmd('copy'); } paste() { this.#cmd('paste'); } selectAll() { this.#cmd('selectAll'); } delete() { this.#cmd('delete'); } pasteAndMatchStyle() { this.#cmd('paste'); } replaceMisspelling() {}
    #cmd(c) { host.send({ t: 'wc.edit', wc: this.id, cmd: c }); } sendInputEvent() {} setIgnoreMenuShortcuts() {} isCrashed() { return false; } forcefullyCrashRenderer() {} invalidate() {} setImageAnimationPolicy() {} setWebRTCIPHandlingPolicy() {} getWebRTCIPHandlingPolicy() { return 'default'; } setWebRTCUDPPortRange() {} setDevToolsWebContents() {} startDrag() {} beginFrameSubscription() {} endFrameSubscription() {} setFrameRate() {} getFrameRate() { return 60; } isOffscreen() { return false; } startPainting() {} stopPainting() {} isPainting() { return true; } isBeingCaptured() { return false; } takeHeapSnapshot() { return Promise.reject(new Error('unsupported')); } savePage() { return Promise.reject(new Error('unsupported')); } getLastWebPreferences() { return this.prefs; } addWorkSpace() {} removeWorkSpace() {} enableDeviceEmulation() {} disableDeviceEmulation() {}
    opener = null; get hostWebContents() { return null; } get devToolsWebContents() { return null; } get focusedFrame() { return this.isFocused() ? this.mainFrame : null; }
    close() { this.destroy(); }
    destroy() { if (this.#dead) return; this.#dead = true; contents.delete(this.id); this.__dropEvals('the page was closed'); for (const p of this.#ports.values()) p.close(); host.send({ t: 'wc.destroy', wc: this.id }); this.emit('destroyed'); }
  }
  WebContents.prototype.__methods = true;
  const webContents = { getAllWebContents: () => [...contents.values()], getFocusedWebContents: () => focused?.webContents ?? null, fromId: (i) => contents.get(i), fromFrame: (f) => f?.wc, fromDevToolsTargetId: () => undefined };
  const webFrameMain = { fromId: (p, r) => { const w = contents.get(p); return w && r === 1 ? w.mainFrame : undefined; }, fromFrameToken: (_p, t) => [...contents.values()].map((w) => w.mainFrame).find((f) => f.frameToken === t) ?? null };

  // ---- views and windows
  let nextView = 0, focused = null;
  class View extends EventEmitter {
    children = []; bounds = { x: 0, y: 0, width: 0, height: 0 }; visible = true;
    constructor() { super(); this.setMaxListeners(0); this.vid = ++nextView; }
    addChildView(v, i) { this.children = this.children.filter((c) => c !== v); if (v.parentView && v.parentView !== this) v.parentView.removeChildView(v); v.parentView = this; const own = (n, w) => { if (n.webContents) n.webContents.owner = w; n.children.forEach((c) => own(c, w)); }; if (this.__root().win) own(v, this.__root().win); i === undefined ? this.children.push(v) : this.children.splice(i, 0, v); this.__sync(); }
    removeChildView(v) { if (!this.children.includes(v)) return; this.children = this.children.filter((c) => c !== v); v.parentView = null; if (v.webContents) { v.webContents.placed = null; host.send({ t: 'wc.place', wc: v.webContents.id, win: null }); } this.__sync(); }
    setBounds(b) { this.bounds = { ...this.bounds, ...b }; this.emit('bounds-changed'); this.__sync(); } getBounds() { return { ...this.bounds }; }
    setVisible(v) { this.visible = v; this.__sync(); } getVisible() { return this.visible; } setBackgroundColor(c) { this.bg = c; } setBorderRadius() {} setBackgroundBlur() {}
    __root() { let v = this; while (v.parentView) v = v.parentView; return v; }
    __sync() { const w = this.__root().win; if (w) w.__layout(); }
  }
  class WebContentsView extends View { constructor(o = {}) { super(); this.webContents = o.webContents || new WebContents(o.webPreferences || {}, 'window'); this.webContents.view = this; } }
  class ImageView extends View { setImage() {} }
  const size0 = () => display().workArea;
  class BaseWindow extends EventEmitter {
    #dead = false; #title; #vis = false; #min = false; #max = false; #full = false;
    constructor(o = {}) {
      super(); this.setMaxListeners(0); this.id = ++nextWin; this.options = o; this.#title = o.title ?? app.name;
      const a = size0(); this.want = { width: o.width ?? 800, height: o.height ?? 600 }; this.b = { x: o.x ?? 0, y: o.y ?? 0, ...this.__clamp() };
      this.main = !o.parent && !o.modal && o.frame !== false && o.focusable !== false && ((o.width ?? 800) >= 600 || (o.resizable !== false && (o.width ?? 800) >= a.width && ![...windows.values()].some((w) => w.main))); if (this.main && process.env.CDA_FULLSCREEN !== '0') { this.b = { ...a }; this.#max = true; }
      this.parent = o.parent || null; this.contentView = o.__view || new View(); this.contentView.win = this; this.contentView.bounds = { x: 0, y: 0, width: this.b.width, height: this.b.height };
      windows.set(this.id, this); host.send({ t: 'win.create', win: this.id, main: this.main, modal: !!o.modal, bounds: this.b, title: this.#title, bg: o.backgroundColor, frame: o.frame !== false, transparent: !!o.transparent });
      queueMicrotask(() => { if (o.show !== false) this.show(); });
      for (const k of 'resizable movable minimizable maximizable closable focusable fullScreenable'.split(' ')) this[k] = o[k] !== false;
      this.autoHideMenuBar = true; this.menuBarVisible = false; this.accessibleTitle = ''; this.excludedFromShownWindowsMenu = false; this.kiosk = false; this.documentEdited = false; this.representedFilename = ''; this.shadow = true;
    }
    // No window is larger than the screen: a phone would cut it off. One that is too wide gets the whole screen.
    __clamp() { const a = size0(); if (this.want.width > a.width && !this.options.transparent) return { width: a.width, height: a.height }; return { width: Math.min(this.want.width, a.width), height: Math.min(this.want.height, a.height) }; }
    __fit() { if (this.main && this.#max) return; const n = { ...this.b, ...this.__clamp() }; if (n.width === this.b.width && n.height === this.b.height) return; host.send({ t: 'win.bounds', win: this.id, bounds: n }); this.__resize(n); }
    __views() { const r = []; const walk = (v) => { if (v.webContents) r.push(v.webContents); v.children.forEach(walk); }; walk(this.contentView); return r; }
    // Resizing makes the app move its views in several steps. Send only where they end up, and only if that changed.
    __layout() { if (this.lq) return; this.lq = true; setImmediate(() => { this.lq = false; if (!this.#dead) this.__place(); }); }
    __place() { let z = 0; const walk = (v, ox, oy, vis) => { const x = ox + v.bounds.x, y = oy + v.bounds.y, s = vis && v.visible;
      if (v.webContents && !v.webContents.isDestroyed()) { v.webContents.owner = this; const m = { t: 'wc.place', wc: v.webContents.id, win: this.id, z: z++, visible: s, bounds: { x, y, width: v.bounds.width, height: v.bounds.height } }, k = JSON.stringify(m); if (v.webContents.placed !== k) { v.webContents.placed = k; host.send(m); } }
      v.children.forEach((c) => walk(c, x, y, s)); }; walk(this.contentView, 0, 0, true); }
    __ready() { if (!this.rts) { this.rts = true; this.emit('ready-to-show'); } }
    __resize(b) { this.b = { ...b }; this.contentView.bounds = { x: 0, y: 0, width: b.width, height: b.height }; this.__layout(); this.contentView.emit('bounds-changed'); this.emit('resize'); this.emit('resized'); }
    __focus(on) { if (on) { if (left) { front = this; return; } if (focused === this) return; focused = this; this.emit('focus', ev()); app.emit('browser-window-focus', ev(), this); } else if (focused === this) { focused = null; this.emit('blur', ev()); app.emit('browser-window-blur', ev(), this); } }
    show() { if (this.#dead) return; const was = this.#vis; this.#vis = true; host.send({ t: 'win.show', win: this.id }); if (!was) this.emit('show'); this.focus(); } showInactive() { this.#vis = true; host.send({ t: 'win.show', win: this.id, inactive: true }); this.emit('show'); }
    hide() { if (!this.#vis) return; this.#vis = false; host.send({ t: 'win.hide', win: this.id }); this.emit('hide'); this.__focus(false); }
    isVisible() { return this.#vis; } focus() { host.send({ t: 'win.focus', win: this.id }); if (this.#vis) this.__focus(true); } blur() { this.__focus(false); } isFocused() { return focused === this; }
    close() { if (this.#dead) return; const e = ev(); this.emit('close', e); if (e.defaultPrevented) return; this.destroy(); }
    destroy() { if (this.#dead) return; this.#dead = true; this.__focus(false); for (const w of this.__views()) if (w.type === 'window' && w === this.webContents) w.destroy(); windows.delete(this.id); host.send({ t: 'win.destroy', win: this.id }); this.emit('closed'); if (!windows.size && !quitting) app.emit('window-all-closed'); }
    isDestroyed() { return this.#dead; } minimize() { this.#min = true; host.send({ t: 'win.minimize', win: this.id }); this.emit('minimize'); } restore() { if (this.#min) { this.#min = false; this.emit('restore'); } } isMinimized() { return this.#min; }
    maximize() { this.#max = true; this.emit('maximize'); } unmaximize() { if (!this.main) { this.#max = false; this.emit('unmaximize'); } } isMaximized() { return this.#max; } setFullScreen(f) { this.#full = f; this.emit(f ? 'enter-full-screen' : 'leave-full-screen'); } isFullScreen() { return this.#full; } isSimpleFullScreen() { return false; } setSimpleFullScreen() {} isNormal() { return !this.#max && !this.#min && !this.#full; }
    setBounds(b) { if (this.main && this.#max) return; this.want = { width: b.width ?? this.want.width, height: b.height ?? this.want.height }; const n = { ...this.b, ...b, ...this.__clamp() }; host.send({ t: 'win.bounds', win: this.id, bounds: n }); this.__resize(n); } getBounds() { return { ...this.b }; } getNormalBounds() { return { ...this.b }; } getContentBounds() { return { ...this.b }; } setContentBounds(b) { this.setBounds(b); }
    setSize(width, height) { this.setBounds({ width, height }); } getSize() { return [this.b.width, this.b.height]; } setContentSize(w, h) { this.setSize(w, h); } getContentSize() { return this.getSize(); } setPosition(x, y) { this.setBounds({ x, y }); } getPosition() { return [this.b.x, this.b.y]; } center() {}
    setMinimumSize(w, h) { this.min = [w, h]; } getMinimumSize() { return this.min || [0, 0]; } setMaximumSize() {} getMaximumSize() { return [0, 0]; } setAspectRatio() {}
    setTitle(t) { this.#title = t; host.send({ t: 'win.title', win: this.id, title: t }); } getTitle() { return this.#title; } get title() { return this.#title; } set title(t) { this.setTitle(t); }
    setBackgroundColor(c) { this.bg = c; host.send({ t: 'win.bg', win: this.id, bg: c }); } getBackgroundColor() { return this.bg || this.options.backgroundColor || '#FFFFFF'; }
    setContentView(v) { this.contentView = v; v.win = this; this.__layout(); } getContentView() { return this.contentView; } getChildWindows() { return [...windows.values()].filter((w) => w.parent === this); } getParentWindow() { return this.parent; } setParentWindow(p) { this.parent = p; } isModal() { return !!this.options.modal; }
    getNativeWindowHandle() { return Buffer.alloc(8); } getMediaSourceId() { return `window:${this.id}:0`; } setAlwaysOnTop() {} isAlwaysOnTop() { return false; } moveTop() {} moveAbove() {} setOpacity() {} getOpacity() { return 1; } setHasShadow() {} hasShadow() { return false; } setSkipTaskbar() {} setIcon() {} setMenu() {} removeMenu() {} setMenuBarVisibility() {} isMenuBarVisible() { return false; } setAutoHideMenuBar() {} isMenuBarAutoHide() { return true; }
    setProgressBar() {} flashFrame() {} setOverlayIcon() {} setVisibleOnAllWorkspaces() {} isVisibleOnAllWorkspaces() { return false; } setIgnoreMouseEvents() {} setContentProtection() {} isContentProtected() { return false; } setFocusable() {} isFocusable() { return true; } setTitleBarOverlay() {} setWindowButtonVisibility() {} setWindowButtonPosition() {} getWindowButtonPosition() { return null; } setVibrancy() {} setBackgroundMaterial() {} setShape() {} setEnabled() {} isEnabled() { return true; } setDocumentEdited() {} isDocumentEdited() { return false; } setRepresentedFilename() {} getRepresentedFilename() { return ''; } invalidateShadow() {} setKiosk() {} isKiosk() { return false; } isTabletMode() { return true; } setTouchBar() {} setSheetOffset() {} hookWindowMessage() {} unhookWindowMessage() {} setAccentColor() {} getAccentColor() { return ''; }
    setResizable(v) { this.resizable = v; } isResizable() { return this.resizable; } setMovable(v) { this.movable = v; } isMovable() { return this.movable; } setMinimizable(v) { this.minimizable = v; } isMinimizable() { return this.minimizable; } setMaximizable(v) { this.maximizable = v; } isMaximizable() { return this.maximizable; } setClosable(v) { this.closable = v; } isClosable() { return this.closable; } setFullScreenable(v) { this.fullScreenable = v; } isFullScreenable() { return this.fullScreenable; }
    static getAllWindows() { return [...windows.values()]; } static getFocusedWindow() { return focused; } static fromId(i) { return windows.get(i) ?? null; }
  }
  class BrowserWindow extends BaseWindow {
    constructor(o = {}) { const v = new WebContentsView({ webPreferences: o.webPreferences, webContents: o.webContents }); super({ ...o, __view: v }); this.webContents = v.webContents; this.webContents.owner = this; this.__layout(); app.emit('browser-window-created', ev(), this); }
    loadURL(u, o) { return this.webContents.loadURL(u, o); } loadFile(f, o) { return this.webContents.loadFile(f, o); } reload() { this.webContents.reload(); } capturePage(r) { return this.webContents.capturePage(r); }
    getBrowserViews() { return []; } getBrowserView() { return null; } setBrowserView() {} addBrowserView(v) { this.contentView.addChildView(v); } removeBrowserView(v) { this.contentView.removeChildView(v); } focusOnWebView() { this.webContents.focus(); } blurWebView() {} showDefinitionForSelection() {} previewFile() {}
    get id() { return this._id; } set id(v) { this._id = v; }
    static getAllWindows() { return [...windows.values()].filter((w) => w instanceof BrowserWindow); } static getFocusedWindow() { return focused instanceof BrowserWindow ? focused : null; } static fromId(i) { return windows.get(i) ?? null; } static fromWebContents(w) { return w?.owner ?? null; } static fromBrowserView(v) { return v?.webContents?.owner ?? null; }
  }

  // ---- ports and helper processes
  class MessagePortMain extends EventEmitter {
    constructor(p) { super(); this.port = p; p.on('message', (data) => this.emit('message', { data: data?.data, ports: (data?.ports || []).map((x) => new MessagePortMain(x)) })); p.on('close', () => this.emit('close')); }
    start() { this.port.start(); } close() { this.port.close(); } postMessage(data, ports = []) { const r = ports.map((p) => p.port); this.port.postMessage({ data, ports: r }, r); }
    on(e, f) { super.on(e, f); if (e !== 'message' || !this.port) return this; return this; }
  }
  class MessageChannelMain { constructor() { const c = new MessageChannel(); this.port1 = new MessagePortMain(c.port1); this.port2 = new MessagePortMain(c.port2); for (const p of [c.port1, c.port2]) p.unref?.(); } }
  const utilityProcess = { fork: (m, a = [], o = {}) => {
    const c = cp.fork(path.join(__dirname, 'utility.js'), [m, ...a], { env: { ...(o.env || process.env), CDA_RES: resources }, cwd: o.cwd, execArgv: o.execArgv || [], serialization: 'advanced', stdio: [o.stdio === 'pipe' || o.stdio?.[0] === 'pipe' ? 'pipe' : 'ignore', o.stdio === 'pipe' || o.stdio?.[1] === 'pipe' ? 'pipe' : 'inherit', o.stdio === 'pipe' || o.stdio?.[2] === 'pipe' ? 'pipe' : 'inherit', 'ipc'] });
    const u = new EventEmitter(), ports = new Map(); let n = 0; u.stdout = c.stdout; u.stderr = c.stderr;
    Object.defineProperty(u, 'pid', { get: () => (c.exitCode === null && c.signalCode === null ? c.pid : undefined) });
    u.kill = () => c.kill();
    u.postMessage = (data, transfer = []) => { const ids = transfer.map((p) => { const id = `p${++n}`; ports.set(id, p); p.on('message', (e) => c.connected && c.send({ port: id, data: e.data })); p.on('close', () => c.connected && c.send({ port: id, close: true })); p.start(); return id; }); if (c.connected) c.send({ data, ports: ids }); };
    c.on('message', (x) => { if (x.port) { const p = ports.get(x.port); if (p) x.close ? p.close() : p.postMessage(x.data); } else u.emit('message', x.data); });
    c.on('spawn', () => u.emit('spawn')); c.on('exit', (code, sig) => u.emit('exit', code ?? (sig ? 1 : 0))); c.on('error', (e) => { console.error('[utility]', e.message); u.emit('error', 'FatalError', '', ''); });
    return u; } };

  // ---- menus, dialogs, shell and device state
  class MenuItem { constructor(o) { Object.assign(this, { type: o.submenu ? 'submenu' : 'normal', enabled: true, visible: true, checked: false, label: '', id: undefined }, o); if (o.submenu && !(o.submenu instanceof Menu)) this.submenu = Menu.buildFromTemplate(o.submenu); this.commandId = ++MenuItem.n; } } MenuItem.n = 0;
  class Menu extends EventEmitter {
    items = []; static app = null; append(i) { this.items.push(i); } insert(p, i) { this.items.splice(p, 0, i); } getMenuItemById(id) { for (const i of this.items) { if (i.id === id) return i; const s = i.submenu?.getMenuItemById(id); if (s) return s; } return null; }
    static buildFromTemplate(t) { const m = new Menu(); t.forEach((i) => m.append(i instanceof MenuItem ? i : new MenuItem(i))); return m; } static setApplicationMenu(m) { Menu.app = m; } static getApplicationMenu() { return Menu.app; } static sendActionToFirstResponder() {}
    /** Runs the menu entry a keyboard shortcut belongs to. Editing keys stay with the page, which knows them already. */
    static __press(k, c) {
      if (!Menu.app || !(k.control || k.meta || k.alt || /^F\d+$/.test(k.key))) return false;
      const names = { plus: '+', space: ' ', esc: 'escape', return: 'enter', left: 'arrowleft', right: 'arrowright', up: 'arrowup', down: 'arrowdown' }, edit = /^(undo|redo|cut|copy|paste|pasteandmatchstyle|selectall|delete)$/i;
      const hit = (a) => { const l = String(a).toLowerCase().split(/\+(?!$)/), key = l.pop(), on = (...n) => l.some((x) => n.includes(x));
        return (names[key] ?? key) === k.key.toLowerCase() && on('ctrl', 'control', 'cmdorctrl', 'commandorcontrol') === k.control && on('shift') === k.shift && on('alt', 'option', 'altgr') === k.alt && on('cmd', 'command', 'super', 'meta') === k.meta; };
      const find = (m) => { for (const i of m.items) { if (i.enabled === false) continue; if (i.submenu) { const x = find(i.submenu); if (x) return x; } else if (i.accelerator && hit(i.accelerator)) return i; } return null; };
      const i = find(Menu.app); if (!i || edit.test(i.role || '')) return false;
      if (i.click) i.click(i, focused || c.owner, ev()); else if (typeof c[i.role] === 'function') c[i.role](); else return false; return true;
    }
    popup(o = {}) { this.emit('menu-will-show'); const flat = new Map(); const ser = (m) => m.items.filter((i) => i.visible).map((i) => { flat.set(i.commandId, i); return { id: i.commandId, type: i.type, label: (i.label || i.role || '').replace(/&(?!&)/g, ''), enabled: i.enabled, checked: i.checked, sub: i.submenu ? ser(i.submenu) : undefined }; });
      host.call({ t: 'menu', items: ser(this), x: o.x, y: o.y }).catch(() => null).then((id) => { const i = flat.get(id); this.emit('menu-will-close'); if (i) { const w = o.window || focused, c = w?.webContents; if (i.click) i.click(i, w, ev()); else if (typeof c?.[i.role] === 'function') c[i.role](); } o.callback?.(); }); }
    closePopup() {}
  }
  class Tray extends EventEmitter { setImage() {} setToolTip() {} setTitle() {} getTitle() { return ''; } setContextMenu() {} popUpContextMenu() {} closeContextMenu() {} setPressedImage() {} setIgnoreDoubleClickEvents() {} getBounds() { return { x: 0, y: 0, width: 0, height: 0 }; } destroy() { this.dead = true; } isDestroyed() { return !!this.dead; } displayBalloon() {} focus() {} getGUID() { return null; } }
  const opt = (a) => (a[0] instanceof BaseWindow || a[0] == null ? a[1] : a[0]) || {};
  // What closing a question without an answer means. With no button that says no, it has to be answered: a stray tap must never agree.
  const refusal = (o) => { if (o.cancelId !== undefined) return o.cancelId; const l = o.buttons || [], i = l.findIndex((b) => /^(cancel|no)$/i.test(b.replace(/&/g, ''))); return i >= 0 ? i : l.length < 2 ? 0 : undefined; };
  const dialog = {
    showMessageBox: (...a) => { const o = opt(a); return host.call({ t: 'dialog', title: o.title, message: o.message, detail: o.detail, buttons: o.buttons?.length ? o.buttons : ['OK'], cancelId: refusal(o), checkbox: o.checkboxLabel, checked: o.checkboxChecked }).then((r) => ({ response: r?.response ?? o.cancelId ?? 0, checkboxChecked: !!r?.checked })); },
    showMessageBoxSync: (...a) => { const o = opt(a); host.send({ t: 'toast', text: o.message }); return refusal(o) ?? o.buttons.length - 1; }, showErrorBox: (title, text) => { console.error('[errorBox]', title, text); host.send({ t: 'error', title, text }); },
    showOpenDialog: (...a) => { const o = opt(a); return host.call({ t: 'open', title: o.title, properties: o.properties || ['openFile'], filters: o.filters, defaultPath: o.defaultPath, into: path.join(home, '.cache/from-phone') }).then((r) => ({ canceled: !r?.length, filePaths: r || [] })); }, showOpenDialogSync: () => undefined,
    showSaveDialog: (...a) => { const o = opt(a); return host.call({ t: 'save', title: o.title, defaultPath: o.defaultPath, filters: o.filters }).then((r) => ({ canceled: !r, filePath: r || '' })); }, showSaveDialogSync: () => undefined, showCertificateTrustDialog: () => Promise.resolve() };
  const shell = { openExternal: (u) => host.call({ t: 'openExternal', url: String(u) }).then(noop), openPath: (p) => host.call({ t: 'openPath', path: p }).then(() => '', (e) => e.message), showItemInFolder: (p) => host.send({ t: 'openPath', path: p, show: true }), beep: noop,
    trashItem: async (p) => { const d = path.join(home, '.local/share/Trash/files'); await fs.promises.mkdir(d, { recursive: true }); await fs.promises.cp(p, path.join(d, `${path.basename(p)}.${Date.now()}`), { recursive: true }); await fs.promises.rm(p, { recursive: true }); }, readShortcutLink() { throw new Error('Windows only'); }, writeShortcutLink: () => false };
  const state = { width: +process.env.CDA_WIDTH || 1200, height: +process.env.CDA_HEIGHT || 800, scale: +process.env.CDA_SCALE || 1, dark: process.env.CDA_DARK === '1', battery: false, clip: '' };
  const display = () => { const r = { x: 0, y: 0, width: state.width, height: state.height }; return { id: 1, label: 'Phone', bounds: r, workArea: { ...r }, size: { width: r.width, height: r.height }, workAreaSize: { width: r.width, height: r.height }, scaleFactor: state.scale, rotation: 0, internal: true, touchSupport: 'available', monochrome: false, accelerometerSupport: 'available', colorSpace: '', colorDepth: 24, depthPerComponent: 8, displayFrequency: 60, nativeOrigin: { x: 0, y: 0 }, detected: true, maximumCursorSize: { width: 0, height: 0 } }; };
  const same = (x) => x;
  const screen = Object.assign(new EventEmitter(), { getPrimaryDisplay: display, getAllDisplays: () => [display()], getDisplayMatching: display, getDisplayNearestPoint: display, getCursorScreenPoint: () => ({ x: 0, y: 0 }), dipToScreenPoint: same, screenToDipPoint: same, dipToScreenRect: (_w, r) => r, screenToDipRect: (_w, r) => r });
  class NativeTheme extends EventEmitter { #s = 'system'; get themeSource() { return this.#s; } set themeSource(v) { const b = this.shouldUseDarkColors; this.#s = v; host.send({ t: 'theme', source: v }); if (b !== this.shouldUseDarkColors) this.emit('updated'); } get shouldUseDarkColors() { return this.#s === 'dark' || (this.#s === 'system' && state.dark); } shouldUseHighContrastColors = false; shouldUseInvertedColorScheme = false; inForcedColorsMode = false; prefersReducedTransparency = false; shouldUseDarkColorsForSystemIntegratedUI = false; shouldDifferentiateWithoutColor = false; }
  const nativeTheme = new NativeTheme();
  // Electron's clipboard answers with promises since version 45. The phone's own is asked each time: other apps change it.
  class ClipboardItem { constructor(o) { this.o = o; } get types() { return Object.keys(this.o); } async getType(t) { if (!(t in this.o)) throw new Error(`no ${t}`); const v = await this.o[t]; return v instanceof Blob ? v : new Blob([v], { type: t }); } }
  const onPhone = async () => (await host.call({ t: 'clip.read', full: true }).catch(() => null)) || {};
  const readText = async () => { const r = await onPhone(); if (typeof r.text === 'string') state.clip = r.text; return state.clip; };
  const png = async (v) => (v instanceof NativeImage ? v.toPNG() : Buffer.from(await v.arrayBuffer()));
  const clipboard = { readText, writeText: async (t) => { state.clip = String(t); host.send({ t: 'clip', text: state.clip }); },
    write: async (d) => {
      if (!Array.isArray(d)) { if (d.image && !d.image.isEmpty()) return clipboard.writeImage(d.image); state.clip = d.text ?? ''; host.send({ t: 'clip', text: state.clip, html: d.html }); return; }
      const get = async (t) => { const i = d.find((x) => x.types.includes(t)); return i && i.getType(t); }, image = await get('image/png'), text = await get('text/plain'), html = await get('text/html');
      if (!image && !text && !html) throw new Error('this kind of content cannot be copied');
      if (image && !text) { host.send({ t: 'clip', image: (await png(image)).toString('base64') }); return; }
      state.clip = text ? await text.text() : ''; host.send({ t: 'clip', text: state.clip, html: html ? await html.text() : undefined }); },
    read: async () => { const r = await onPhone(), o = {}; if (r.text) o['text/plain'] = r.text; if (r.html) o['text/html'] = r.html; if (r.image) o['image/png'] = new Blob([Buffer.from(r.image, 'base64')], { type: 'image/png' }); return Object.keys(o).length ? [new ClipboardItem(o)] : []; },
    readHTML: async () => (await onPhone()).html || '', writeHTML: async (t) => { host.send({ t: 'clip', text: String(t).replace(/<[^>]*>/g, ''), html: String(t) }); }, readRTF: async () => '', writeRTF: async () => {},
    readImage: async () => nativeImage.createFromBuffer(Buffer.from((await onPhone()).image || '', 'base64')), writeImage: async (i) => { host.send({ t: 'clip', image: (await png(i)).toString('base64') }); },
    readBuffer: () => Buffer.alloc(0), writeBuffer: async () => {}, readBookmark: () => ({ title: '', url: '' }), writeBookmark: async () => {}, availableFormats: () => (state.clip ? ['text/plain'] : []), has: () => false, clear: () => clipboard.writeText(''), readFindText: () => '', writeFindText: noop };
  class Notification extends EventEmitter { constructor(o = {}) { super(); Object.assign(this, o); this.nid = crypto.randomUUID(); } static live = new Map(); static isSupported() { return true; } static handleActivation() {} static getHistory() { return Promise.resolve([]); } show() { Notification.live.set(this.nid, this); host.send({ t: 'notify', id: this.nid, title: this.title, body: this.body, silent: !!this.silent }); this.emit('show', ev()); } close() { Notification.live.delete(this.nid); host.send({ t: 'notify.close', id: this.nid }); this.emit('close', ev()); } }
  let left = 0, front = null; const away = () => (left ? Math.floor((performance.now() - left) / 1000) : 0);
  // Off screen counts as idle and unfocused: Claude then slows its own timers and pauses its polling.
  host.on('seen', (m) => { if (m.on === !left) return; if (m.on) { left = 0; const w = front; front = null; if (w && !w.isDestroyed() && w.isVisible()) w.__focus(true); } else { left = performance.now(); front = focused; focused?.__focus(false); } });
  const powerMonitor = Object.assign(new EventEmitter(), { getSystemIdleState: (s) => (away() >= s ? 'idle' : 'active'), getSystemIdleTime: away, isOnBatteryPower: () => state.battery, getCurrentThermalState: () => 'nominal' }); Object.defineProperty(powerMonitor, 'onBatteryPower', { get: () => state.battery });
  let psb = 0; const blockers = new Map(); const powerSaveBlocker = { start: (type) => { blockers.set(++psb, type); host.send({ t: 'wake', on: true, type }); return psb; }, stop: (i) => { const type = blockers.get(i); if (!blockers.delete(i)) return false; if (![...blockers.values()].includes(type)) host.send({ t: 'wake', on: false, type }); return true; }, isStarted: (i) => blockers.has(i) };
  // The key comes from the host (Android Keystore); without one, encryption is reported unavailable.
  const key = process.env.CDA_KEY ? crypto.createHash('sha256').update(process.env.CDA_KEY).digest() : null; delete process.env.CDA_KEY;
  const safeStorage = { isEncryptionAvailable: () => !!key, getSelectedStorageBackend: () => (key ? 'gnome_libsecret' : 'basic_text'), setUsePlainTextEncryption: noop,
    encryptString: (s) => { if (!key) throw new Error('Encryption is not available'); const iv = crypto.randomBytes(12), c = crypto.createCipheriv('aes-256-gcm', key, iv); const d = Buffer.concat([c.update(String(s), 'utf8'), c.final()]); return Buffer.concat([Buffer.from('a10'), iv, c.getAuthTag(), d]); },
    decryptString: (b) => { b = Buffer.from(b); if (!key || b.subarray(0, 3).toString() !== 'a10') throw new Error('Error while decrypting the ciphertext provided to safeStorage.decryptString.'); const d = crypto.createDecipheriv('aes-256-gcm', key, b.subarray(3, 15)); d.setAuthTag(b.subarray(15, 31)); return Buffer.concat([d.update(b.subarray(31)), d.final()]).toString('utf8'); } };
  safeStorage.isAsyncEncryptionAvailable = async () => !!key; safeStorage.encryptStringAsync = async (s) => safeStorage.encryptString(s); safeStorage.decryptStringAsync = async (b) => ({ result: safeStorage.decryptString(b), shouldReEncrypt: false });
  const autoUpdater = Object.assign(new EventEmitter(), { setFeedURL: noop, getFeedURL: () => '', checkForUpdates: noop, quitAndInstall: noop });
  const params = {}; const crashReporter = { start: noop, addExtraParameter: (k, v) => { params[k] = v; }, removeExtraParameter: (k) => { delete params[k]; }, getParameters: () => ({ ...params }), getUploadToServer: () => false, setUploadToServer: noop, getLastCrashReport: () => null, getUploadedReports: () => [], getCrashesDirectory: () => app.getPath('crashDumps') };
  const media = { getMediaAccessStatus: (k) => state.media?.[k] ?? 'granted', askForMediaAccess: (k) => host.call({ t: 'media.ask', kind: k }).then((r) => r === true), getAnimationSettings: () => ({ shouldRenderRichAnimation: true, scrollAnimationsEnabledBySystem: true, prefersReducedMotion: false }), getAccentColor: () => 'd97757ff', getColor: () => '#000000', canPromptTouchID: () => false, promptTouchID: () => Promise.reject(new Error('unavailable')), isTrustedAccessibilityClient: () => false, getUserDefault: () => undefined, subscribeNotification: () => 0, unsubscribeNotification: noop };
  const systemPreferences = strict('systemPreferences', Object.assign(new EventEmitter(), media));

  // ---- events from the host
  const wc = (m) => contents.get(m.wc);
  host.on('wc.event', (m) => wc(m)?.__event(m)); host.on('ipc', (m) => wc(m)?.__ipc(m)); host.on('port', (m) => wc(m)?.__portMessage(m)); host.on('eval', (m) => wc(m)?.__evalDone(m)); host.on('quit', () => { setTimeout(() => process.exit(0), 4000); app.quit(); }); // the app's own restart; never wait forever
 
  host.on('ask.navigate', (m) => host.send({ t: 'answer', rid: m.rid, ok: (m.redirect ? wc(m)?.__willRedirect(m.url) : wc(m)?.__willNavigate(m.url)) ?? false }));
  host.on('ask.request', async (m) => { let r = 'block'; try { r = await wc(m)?.__mayRequest(m) ?? 'block'; } catch {} host.send({ t: 'request.answer', rid: m.rid, r }); }); 
  host.on('ask.permission', (m) => { const w = wc(m), f = w?.session.pr, r = (ok) => host.send({ t: 'request.answer', rid: m.rid, r: ok ? 'ok' : 'block' }); if (!f) return r(false);
    try { f(w, 'media', r, { mediaTypes: m.kinds, securityOrigin: m.origin, requestingUrl: m.origin, isMainFrame: m.main }); } catch { r(false); } });
  host.on('wc.open', (m) => wc(m)?.__windowOpen(m.url, m.name || '', m.features || '', !!m.top));
  host.on('key', (m) => { let took = false; try { took = !!wc(m)?.__key(m); } finally { host.send({ t: 'key.done', rid: m.rid, took }); } });
  host.on('fetch', (m) => (wc(m)?.session ?? Session.defaultSession()).__serve(m, wc(m), host));
  host.on('win.resized', (m) => windows.get(m.win)?.__resize(m.bounds)); host.on('win.focused', (m) => windows.get(m.win)?.__focus(m.on)); host.on('win.close', (m) => windows.get(m.win)?.close());
  host.on('state', (m) => { const dark = nativeTheme.shouldUseDarkColors, bat = state.battery; Object.assign(state, m.state); if (dark !== nativeTheme.shouldUseDarkColors) nativeTheme.emit('updated'); if (bat !== state.battery) powerMonitor.emit(state.battery ? 'on-battery' : 'on-ac'); if (m.state.width) for (const w of windows.values()) w.__fit(); if (m.state.width) screen.emit('display-metrics-changed', ev(), display(), ['bounds', 'workArea']); });
  host.on('wc.token', (m) => { const w = contents.get(m.wc); if (w) w.mainFrame.frameToken = m.token; }); host.on('openUrl', (m) => readyP.then(() => app.emit('second-instance', ev(), [process.argv[0], m.url], home, {}))); host.on('lifecycle', (m) => { powerMonitor.emit(m.foreground ? 'resume' : 'suspend'); }); host.on('notify.click', (m) => Notification.live.get(m.id)?.emit('click', ev()));

  const e = { app: strict('app', app), ipcMain, BrowserWindow, BaseWindow, View, WebContentsView, ImageView, BrowserView: WebContentsView, webContents, webFrameMain, session: Session.module, protocol: null, net: require('./net.js')(Session), Menu, MenuItem, Tray, dialog, shell, screen, nativeTheme, nativeImage, clipboard, ClipboardItem, Notification, powerMonitor, powerSaveBlocker, safeStorage, autoUpdater, crashReporter, systemPreferences, utilityProcess, MessageChannelMain, MessagePortMain,
    globalShortcut: { register: () => false, registerAll: noop, isRegistered: () => false, unregister: noop, unregisterAll: noop, setSuspended: noop, isSuspended: () => false },
    desktopCapturer: { getSources: () => Promise.resolve([]) }, contentTracing: { getCategories: () => Promise.resolve([]), startRecording: () => Promise.resolve(), stopRecording: () => Promise.reject(new Error('unsupported')), getTraceBufferUsage: () => Promise.resolve({ value: 0, percentage: 0 }) },
    netLog: { currentlyLogging: false, startLogging: () => Promise.resolve(), stopLogging: () => Promise.resolve() }, pushNotifications: Object.assign(new EventEmitter(), { registerForAPNSNotifications: () => Promise.reject(new Error('unsupported')), unregisterForAPNSNotifications: noop }), ShareMenu: class { popup() {} }, TouchBar: class {}, inAppPurchase: new EventEmitter(), parentPort: undefined };
  Object.defineProperty(e, 'protocol', { enumerable: true, get: () => Session.module.defaultSession.protocol });
  // The host reports the first real page; the launcher keeps this version only once that has happened.
  host.on('healthy', () => { if (process.env.CDA_HEALTHY) try { fs.writeFileSync(process.env.CDA_HEALTHY, ''); } catch {} });
  process.on('exit', () => { if (process.env.CDA_REPORT) fs.writeFileSync(process.env.CDA_REPORT, [...missing.keys()].sort().join('\n') + '\n'); });
  return strict('electron', e);
};
