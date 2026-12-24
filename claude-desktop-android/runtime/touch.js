((post) => {
  // A phone layer over Claude's own styles: no computer scrollbars (its preload draws 12 pixel wide ones), no grey flash on taps,
  // and rows and buttons a finger can hit. The overall size comes from Android, as the page's base text size.
  const css = new CSSStyleSheet(); css.replaceSync(`@media (pointer:coarse){
    *{scrollbar-width:none!important} html{-webkit-tap-highlight-color:transparent;touch-action:manipulation}
    .xterm{touch-action:none} .xterm .scrollbar{display:none!important}
    .cds-root{--cds-h-control:2.25rem!important;--cds-h-control--xs:1.75rem!important;--cds-h-control--sm:2rem!important;--cds-h-control--lg:2.75rem!important}
    .dframe-root,.df-sidebar-geometry{--df-row-h:2.5rem!important;--df-row-ctl:1.75rem!important}}`);
  const dress = () => { if (!document.adoptedStyleSheets.includes(css)) document.adoptedStyleSheets = [...document.adoptedStyleSheets, css]; };
  dress(); for (const e of ['DOMContentLoaded', 'load']) addEventListener(e, dress);
  // Phone keyboards have no Shift+Enter, and Claude Desktop sends on Enter. So Enter on a phone keyboard starts a new line,
  // and the send button sends. Android gives keys from such a keyboard no `code`; an attached keyboard has one and stays as is.
  let last = '';
  const box = (t) => {
    if (!t || !(t.isContentEditable || t.tagName === 'TEXTAREA') || t.closest('.xterm')) return null; // a terminal needs its Enter
    const e = t.isContentEditable ? t.closest('[contenteditable]:not([contenteditable=false])') || t : t;
    if (e.getAttribute('aria-activedescendant') || e.getAttribute('aria-expanded') === 'true' || /^(send|go|search|done|next)$/.test(e.getAttribute('enterkeyhint') || '')) return null; // Enter picks from an open list
    return e;
  };
  const line = (e, t) => {
    e.preventDefault(); e.stopImmediatePropagation();
    const k = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, shiftKey: true, bubbles: true, cancelable: true, composed: true };
    if (t.dispatchEvent(new KeyboardEvent('keydown', k))) document.execCommand(t.tagName === 'TEXTAREA' ? 'insertText' : 'insertLineBreak', false, '\n');
    t.dispatchEvent(new KeyboardEvent('keyup', k));
  };
  addEventListener('keydown', (e) => {
    if (!e.isTrusted) return; last = e.key;
    if (e.key !== 'Enter' || e.code || e.isComposing || e.shiftKey || e.ctrlKey || e.altKey || e.metaKey) return;
    const t = box(e.target); if (t) line(e, t);
  }, true);
  // Some keyboards send no key at all, only the edit.
  addEventListener('beforeinput', (e) => { if (!e.isTrusted || e.inputType !== 'insertParagraph' || last !== 'Unidentified') return; const t = box(e.target); if (t) line(e, t); }, true);
  // Claude's terminal scrolls only by wheel, and a swipe there would drag the screen around it. So a swipe becomes wheel turns that
  // keep the text under the finger, and runs on a little after a flick. The terminal counts wheelDelta in steps of 120 for 50 pixels.
  let swipe = null, glide = 0;
  const turn = (s, y) => s.on.dispatchEvent(new WheelEvent('wheel', { deltaY: y, wheelDeltaY: -y * 2.4, clientX: s.x, clientY: s.y, bubbles: true, cancelable: true, composed: true }));
  addEventListener('touchstart', (e) => { cancelAnimationFrame(glide); const t = e.touches[0]; swipe = e.touches.length === 1 && e.target.closest?.('.xterm') ? { on: e.target, x: t.clientX, y: t.clientY, at: e.timeStamp, speed: 0, moved: false } : null; }, { capture: true, passive: true });
  addEventListener('touchmove', (e) => {
    const s = swipe, t = e.touches[0]; if (!s) return; const y = s.y - t.clientY; if (!s.moved && Math.abs(y) < 8) return;
    s.moved = true; s.speed = s.speed * 0.6 + (y / Math.max(1, e.timeStamp - s.at)) * 0.4; s.y = t.clientY; s.at = e.timeStamp; turn(s, y); }, { capture: true, passive: true });
  addEventListener('touchend', (e) => {
    const s = swipe; swipe = null; if (!s?.moved || e.timeStamp - s.at > 80) return; let last = performance.now();
    const run = (now) => { const ms = Math.min(50, now - last); last = now; s.speed *= 0.997 ** ms; if (Math.abs(s.speed) < 0.03 || !s.on.isConnected) return; turn(s, s.speed * ms); glide = requestAnimationFrame(run); }; glide = requestAnimationFrame(run); }, { capture: true, passive: true });
  addEventListener('touchcancel', () => { swipe = null; }, { capture: true, passive: true });
  // The back gesture first closes what lies on top, as in any Android app. What ignores Escape once does not hold up the next one.
  const tried = new WeakSet();
  Object.defineProperty(window, '__cdaBack', { value: () => {
    const l = [...document.querySelectorAll('[role=dialog],[role=alertdialog],[role=menu],[role=listbox],#frame-peek-popover')].filter((e) => !e.closest('[inert]') && !tried.has(e) && e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && e.getBoundingClientRect().width > 1);
    const top = l.at(-1); if (!top) return false; tried.add(top); setTimeout(() => { if (!top.isConnected || top.closest('[inert]') || !top.checkVisibility()) tried.delete(top); }, 600);
    const at = top.contains(document.activeElement) ? document.activeElement : top;
    for (const t of ['keydown', 'keyup']) at.dispatchEvent(new KeyboardEvent(t, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true, composed: true }));
    return true; } });
  // Android's own bars take the page's colour, whichever theme Claude is set to.
  let tint = '', due, dot; const look = () => {
    due = 0; if (!document.body) return; dot ||= Object.assign(document.createElement('canvas'), { width: 1, height: 1 }).getContext('2d', { willReadFrequently: true });
    const over = []; for (let e = document.elementFromPoint(innerWidth / 2, 1); e; e = e.parentElement) over.push(e);
    for (const e of [...over, document.body]) {
      dot.clearRect(0, 0, 1, 1); dot.fillStyle = getComputedStyle(e).backgroundColor; dot.fillRect(0, 0, 1, 1); const [r, g, b, a] = dot.getImageData(0, 0, 1, 1).data; if (!a) continue;
      if (a === 255 && tint !== (tint = `${r},${g},${b}`)) post(JSON.stringify({ t: 'tint', r, g, b })); return; } };
  const soon = () => { due ||= setTimeout(look, 150); };
  Object.defineProperty(window, '__cdaTint', { value: () => { tint = ''; soon(); } }); // asked for again when the phone changes between light and dark
  addEventListener('load', soon); addEventListener('DOMContentLoaded', () => { soon(); new MutationObserver(soon).observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'data-mode', 'data-theme'] }); });
  matchMedia('(prefers-color-scheme: dark)').addEventListener('change', soon); addEventListener('popstate', soon); setTimeout(soon, 4000);
})(typeof port === 'function' ? port : port.postMessage.bind(port));
