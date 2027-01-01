'use strict';
// Child side of utilityProcess.fork: supplies process.parentPort, then runs the real entry.
const { EventEmitter } = require('node:events'), Module = require('node:module'), fs = require('node:fs');
require('./trial.js').watch(); Module.syncBuiltinESMExports();
const entry = process.argv[2]; process.argv.splice(1, 2, entry);
const pp = new EventEmitter(), ports = new Map(); let held = [];
class Port extends EventEmitter { #q = []; #on = false; constructor(id) { super(); this.id = id; } start() { this.#on = true; for (const m of this.#q.splice(0)) this.emit('message', { data: m, ports: [] }); } __in(m) { this.#on ? this.emit('message', { data: m, ports: [] }) : this.#q.push(m); } postMessage(data) { process.send({ port: this.id, data }); } close() { if (ports.delete(this.id)) { process.send({ port: this.id, close: true }); this.emit('close'); } } }
const deliver = (m) => { const l = m.ports.map((id) => { const p = new Port(id); ports.set(id, p); return p; }); pp.emit('message', { data: m.data, ports: l }); };
process.on('message', (m) => { if (m.port) { const p = ports.get(m.port); if (!p) return; if (m.close) { ports.delete(m.port); p.emit('close'); } else p.__in(m.data); } else if (held && !pp.listenerCount('message')) { held.push(m); } else deliver(m); });
pp.on('newListener', (e) => { if (e === 'message' && held) { const h = held; held = null; setImmediate(() => h.forEach(deliver)); } });
process.on('disconnect', () => process.exit()); // as in Electron, a helper ends with Claude
pp.postMessage = (data) => process.send({ data }); pp.start = () => {}; pp.pause = () => {};
Object.defineProperty(process, 'parentPort', { value: pp }); Object.defineProperty(process, 'type', { value: 'utility' }); Object.defineProperty(process, 'resourcesPath', { value: process.env.CDA_RES }); process.noAsar = false;
const load = Module._load; Module._load = function (id, ...r) { if (id === 'original-fs') return fs; if (id === 'electron') return { net: { fetch, isOnline: () => true }, systemPreferences: {} }; return load.call(this, id, ...r); };
import(require('node:url').pathToFileURL(entry).href).catch((e) => { console.error(e); process.exit(1); });
