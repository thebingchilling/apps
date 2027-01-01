'use strict';
// unasar.js <app.asar> <app.asar.unpacked> <out dir>: unpack the archive to a directory of the same name, checking each file's hash.
const fs = require('node:fs'), path = require('node:path'), crypto = require('node:crypto'); const [, , src, unpacked, out] = process.argv;
const fd = fs.openSync(src, 'r'), at = (n, p) => { const b = Buffer.alloc(n); let o = 0; while (o < n) { const r = fs.readSync(fd, b, o, n - o, p + o); if (!r) throw new Error('truncated archive'); o += r; } return b; };
const h = at(16, 0), size = h.readUInt32LE(4), head = JSON.parse(at(h.readUInt32LE(12), 16).toString('utf8')), base = 8 + size; let n = 0;
(function walk(node, rel) { const dst = path.join(out, rel); fs.mkdirSync(dst, { recursive: true });
  for (const [name, e] of Object.entries(node.files)) { if (name.includes('/') || name === '..' || name === '.') throw new Error('bad name in archive'); const r = path.join(rel, name), d = path.join(out, r);
    if (e.files) walk(e, r); else if (e.link) { if (path.relative(out, path.resolve(out, e.link)).startsWith('..')) throw new Error('bad link in archive'); fs.symlinkSync(path.relative(path.dirname(d), path.join(out, e.link)), d); }
    else { const b = e.unpacked ? fs.readFileSync(path.join(unpacked, r)) : at(e.size, base + Number(e.offset)); if (e.integrity && crypto.createHash('sha256').update(b).digest('hex') !== e.integrity.hash) throw new Error(`hash mismatch: ${r}`); fs.writeFileSync(d, b, { mode: e.executable ? 0o755 : 0o644 }); n++; } } })(head, ''); console.log(`${n} files`);
