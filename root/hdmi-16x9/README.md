# HDMI 16:9

Vector (LSPosed) module with a Quick Settings tile. When an HDMI or USB-C
display is connected, the phone's screen is switched to 16:9 so the mirrored
picture fills the TV; when it's disconnected, the screen goes back to normal.
It's the same as running `wm size 1080x1920` (on a 1080x2340 phone) and
`wm size reset`, done for you.

Built for general Android 12+ (API 31+): it uses only standard Android code.

## Install

1. Install `hdmi-16x9.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System UI**.
3. Restart System UI (a soft reboot does it), then add the **HDMI 16:9** tile
   to Quick Settings.

The tile turns the automatic switch on or off; it's on by default.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a receiver for the tile | SystemUI process | Notices displays being connected and tile taps; SystemUI is always running, so nothing extra stays running |
| Forced screen size of the built-in screen: the short side kept, the long side cut to 16:9 | Window manager (`setForcedDisplaySize`, what `wm size` uses) | Only while an external display is connected and the tile is on |
| Global setting `app_root_hdmi169_enabled` (1 or 0) | Settings | Remembers the tile's state |
| Global setting `app_root_hdmi169_restore` | Settings | The size before 16:9, saved before switching and deleted after restoring, so a crash or reboot can't lose it |

The only hook is on `Instrumentation.callApplicationOnCreate`, to start once
SystemUI has a context; it's removed straight after. Everything else uses
SystemUI's own permission to set the screen size, so the module holds no
permissions and runs no command.

It restores exactly the size the screen had before, including a lower
resolution chosen in the phone's own display settings (Samsung's FHD+, for
example), and the 16:9 size is worked out from that size. If you change the
size yourself while connected, it leaves your size alone. Wireless casting and
virtual displays don't count as connected.

## Recovery

The window manager remembers a forced size across reboots. If the phone
reboots while connected, the module puts the size back once root (and so the
module) returns. If root doesn't come back, the screen stays 16:9 until
`adb shell wm size reset` (no root needed).

## Limits

- On Android 12 and 13 any app could send the tile's toggle broadcast
  (Android 14+ checks that it came from this module).
- Samsung DeX, or a phone set to open its own desktop on HDMI, replaces
  mirroring; the module only helps with mirroring.

## Tested on

Not yet tested on a device.
