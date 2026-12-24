'use strict';
// Claude ships caches of its compiled code, but only Electron can read them. Without one, compiling takes over half of a start.
// So make our own after the first start. They sit next to the version they belong to and are deleted with it.
const vm = require('node:vm'), fs = require('node:fs'), path = require('node:path'), Module = require('node:module');
module.exports = (appPath, dir) => {
  const Real = vm.Script, fresh = new Map(); let done = false;
  vm.Script = class Script extends Real {
    constructor(code, options) {
      const o = typeof options === 'string' ? { filename: options } : { ...options }, name = o.filename;
      if (typeof code !== 'string' || code.length < 8192 || typeof name !== 'string' || !name.startsWith(appPath + path.sep)) { super(code, options); return; }
      const file = path.join(dir, `${path.relative(appPath, name).replace(/[^\w.-]/g, '_')}.${code.length}`); let data; try { data = fs.readFileSync(file); } catch {}
      super(code, data ? { ...o, cachedData: data } : o);
      if (!done && (!data || this.cachedDataRejected)) fresh.set(file, this);
    }
  };
  Module.syncBuiltinESMExports();
  return () => {
    done = true; const l = [...fresh]; fresh.clear(); if (!l.length) return; try { fs.mkdirSync(dir, { recursive: true }); } catch { return; }
    const next = () => { const x = l.pop(); if (!x) return; try { const t = `${x[0]}.${process.pid}`; fs.writeFileSync(t, x[1].createCachedData()); fs.renameSync(t, x[0]); } catch (e) { return console.error('[cache]', e.message); } setTimeout(next, 50).unref(); }; next();
  };
};
