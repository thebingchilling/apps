(() => {
  // Without this, Claude's message box types the way it does in Desktop on a computer. It has its own way for phone keyboards.
  delete window.EditContext;
  // Some phones, such as those with a pen, report a mouse as well. Here everything is touch: no hovering, fingers only.
  const real = window.matchMedia, is = (q) => real.call(window, q).matches;
  if (!is('(pointer:coarse) and (hover:none)') || is('(any-hover:hover)') || is('(any-pointer:fine)')) {
    const kind = /\(\s*(?:any-)?(pointer|hover)\s*(?::\s*(\w+)\s*)?\)/g, touch = (q) => q.replace(kind, (_, k, v) => ((k === 'pointer' ? !v || v === 'coarse' : v === 'none') ? '(min-width:0px)' : '(min-width:99999px)'));
    window.matchMedia = function matchMedia(q) { return real.call(window, touch(String(q))); };
    if (!navigator.maxTouchPoints) Object.defineProperty(Navigator.prototype, 'maxTouchPoints', { get: () => 5, configurable: true });
    const seen = new WeakSet(), walk = (l) => { for (const r of l) { if (r instanceof CSSMediaRule) { const m = r.media.mediaText, t = touch(m); if (t !== m) r.media.mediaText = t; } if (r.cssRules?.length) walk(r.cssRules); } };
    const sheets = () => { for (const s of document.styleSheets) if (!seen.has(s)) try { walk(s.cssRules); seen.add(s); } catch {} };
    addEventListener('load', (e) => { if (e.target === document || e.target.tagName === 'LINK') sheets(); }, true);
    addEventListener('DOMContentLoaded', () => { sheets(); new MutationObserver(sheets).observe(document.head, { childList: true }); });
  }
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
  // Claude puts the cursor in the message box whenever a chat opens, which on a phone throws the keyboard up. So the box gets the
  // cursor, but the keyboard waits for a tap on it. Search and name fields, opened on purpose, are left alone.
  // A tap that leads to typing opens it: on the box or the frame around it, or on a choice that brings up a text field.
  let tap = null, tall = [0, 0]; const quiet = new WeakSet(), known = new WeakSet();
  const near = (e) => { const r = e.getBoundingClientRect(); return tap.x > r.left - 12 && tap.x < r.right + 12 && tap.y > r.top - 12 && tap.y < r.bottom + 12; };
  const inside = (e) => { if (!tap || tap.button) return false; if (near(e)) return true; const most = e.getBoundingClientRect().height + 160;
    for (let p = e.parentElement, i = 0; p && i < 6 && p.getBoundingClientRect().height <= most; p = p.parentElement, i++) if (p.contains(tap.on)) return true; return false; };
  // The page is only as tall as the keyboard leaves it, so a page shorter than it has been means the keyboard is open.
  const measure = () => { tall = [innerWidth, tall[0] === innerWidth ? Math.max(tall[1], innerHeight) : innerHeight]; }; measure(); addEventListener('resize', measure);
  const meant = (e) => { if (inside(e)) return true; if (!tap || performance.now() - tap.at > 1500 || tap.link || tap.url !== location.href) return false; return tap.field === e ? tap.up : !known.has(e); };
  const typing = (t) => t instanceof HTMLElement && !t.closest('.xterm') && (t.isContentEditable || t.tagName === 'TEXTAREA');
  addEventListener('pointerdown', (e) => { if (!e.isTrusted) return; const a = document.activeElement, on = (q) => !!e.target.closest?.(q);
    tap = { x: e.clientX, y: e.clientY, on: e.target, at: performance.now(), url: location.href, link: on('a,[role=link]'), button: on('button,a,[role=button],[role=menuitem],[role=option],[role=radio],[role=checkbox]'), field: a, up: innerHeight < tall[1] - 120 };
    if (!quiet.has(a) || !inside(a)) return; quiet.delete(a); a.removeAttribute('inputmode');
    const mine = tap; if (!near(a)) addEventListener('click', () => { a.blur(); tap = mine; a.focus(); }, { once: true }); }, true); // it has the cursor already, and only a new focus brings the keyboard

  addEventListener('focusin', (e) => { const t = e.target; if (!typing(t)) return;
    if (meant(t)) { if (quiet.delete(t)) t.removeAttribute('inputmode'); } else { known.add(t); if (!t.hasAttribute('inputmode')) { quiet.add(t); t.setAttribute('inputmode', 'none'); } } tap = null; }, true);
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
  // Phone keyboards lack the keys a terminal needs. The app shows a row of them while one has the cursor.
  const terminal = (e) => e instanceof HTMLElement && e.tagName === 'TEXTAREA' && !!e.closest('.xterm'), say = (on) => { if (typeof port === 'object' && port) port.postMessage(JSON.stringify({ t: 'terminal', on })); };
  addEventListener('focusin', (e) => { if (terminal(e.target)) say(true); }, true); addEventListener('focusout', (e) => { if (terminal(e.target)) say(false); }, true);
  // The back gesture first closes what lies on top, as in any Android app. What ignores Escape once does not hold up the next one.
  const tried = new WeakSet();
  Object.defineProperty(window, '__cdaBack', { value: () => {
    const l = [...document.querySelectorAll('[role=dialog],[role=alertdialog],[role=menu],[role=listbox],#frame-peek-popover')].filter((e) => !e.closest('[inert]') && !tried.has(e) && e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && e.getBoundingClientRect().width > 1);
    const top = l.at(-1); if (!top) return false; tried.add(top); setTimeout(() => { if (!top.isConnected || top.closest('[inert]') || !top.checkVisibility()) tried.delete(top); }, 600);
    const at = top.contains(document.activeElement) ? document.activeElement : top;
    for (const t of ['keydown', 'keyup']) at.dispatchEvent(new KeyboardEvent(t, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true, composed: true }));
    return true; } });
})();
