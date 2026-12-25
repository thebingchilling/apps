'use strict';
const fs = require('node:fs'), zlib = require('node:zlib');
// Holds encoded images; pixel operations return the original, which is enough for icons and thumbnails.
const chunk = (t, d) => { const b = Buffer.alloc(d.length + 12); b.writeUInt32BE(d.length, 0); b.write(t, 4, 'latin1'); d.copy(b, 8); b.writeUInt32BE(zlib.crc32(b.subarray(4, d.length + 8)), d.length + 8); return b; };
// Electron's bitmaps are rows of blue, green, red, alpha.
const encode = (px, w, h) => {
  if (!w || !h || px.length < w * h * 4) return Buffer.alloc(0);
  const raw = Buffer.alloc((w * 4 + 1) * h); for (let y = 0, i = 0, o = 0; y < h; y++) { o++; for (let x = 0; x < w; x++, i += 4, o += 4) { raw[o] = px[i + 2]; raw[o + 1] = px[i + 1]; raw[o + 2] = px[i]; raw[o + 3] = px[i + 3]; } }
  const head = Buffer.alloc(13); head.writeUInt32BE(w, 0); head.writeUInt32BE(h, 4); head[8] = 8; head[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', head), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
};
class NativeImage {
  constructor(b = Buffer.alloc(0), size) { this.b = Buffer.from(b); this.s = size; }
  isEmpty() { return !this.b.length; }
  getSize() { if (this.s) return { ...this.s }; const b = this.b; if (b.length > 24 && b.readUInt32BE(0) === 0x89504e47) return { width: b.readUInt32BE(16), height: b.readUInt32BE(20) };
    if (b[0] === 0xff && b[1] === 0xd8) for (let i = 2; i + 9 < b.length; i += 2 + b.readUInt16BE(i + 2)) if (b[i] === 0xff && b[i + 1] >= 0xc0 && b[i + 1] <= 0xc3) return { width: b.readUInt16BE(i + 7), height: b.readUInt16BE(i + 5) };
    return { width: 0, height: 0 }; }
  toPNG() { return this.b; } toJPEG() { return this.b; } toBitmap() { return this.b; } getBitmap() { return this.b; } getNativeHandle() { return Buffer.alloc(8); }
  toDataURL() { return `data:${this.b[0] === 0xff ? 'image/jpeg' : 'image/png'};base64,${this.b.toString('base64')}`; }
  resize() { return this; } crop() { return this; } getAspectRatio() { const s = this.getSize(); return s.height ? s.width / s.height : 1; } getScaleFactors() { return [1]; } addRepresentation() {} setTemplateImage() {} isTemplateImage() { return false; } isMacTemplateImage = false;
}
exports.nativeImage = { createEmpty: () => new NativeImage(), createFromPath: (p) => { try { return new NativeImage(fs.readFileSync(p)); } catch { return new NativeImage(); } }, createFromBuffer: (b) => new NativeImage(b), createFromBitmap: (b, o) => new NativeImage(encode(b, o.width, o.height), { width: o.width, height: o.height }), createFromDataURL: (u) => new NativeImage(Buffer.from(u.split(',')[1] || '', 'base64')), createFromNamedImage: () => new NativeImage(), createThumbnailFromPath: async (p) => new NativeImage(await fs.promises.readFile(p)), createMenuSymbol: () => new NativeImage() };
exports.NativeImage = NativeImage;
