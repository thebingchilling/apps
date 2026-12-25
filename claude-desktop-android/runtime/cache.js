'use strict';
// Claude ships caches of its compiled code, but only Electron can read them. Without one, compiling takes over half of a start.
// So make our own after the first start. They sit next to the version they belong to and are deleted with it.
const vm = require('node:vm'), fs = require('node:fs'), path = require('node:path'), Module = require('node:module'), crypto = require('node:crypto');
const sum = (b) => crypto.createHash('sha256').update(b).digest();
module.exports = (appPath, dir) => {
  const Real = vm.Script, fresh = new Map(), mark = path.join(dir, 'starting'); let done = false;
  // V8 trusts what it is given. If two starts in a row did not get past loading, the kept code might be why, so begin without it.
  // One alone means little: Android ends apps at any moment, and starting without this code takes about twice as long.
  let failed = 0; try { failed = fs.statSync(mark).size; } catch {}
  if (failed > 1) try { fs.rmSync(dir, { recursive: true }); } catch {}
  try { if (fs.existsSync(dir)) fs.appendFileSync(mark, 'x'); } catch {}
  // A phone can lose power in the middle of writing, so each file starts with a checksum of the rest.
  const read = (f) => { try { const b = fs.readFileSync(f), d = b.subarray(32); return sum(d).equals(b.subarray(0, 32)) ? d : undefined; } catch { return undefined; } };
  vm.Script = class Script extends Real {
    constructor(code, options) {
      const o = typeof options === 'string' ? { filename: options } : { ...options }, name = o.filename;
      if (typeof code !== 'string' || code.length < 8192 || typeof name !== 'string' || !name.startsWith(appPath + path.sep)) { super(code, options); return; }
      const file = path.join(dir, `${path.relative(appPath, name).replace(/[^\w.-]/g, '_')}.${code.length}`), data = read(file);
      super(code, data ? { ...o, cachedData: data } : o);
      if (!done && (!data || this.cachedDataRejected)) fresh.set(file, this);
    }
  };
  Module.syncBuiltinESMExports();
  const keep = (then = () => {}) => {
    const l = [...fresh]; done = true; fresh.clear(); if (!l.length) return then();
    try { fs.mkdirSync(dir, { recursive: true }); for (const f of fs.readdirSync(dir)) if (f.endsWith('.part')) fs.rmSync(path.join(dir, f)); } catch { return then(); }
    const next = () => { const x = l.pop(); if (!x) return then(); try { const d = x[1].createCachedData(), t = `${x[0]}.part`; fs.writeFileSync(t, Buffer.concat([sum(d), d])); fs.renameSync(t, x[0]); } catch (e) { console.error('[cache]', e.message); return then(); } setTimeout(next, 50).unref(); }; next();
  };
  keep.started = () => fs.rm(mark, () => {});
  return keep;
};
