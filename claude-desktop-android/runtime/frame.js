(() => {
  // Embedded pages, such as artifacts: Android cannot save what a page made itself, so hand over the bytes when the app asks.
  // It asks only for downloads that WebView has let through, so a frame that may not download still cannot.
  const blobs = new Map(), names = new Map(), make = URL.createObjectURL, drop = URL.revokeObjectURL, press = HTMLAnchorElement.prototype.click, post = port.postMessage.bind(port), S = JSON.stringify, P = JSON.parse;
  URL.createObjectURL = function createObjectURL(o) { const u = make.call(URL, o); if (o instanceof Blob) blobs.set(u, o); return u; };
  URL.revokeObjectURL = function revokeObjectURL(u) { drop.call(URL, u); setTimeout(() => { blobs.delete(u); names.delete(u); }, 30000); };
  const named = (a) => { if (a?.download && a.href.startsWith('blob:')) names.set(a.href, a.download); };
  HTMLAnchorElement.prototype.click = function () { named(this); return press.call(this); };
  addEventListener('click', (e) => named(e.composedPath().find((x) => x instanceof HTMLAnchorElement)), true);
  port.onmessage = async (e) => { const { url } = P(e.data), b = blobs.get(url), N = 393216; if (!b) return;
    try { for (let i = 0; i === 0 || i < b.size; i += N) { const u = new Uint8Array(await b.slice(i, i + N).arrayBuffer()); let s = ''; for (let j = 0; j < u.length; j += 32768) s += String.fromCharCode.apply(null, u.subarray(j, j + 32768));
      post(S({ t: 'blob', url, name: names.get(url) || '', mime: b.type, first: i === 0, last: i + N >= b.size, d: btoa(s) })); } } catch (x) { post(S({ t: 'blob', url, err: String(x) })); } };
  post(S({ t: 'frame' }));
})();
