'use strict';
const http = require('node:http'), https = require('node:https'), { EventEmitter } = require('node:events');
module.exports = (Session) => ({
  fetch: (i, o) => Session.defaultSession().fetch(i, o), isOnline: () => true, get online() { return true; }, resolveHost: async (h) => ({ endpoints: (await require('node:dns').promises.lookup(h, { all: true })).map((a) => ({ address: a.address, family: a.family === 6 ? 'ipv6' : 'ipv4' })) }), WebSocket: globalThis.WebSocket,
  request(o, cb) {
    if (typeof o === 'string' || o instanceof URL) o = { url: String(o) };
    const u = new URL(o.url || `${o.protocol || 'https:'}//${o.host || o.hostname}${o.port ? ':' + o.port : ''}${o.path || '/'}`), ses = o.session || Session.defaultSession(), headers = { ...(o.headers || {}) };
    const r = new EventEmitter(), body = [], ac = new AbortController(); if (cb) r.on('response', cb);
    r.setHeader = (k, v) => { headers[k] = v; }; r.getHeader = (k) => headers[k]; r.removeHeader = (k) => { delete headers[k]; }; r.write = (d, _e, c) => { body.push(Buffer.from(d)); c?.(); return true; }; r.abort = () => { ac.abort(); r.emit('abort'); r.emit('close'); }; let follow = false; r.followRedirect = () => { follow = true; }; r.getUploadProgress = () => ({ active: false });
    const go = (href, method, n) => ses.fetch(href, { method, headers, body: body.length && !/^(GET|HEAD)$/.test(method) ? Buffer.concat(body) : undefined, credentials: o.credentials, signal: ac.signal, redirect: o.redirect || 'follow' }).then((x) => {
      // Electron reports a redirect and drops the request unless told to follow it.
      const at = o.redirect === 'manual' && x.status > 300 && x.status < 400 && x.headers.get('location'); if (at) { const to = new URL(at, href), get = x.status === 303 || (x.status < 303 && method === 'POST') ? 'GET' : method; x.body?.cancel().catch(() => {}); follow = false; r.emit('redirect', x.status, get, to.href, Object.fromEntries([...x.headers].map(([k, v]) => [k, [v]]))); if (ac.signal.aborted) return; if (!follow || n >= 20) throw new Error('Redirect was cancelled'); if (to.origin !== new URL(href).origin) for (const k of Object.keys(headers)) if (/^(authorization|cookie)$/i.test(k)) delete headers[k]; return go(to.href, get, n + 1); }
      return done(x); });
    const done = (x) => { const m = require('node:stream').Readable.fromWeb(x.body || new ReadableStream({ start(c) { c.close(); } })); m.statusCode = x.status; m.statusMessage = x.statusText; m.headers = Object.fromEntries(x.headers); m.httpVersion = '1.1'; r.emit('response', m); m.on('end', () => r.emit('close')); };
    r.end = (d) => { if (d) r.write(d); go(u.href, o.method || 'GET', 0).catch((e) => { if (!ac.signal.aborted) r.emit('error', e); r.emit('close'); }); return r; };
    return r; } });
