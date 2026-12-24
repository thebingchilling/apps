'use strict';
// Structured-clone values <-> JSON. Shared with the page side (page.js keeps an identical copy of the format).
const T = '$cda';
function enc(v, seen = new Set()) {
  if (v === undefined) return { [T]: 'u' }; if (v === null || typeof v === 'string' || typeof v === 'boolean') return v;
  if (typeof v === 'number') return Number.isFinite(v) && !Object.is(v, -0) ? v : { [T]: 'n', v: Object.is(v, -0) ? '-0' : String(v) };
  if (typeof v === 'bigint') return { [T]: 'b', v: String(v) };
  if (typeof v === 'function' || typeof v === 'symbol') throw new Error('An object could not be cloned.');
  if (seen.has(v)) throw new Error('Cyclic values are not supported over IPC'); seen.add(v);
  try {
    if (v instanceof Date) return { [T]: 'd', v: v.getTime() }; if (v instanceof RegExp) return { [T]: 'r', v: v.source, f: v.flags };
    if (v instanceof Error) return { [T]: 'e', n: v.name, m: v.message, s: v.stack };
    if (v instanceof ArrayBuffer) return { [T]: 'a', k: 'ArrayBuffer', v: Buffer.from(v).toString('base64') };
    if (ArrayBuffer.isView(v)) return { [T]: 'a', k: Buffer.isBuffer(v) ? 'Uint8Array' : v.constructor.name, v: Buffer.from(v.buffer, v.byteOffset, v.byteLength).toString('base64') };
    if (v instanceof Map) return { [T]: 'm', v: [...v].map(([a, b]) => [enc(a, seen), enc(b, seen)]) }; if (v instanceof Set) return { [T]: 's', v: [...v].map((x) => enc(x, seen)) };
    if (Array.isArray(v)) return v.map((x) => enc(x, seen));
    const o = {}; for (const k of Object.keys(v)) Object.defineProperty(o, k, { value: enc(v[k], seen), writable: true, enumerable: true, configurable: true }); return T in o ? { [T]: 'o', v: Object.entries(o) } : o;
  } finally { seen.delete(v); }
}
function dec(v) {
  if (v === null || typeof v !== 'object') return v; if (Array.isArray(v)) return v.map(dec);
  switch (v[T]) {
    case undefined: { const o = {}; for (const k of Object.keys(v)) Object.defineProperty(o, k, { value: dec(v[k]), writable: true, enumerable: true, configurable: true }); return o; }
    case 'u': return undefined; case 'n': return v.v === '-0' ? -0 : Number(v.v); case 'b': return BigInt(v.v); case 'd': return new Date(v.v); case 'r': return new RegExp(v.v, v.f);
    case 'e': { const e = new Error(v.m); e.name = v.n; e.stack = v.s; return e; } case 'm': return new Map(v.v.map(([a, b]) => [dec(a), dec(b)])); case 's': return new Set(v.v.map(dec)); case 'o': return Object.fromEntries(v.v.map(([k, x]) => [k, dec(x)]));
    case 'a': { const b = Uint8Array.from(Buffer.from(v.v, 'base64')); const C = { Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array, Float32Array, Float64Array, BigInt64Array, BigUint64Array, DataView }[v.k]; return C ? new C(b.buffer) : b.buffer; }
  } throw new Error('bad IPC value');
}
module.exports = { encode: (v) => enc(v), decode: dec };
