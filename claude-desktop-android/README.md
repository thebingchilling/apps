# Claude Desktop on Android (unofficial)

Runs the real Claude Desktop, with its code unmodified, on an Android phone. Not made or supported by Anthropic.
None of Anthropic's code is in this repository or the APK: the phone downloads it from Anthropic.

## How it works
| Folder | What it is |
|---|---|
| `runtime/` | Stand-in for Electron on plain Node. `boot.js` starts Claude's main process, `electron.js` is the API, `page.js` runs in each page, `bare.js` hides scrollbars, `touch.js` covers the phone's keyboard, back gesture and terminal swipes, `cache.js` keeps compiled code for faster starts |
| `app/` | Android app. `WindowHost.kt` draws each Electron window as a WebView, `Engine.kt` runs it and keeps its windows when the screen closes, `Linux.kt` enters the Ubuntu environment through proot |
| `device/` | Scripts that run on the phone: `setup.sh` installs and updates, `start.sh` starts and rolls back |
| `test/` | Tests that run on a computer, with Chromium drawing the windows |

## Updates
Once a day the app asks Anthropic's signed apt repository for a newer version. `apt` checks the signature and
checksum. The new version is used at the next start. If it fails to start, the last working one comes back.
If Claude starts using an Electron feature the stand-in lacks, its name is written to `/opt/claude/missing.txt`.

## Closing and reopening
Reopening within four hours continues where you were, as long as Android has kept the app in memory. Otherwise Claude starts again,
still signed in, on the page that was open. A notification shows only while Claude Code works in the background,
because Android requires one for that. Each full start shows a start screen
with a Settings button until the page can be used.

## Storage and memory
Setup leaves out what a phone does not use: the bundled pages only business setups open, V8 caches made for Electron, files
stored twice, Node's headers, manuals and apt's package lists. Older setups are trimmed once at the next start. The previous
version is deleted once the new one has started properly. With no Claude Code work running, Claude stops completely
and frees its memory after 30 minutes unused if memory is getting short, and after four hours in any case. Opening the app starts it again on the same page.

## Phone options
Updates of Claude (about 180 MB) are fetched on Wi-Fi only, at most daily, and used at the next start.
Settings on the start screen, or a long press on the app icon, has shared folders, restarting Claude, checking for updates and copying the log. New shared
folders need a restart of Claude. Files Claude makes on the page are saved to the phone's Downloads.

## On a phone
- Claude is told there is only touch and a phone keyboard, even if the phone also reports a mouse or pen.
- The keyboard opens when the message box is tapped, not whenever a chat opens.
- Enter on the phone's keyboard starts a new line and the arrow sends. On an attached keyboard Enter sends, as on a computer.
- Claude keeps its own look and sizes; only scrollbars are hidden. The phone's text size is followed up to 130%. Claude's own zoom setting comes on top.
- Swiping scrolls the terminal. Phone keyboards have no Ctrl, Esc or Tab, so stopping a command there needs a keyboard app that does.
- The back gesture closes the top menu or dialog first, then goes back a page.

## Limits
- Sideload only. It targets Android API 28, because later targets may not run downloaded programs.
- Cowork, computer use, tray, global shortcuts and Chrome extensions are not supported.
- Claude's page scripts share a JavaScript world with the page. Electron isolates them, WebView cannot.
- Request filters Claude sets for its main session are not applied to claude.ai's own page loads. In its approval and
  sign-in windows they can refuse a request, but not change what comes back.
- Downloads made inside embedded frames, such as published artifacts, are not saved yet.
- Ubuntu packages (git, curl) are installed once and not updated automatically.

## Build
Every push to `main` that changes this folder runs the [workflow](../.github/workflows/claude-desktop-android.yml), which publishes
a GitHub Release, `claude-desktop-android-0.1-<build>`, with the APK. Install the newest one over the last. Two things must stay
as they are, or phones refuse the update: this app's own key (`app/debug.keystore`), and the workflow's file name, whose run
count is the version code. To build by hand:
```bash
tools/fetch-proot.sh && tools/fetch-icon.sh && gradle :app:assembleDebug
```
The app icon is Anthropic's. It is not in this repository: `fetch-icon.sh` takes it from their package while building.
proot is GPL-2.0 and comes from Termux: https://github.com/termux/proot
