'use strict';
const http = require('node:http'), https = require('node:https'), { EventEmitter } = require('node:events');
module.exports = (Session) => ({
  fetch: (i, o) => Session.defaultSession().fetch(i, o), isOnline: () => true, get online() { return true; }, resolveHost: async (h) => ({ endpoints: (await require('node:dns').promises.lookup(h, { all: true })).map((a) => ({ address: a.address, family: a.family === 6 ? 'ipv6' : 'ipv4' })) }), WebSocket: globalThis.WebSocket,
  request(o, cb) {
    if (typeof o === 'string' || o instanceof URL) o = { url: String(o) };
    const u = new URL(o.url || `${o.protocol || 'https:'}//${o.host || o.hostname}${o.port ? ':' + o.port : ''}${o.path || '/'}`), ses = o.session || Session.defaultSession(), headers = { ...(o.headers || {}) };
    const r = new EventEmitter(), body = [], ac = new AbortController(); if (cb) r.on('response', cb);
    r.setHeader = (k, v) => { headers[k] = v; }; r.getHeader = (k) => headers[k]; r.removeHeader = (k) => { delete headers[k]; }; r.write = (d, _e, c) => { body.push(Buffer.from(d)); c?.(); return true; }; r.abort = () => { ac.abort(); r.emit('abort'); r.emit('close'); }; r.followRedirect = () => {}; r.getUploadProgress = () => ({ active: false });
    r.end = (d) => { if (d) r.write(d); ses.fetch(u.href, { method: o.method || 'GET', headers, body: body.length ? Buffer.concat(body) : undefined, signal: ac.signal, redirect: o.redirect || 'follow' }).then((x) => { const m = require('node:stream').Readable.fromWeb(x.body || new ReadableStream({ start(c) { c.close(); } })); m.statusCode = x.status; m.statusMessage = x.statusText; m.headers = Object.fromEntries(x.headers); m.httpVersion = '1.1'; r.emit('response', m); m.on('end', () => r.emit('close')); }, (e) => { if (!ac.signal.aborted) r.emit('error', e); r.emit('close'); }); return r; };
    return r; } });
