(() => {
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
})();
