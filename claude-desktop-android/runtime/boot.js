'use strict';
// Runs the unmodified Claude Desktop main process on plain Node.
// usage: node boot.js <resources dir> [claude:// url]
for (const k of ['LD_LIBRARY_PATH', 'PROOT_LOADER', 'PROOT_TMP_DIR']) delete process.env[k]; // for proot alone
if (process.env.CDA_DIRECT) { delete process.env.CDA_DIRECT; require('node:child_process').spawn('/opt/cda-direct/server', { stdio: 'ignore' }).on('error', (e) => console.error('[direct]', e.message)).unref(); } // native/run.c
const path = require('node:path'), Module = require('node:module'), fs = require('node:fs');
const resources = path.resolve(process.argv[2]);
const appPath = path.join(resources, 'app.asar');
const pkg = JSON.parse(fs.readFileSync(path.join(appPath, 'package.json'), 'utf8'));
const def = (o, k, value) => Object.defineProperty(o, k, { value, writable: true, configurable: true, enumerable: true });
def(process, 'type', 'browser'); def(process, 'resourcesPath', resources); def(process, 'noAsar', false);
def(process, 'versions', { ...process.versions, electron: process.env.CDA_ELECTRON || '45.8.2', chrome: process.env.CDA_CHROME || '156.0.8078.159' });
def(process, 'getSystemMemoryInfo', () => { const o = require('os'); return { total: o.totalmem() >> 10, free: o.freemem() >> 10 }; });
def(process, 'getProcessMemoryInfo', async () => ({ residentSet: process.memoryUsage.rss() >> 10, private: process.memoryUsage.rss() >> 10, shared: 0 }));
def(process, 'getCPUUsage', () => ({ percentCPUUsage: 0, idleWakeupsPerSecond: 0 }));
def(process, 'getSystemVersion', () => require('os').release());
def(process, 'getCreationTime', () => Date.now() - process.uptime() * 1000);
def(process, 'getHeapStatistics', () => require('v8').getHeapStatistics());
// Android hides some of /proc and netlink from apps; callers expect data, not exceptions.
const os = require('node:os'), cpus = os.cpus, nets = os.networkInterfaces;
os.cpus = () => { let c = []; try { c = cpus(); } catch {} return c.length ? c : Array.from({ length: os.availableParallelism?.() || 4 }, () => ({ model: 'ARM', speed: 0, times: { user: 0, nice: 0, sys: 0, idle: 0, irq: 0 } })); };
os.networkInterfaces = () => { try { return nets(); } catch { return {}; } };
require('./trial.js').watch();
Module.syncBuiltinESMExports();
process.on('uncaughtException', (e) => console.error('[uncaught]', e)); process.on('unhandledRejection', (e) => console.error('[unhandled]', e));
process.argv = [path.join(path.dirname(resources), 'claude-desktop'), ...process.argv.slice(3)];
if (process.env.CDA_KEY_STDIN) { delete process.env.CDA_KEY_STDIN; process.env.CDA_KEY = fs.readFileSync(0, 'utf8').trim(); } // electron.js takes it out of the environment again
const keepCode = require('./cache.js')(appPath, path.join(resources, '..', 'code-cache'));
const electron = require('./electron.js')({ appPath, pkg, resources });
const load = Module._load;
Module._load = function (id, parent, main) {
  if (id === 'electron' || id === 'electron/main' || id === 'electron/common') return electron;
  if (id === 'original-fs' || id === 'node:original-fs') return fs;
  return load.call(this, id, parent, main);
};
const gbm = process.getBuiltinModule;
// The same two for `await import(...)`, which does not go through Module._load.
globalThis[Symbol.for('cda.builtin')] = { electron, 'original-fs': fs };
Module.registerHooks({
  resolve: (id, ctx, next) => (id === 'electron' || id === 'original-fs' ? { url: `cda:${id}`, format: 'module', shortCircuit: true } : next(id, ctx)),
  load: (url, ctx, next) => { if (!url.startsWith('cda:')) return next(url, ctx); const id = url.slice(4), names = Object.keys(id === 'electron' ? electron : fs).filter((k) => /^[A-Za-z_$][\w$]*$/.test(k) && k !== 'default');
    return { format: 'module', shortCircuit: true, source: `const m = globalThis[Symbol.for('cda.builtin')][${JSON.stringify(id)}]; export default m;\n` + names.map((k, i) => `const v${i} = m.${k}; export { v${i} as ${k} };`).join('\n') }; } });
process.getBuiltinModule = (id) => (id === 'original-fs' ? fs : id === 'electron' ? electron : gbm.call(process, id));
require('./host.js').listen(process.env.CDA_SOCKET || path.join(electron.app.getPath('userData'), 'host.sock'));
const entry = path.join(appPath, pkg.main);
process.nextTick(() => electron.app.__start());
Module._load(entry, null, true);
// Remote Control works only while this keeps running, and Android stops apps nobody looks at. So say when it is switched on.
{ const dir = electron.app.getPath('userData'), name = 'remote-control-state.json', host = require('./host.js'); let was, soon;
  const look = () => { let on = false; try { on = /"serve"\s*:\s*("on"|true)/.test(fs.readFileSync(path.join(dir, name), 'utf8')); } catch {} if (on !== was) host.send({ t: 'reach', on: was = on }); };
  look(); try { fs.watch(dir, (_e, f) => { if (f && !f.startsWith(name)) return; clearTimeout(soon); soon = setTimeout(look, 300); }).unref(); } catch (e) { console.error('[reach]', e.message); } }
// Give back what starting up left behind, once things are quiet, and again whenever the app goes to the background.
let gc; const settle = () => { try { if (!gc) { require('node:v8').setFlagsFromString('--expose-gc'); gc = require('node:vm').runInNewContext('gc'); } gc({ type: 'major', flavor: 'last-resort' }); } catch {} };
electron.app.once('web-contents-created', () => setTimeout(keepCode.started, 1000).unref());
// Code is kept first: tidying up throws compiled code away and changes a flag that kept code depends on.
const tidy = () => keepCode(settle), link = require('./host.js'); link.once('healthy', () => setTimeout(tidy, 8000).unref()); setTimeout(tidy, 60000).unref(); link.on('lifecycle', (m) => { if (!m.foreground) setTimeout(tidy, 1000).unref(); });
