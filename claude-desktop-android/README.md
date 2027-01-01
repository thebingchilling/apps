# Claude Desktop on Android (unofficial)

Runs the real Claude Desktop, with its code unmodified, on an Android phone. Not made or supported by Anthropic.
None of Anthropic's code is in this repository or the APK: the phone downloads it from Anthropic.

## How it works
| Folder | What it is |
|---|---|
| `runtime/` | Stand-in for Electron on plain Node. `boot.js` starts Claude's main process, `electron.js` is the API, `page.js` runs in each page, `frame.js` in pages embedded in it, `bare.js` hides scrollbars, `touch.js` covers the phone's keyboard, back gesture and terminal swipes, `cache.js` keeps compiled code for faster starts, `prime.js` prepares it for a new version before its first start, `trial.js` tries each Claude Code without proot before it is used that way |
| `app/` | Android app. `WindowHost.kt` draws each Electron window as a WebView, `Engine.kt` runs it and keeps its windows when the screen closes, `Linux.kt` enters the Ubuntu environment through proot and starts Claude there with nothing in between, `Versions.kt` picks the version to start and goes back from one that fails, `Input.kt` reports taps and keys to Claude, `Handover.kt` exchanges files and the clipboard with other apps, `Updates.kt` fetches new versions of Claude and of this app |
| `native/` | Direct mode: `direct.c` is loaded into each program and translates its paths, `run.c` starts Claude Code's commands outside of it |
| `device/` | Scripts that run on the phone: `setup.sh` installs and updates |
| `test/` | Tests that run on a computer, with Chromium drawing the windows |

## Direct mode
Off until turned on at the start screen. proot stops every program at each file it touches; direct mode does without it. Claude runs on a
glibc made for Android (`Direct.kt` lays it out) and `native/direct.c` turns `/usr/...` into the app's own folder inside each program. No root,
and nothing outside the app is needed. Two kinds of program still go through proot, one at a time: static ones and Go, and `apt` and `dpkg`.

Claude Code makes its system calls itself instead of asking glibc, so `direct.c` has the kernel hand it those that carry a path. What Claude Code
starts must not inherit that, so `native/run.c` starts it from outside. A Claude Code version runs this way only after `runtime/trial.js` has tried it on
this phone: about 20 seconds after its first use, in the background, offline and with empty settings, it writes, reads and runs a command.
Until it passes it runs in proot, as it does after two failed tries or a crash. An update of this app tries again. The log says whether direct mode is on, and its `[trial]` lines how Claude Code starts.

If Claude ends before it has worked, or does not get going three times in a row, direct mode turns itself off and Claude starts the usual way.
Hard links are answered with "other file system", so programs copy instead. A program with a fixed library path (absolute RPATH) may not find its libraries.
`test/direct.sh`, `test/claude.js` and `test/handover.py` check it; `test/cage.c` imitates Android's limits for them on a computer.

## Updates
Nothing updates by itself. Check for updates on the start screen (up to 180 MB) asks Anthropic's signed apt repository for a newer Claude,
and this repository's releases for a newer app, then installs what it finds and restarts Claude. If Claude is working, it asks before restarting.
`apt` checks the signature and checksum of Claude, and the app checks the published checksum of its own update. If a new Claude fails to start,
the last working one comes back. Android asks you to confirm an update of the app itself, except on a rooted phone.
If Claude starts using an Electron feature the stand-in lacks, its name is written to `/opt/claude/missing.txt`.

## Closing and reopening
Reopening within twelve hours continues where you were, as long as Android has kept the app in memory. Otherwise Claude starts again,
still signed in, on the page that was open. A notification shows only while Claude Code works in the background
or Remote Control is on, because Android requires one for that. Each full start shows the start screen
until the page starts to appear.

claude.ai starts loading together with Claude instead of after it, in the state of the last start. The page's messages wait until Claude asks for
that same page. If anything differs, as after an update, it is thrown away and loaded the usual way. The log says which happened.

Off screen, Claude is told the computer is idle and its window is not in use, so it slows its own timers and pauses its polling.

## Storage and memory
Setup leaves out what a phone does not use: the bundled pages only business setups open, V8 caches made for Electron, files
stored twice, Node's headers, manuals and apt's package lists. Older setups are trimmed once at the next start. The previous
version is deleted once the new one has started properly. With no Claude Code work running, Claude stops completely
and frees its memory after 30 minutes unused if memory is getting short, and after twelve hours in any case. Opening the app starts it again on the same page.

