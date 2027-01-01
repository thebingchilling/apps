'use strict';
// Link to whatever draws the windows (the Android app, or the Chromium test harness).
// Newline-delimited JSON over a unix socket. Android is the client; we listen.
const net = require('node:net'), fs = require('node:fs'), { EventEmitter } = require('node:events');
class Host extends EventEmitter {
  constructor() { super(); this.sock = null; this.queue = []; this.pending = new Map(); this.seq = 0; }
  listen(path) {
    try { fs.unlinkSync(path); } catch {}
    this.server = net.createServer((s) => {
      if (this.sock) { s.destroy(); return; }
      this.sock = s; let buf = [];
      s.on('data', (d) => {
        let i, start = 0;
        while ((i = d.indexOf(10, start)) >= 0) {
          buf.push(d.subarray(start, i)); start = i + 1;
          const line = Buffer.concat(buf).toString('utf8'); buf = [];
          if (!line) continue;
          let m; try { m = JSON.parse(line); } catch (e) { console.error('[host] bad message', e.message); continue; }
          this.#receive(m);
        }
        if (start < d.length) buf.push(d.subarray(start));
      });
      s.on('error', () => {});
      s.on('close', () => { this.sock = null; this.emit('disconnected'); });
      for (const l of this.queue) s.write(l); this.queue = [];
      this.emit('connected');
    });
    const old = process.umask(0o077);
    this.server.listen(path); process.umask(old); this.server.unref();
  }
  #receive(m) {
    if (m.re !== undefined) {
      const p = this.pending.get(m.re); if (!p) return; this.pending.delete(m.re);
      m.error ? p.reject(new Error(m.error)) : p.resolve(m.result);
    } else this.emit(m.t, m);
  }
  send(m) { const l = JSON.stringify(m) + '\n'; if (this.sock) this.sock.write(l); else this.queue.push(l); }
  call(m) { const id = ++this.seq; return new Promise((resolve, reject) => { this.pending.set(id, { resolve, reject }); this.send({ ...m, id }); }); }
}
module.exports = new Host();
