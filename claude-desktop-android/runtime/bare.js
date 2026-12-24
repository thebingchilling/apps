(() => {
  // No scrollbars, the one change to Claude's looks. Its own preload draws wide ones, and its components, embedded pages and
  // code comparisons bring more. In the terminal the browser must not move the page either: touch.js scrolls it.
  const css = new CSSStyleSheet(); css.replaceSync('*{scrollbar-width:none!important}*::-webkit-scrollbar{display:none!important;width:0!important;height:0!important}.xterm{touch-action:none}.xterm .scrollbar{display:none!important}');
  const add = (r) => { if (!r.adoptedStyleSheets.includes(css)) r.adoptedStyleSheets = [...r.adoptedStyleSheets, css]; };
  add(document); for (const e of ['DOMContentLoaded', 'load']) addEventListener(e, () => add(document));
  const attach = Element.prototype.attachShadow; Element.prototype.attachShadow = function attachShadow(o) { const r = attach.call(this, o); queueMicrotask(() => add(r)); return r; };
})();