## Phone files from cloud sessions
1. On the start screen, tap Shared folder and choose folders, or All phone storage. Claude sees them under `/root/Phone`.
2. In Claude, open Settings, Claude Code, Remote Control, add the folder, and turn on "Let cloud sessions use this computer".
3. Allow the app to ignore battery optimisation when Android asks.

A cloud session can then read, change and run things in that folder. Commands it runs can also reach the rest of what is shared, so share
only what you want it to touch. While Remote Control is on, Claude stays running. Should the app not notice that it is on, turn
on Always on. Android keeps other apps' private folders closed.

## Start screen
It has four things: Check for updates, Always on (keeps Claude running in the background), Shared folder and Direct mode. Touching any of them keeps the
screen open until you tap "Tap here to open it". To reach it while Claude is open, long press the app icon and choose Settings.
Claude restarts to use a newly shared folder. If something goes wrong, hold the icon on the start screen to copy the log.

## Files, links and other apps
- Links in chats open in the phone's browser, mail or phone app. Claude opens them only right after a real tap, which the app reports to it.
- Attaching offers the camera (once Claude may use it) and the phone's files. Where Claude Code asks for a file, From phone does the same.
- Downloads go to the phone's Downloads. What Claude Code saves in `/root/Downloads` appears in `Download/Claude` once the app may use storage.
- Files Claude opens or points at can be opened in another app, shared, or saved to Downloads.
- Text, formatted text and pictures can be copied and pasted both ways. Pages can be printed or saved as PDF, and videos can fill the screen.

## On a phone
- Claude is told there is only touch and a phone keyboard, even if the phone also reports a mouse or pen.
- The keyboard opens when the message box or the frame around it is tapped, or a choice that brings up a text field. It does not open whenever a chat does.
- A question from Claude closed without an answer counts as no.
- Enter on the phone's keyboard starts a new line and the arrow sends. On an attached keyboard Enter sends, as on a computer.
- Claude keeps its own look and sizes; only scrollbars are hidden. The phone's text size is followed up to 130%. Claude's own zoom setting comes on top.
- Swiping scrolls the terminal. Phone keyboards have no Ctrl, Esc or Tab, so a row with Esc, Tab, Ctrl+C, Ctrl+D, Ctrl+Z and arrows shows while it is in use.
- Claude's keyboard shortcuts work on an attached keyboard.
- The back gesture closes the top menu or dialog first, then goes back a page.

## Limits
- Sideload only. It targets Android API 28, because later targets may not run downloaded programs.
- Cowork, computer use, tray, global shortcuts and Chrome extensions are not supported.
- Claude's page scripts share a JavaScript world with the page. Electron isolates them, WebView cannot.
- Request filters Claude sets for its main session are not applied to claude.ai's own page loads. In its approval and
  sign-in windows they can refuse a request, but not change what comes back.
- After the phone restarts, or if Android ends the app, open it once to be reachable by Remote Control again.
- Ubuntu packages (git, curl) are installed once and not updated automatically.

## Build
Every push to `main` that changes this folder runs the [workflow](../.github/workflows/claude-desktop-android.yml), which publishes
a GitHub Release, `claude-desktop-android-0.1-<build>`, with the APK. Install the newest one over the last. Three things must stay
as they are, or phones refuse the update: `app/debug.keystore`, `app/signing-lineage.bin`, and the workflow's file name, whose run
count is the version code.

`app/debug.keystore` is public, so it proves nothing about who built an APK. The secret `CLAUDE_DESKTOP_ANDROID_KEY` holds a private key
(a PKCS12 file in base64) and the lineage file lets phones move from the public key to it without reinstalling. Without the secret, builds
are signed with the public key only. Once a build with the private key is installed, never remove or lose it. To build by hand:
```bash
tools/fetch-proot.sh && tools/build-direct.sh && tools/fetch-icon.sh && gradle :app:assembleDebug
```
The app icon is Anthropic's. It is not in this repository: `fetch-icon.sh` takes it from their package while building.
proot is GPL-2.0 and comes from Termux: https://github.com/termux/proot. So does glibc, LGPL-2.1: https://github.com/termux/glibc-packages
