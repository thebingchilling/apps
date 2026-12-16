# Font Overlay

Vector (LSPosed) module. Pick your own Latin, CJK and emoji fonts in its one
screen (Latin and CJK each as a standard font with an optional bold, or one
Flex font), and the apps you tick in Vector use them in place of the system's.
Anything your fonts don't have (other scripts, newer emoji, flags) still comes
from the system fonts behind them.

Built for general Android: it uses only the standard (AOSP) font code, with no
brand's classes. Brand font families (One UI's and others) are matched by the
font files they use, not by name.

## Install

1. Install `font-overlay.apk` from this repository's releases.
2. Enable it in Vector and tick the apps that should get your fonts: System UI,
   your launcher, Settings, and any others (or select all). Don't tick the root
   tool, KernelSU, NeoZygisk or Vector.
3. On Samsung, keep **Settings → Display → Font size and style → Font style** on
   the default: a downloaded Samsung font style overrides the system fonts.

## Use

Open **Font Overlay** and choose a file for each slot you want:

| Slot | What to pick |
| --- | --- |
| Latin | The standard font, or a Flex (variable) font. A Flex font has its own weight axis and covers every weight, bold included. |
| Latin Bold | Optional. Used for bold text with a standard (non-Flex) Latin font; without it, bold is drawn from the standard font. Not used with a Flex font. |
| CJK | The standard font, or a Flex font, `.ttf`, `.otf` or `.ttc` (first face). |
| CJK Bold | Optional, the same way as Latin Bold. |
| Emoji | Any font Android can draw: CBDT/CBLC, COLRv0, COLRv1 or plain outlines. Other formats (such as sbix) are tried, and kept if they draw. |

Each file is checked with Android's own font code before it's saved: it must
open, have the slot's characters, and actually draw. Fonts that only have SVG
colour glyphs draw nothing on Android and are refused, as are WOFF files.

A CJK font needs Chinese, Japanese or Korean characters (any one of them).

Saved fonts are copied into Vector's module storage, so you can delete the
files you picked. **Remove** puts a slot back to the system font. Replacing a
font saves it as a new file, so apps already running keep the old one safely
until they restart.

Changes reach each app the next time it starts. The module never restarts
anything: restart the apps, or restart the phone yourself.

## What it changes

Nothing outside the ticked apps' memory, except one small crash-guard file in
each ticked app's own data folder (`font-overlay-<process>`, see below): no
props, settings or partitions are touched, no root command runs, and nothing
keeps running. It holds no permissions.

There are no method hooks. When a ticked app starts, it has already received
the system font map, so the module rebuilds that map once in the app's memory:

- Every system family gets your CJK and then your emoji font in front of its
  own fallback chain, after the family's own first font (so digits keep coming
  from the text font, and Greek and Cyrillic don't switch to the CJK font).
  CJK goes before emoji, as on stock Android, so symbols like ★ and ♥ stay
  text. The emoji font is tagged as Android's emoji family (`und-Zsye`), so
  emoji asked for in colour (`❤️`, keycaps like `1️⃣`) come from it rather than
  the system emoji.
- Families whose first font is the same as `sans-serif`'s (same files, same
  width) get your Latin font in front as well. That covers `sans-serif`, all its
  weight aliases and any brand family built on the same font. Condensed, serif
  and monospace keep their own text font.
- `Typeface.setSystemFontMap` then sets `DEFAULT`, `DEFAULT_BOLD`, `SANS_SERIF`
  and the rest from the rebuilt map, as it does at every app start.

It uses Android's hidden `Typeface.getSystemFontMap`/`setSystemFontMap` and
`SystemFonts.buildSystemFallback`. Anything that fails is logged in Vector and
the app keeps its stock fonts; a saved font that can't be read is skipped on
its own, and the others still apply. Rebuilding the map reads the system font
list once per app start.

If a font ever makes apps crash (a malformed file that passed the check but
breaks Android's font engine on other characters), the crash guard stops it
going on: when an app's last three starts with your fonts each ended within a
minute, that app gets its stock fonts until you pick or remove a font. This
keeps System UI from crash-looping into Android's own crash recovery (which
resets settings and can end at a factory-reset prompt). Then open Font Overlay
and press **Remove** on the bad slot, or turn the module off in Vector.

The app has one screen, and ships the libxposed `service` library, whose
exported provider is how Vector hands the app its file storage (see rule 0 in
[`root/README.md`](../README.md)).

## Not covered

- Apps you don't tick, and `system_server` (the module never scopes it).
- WebView pages, and apps that bundle their own emoji (WhatsApp, Telegram and
  the like).
- Apps that set their own font for text: they get your emoji and CJK fonts as
  fallback only.
- Regional CJK forms: your one CJK font is used for Chinese, Japanese and
  Korean alike, where Android normally picks a regional font for each.

## Tested on

Not yet tested on a device. Built for Android 16 (API 36) only until other
versions are tested.
