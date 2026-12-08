# HDMI 16:9

Vector (LSPosed) module with a Quick Settings tile. When an HDMI or USB-C
display is connected, the phone's screen is switched to 16:9 at the TV's own
resolution, so the mirrored picture fills the TV and is sharp on it; when it's
disconnected, the screen goes back to normal. It's the same as running
`wm size` and `wm density` yourself, then `wm size reset` and `wm density reset`,
done for you.

Built for general Android 12+ (API 31+): it uses only standard Android code.

## Install

1. Install `hdmi-16x9.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System UI**.
3. Restart System UI (a soft reboot does it), then add the **HDMI 16:9** tile
   to Quick Settings.

Switching is automatic when you plug a display in. The tile shows whether
16:9 is on, and tapping it switches 16:9 on or off by hand, TV or not (with no
TV, the phone's own width is used). The manual choice lasts until a display is
plugged in or unplugged, or the phone restarts; then it's automatic again.

Starting up never switches 16:9 on. A display that's already connected when
the phone (or System UI) starts, or that shows up in the first minute after,
is left alone: unplug and replug it, or tap the tile. Restarting always turns
16:9 off.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a receiver for the tile | SystemUI process | Notices displays being connected and tile taps; SystemUI is always running, so nothing extra stays running |
| Forced screen size of the built-in screen: 16:9 at the TV's resolution | Window manager (`setForcedDisplaySize`, what `wm size` uses) | While an external display is connected, or switched on from the tile |
| Forced screen density, scaled with the size | Window manager (`setForcedDisplayDensityForUser`, what `wm density` uses) | Keeps everything the same size on screen (same layout in dp), whatever the TV's resolution |
| Global setting `app_root_hdmi169_override` (1 or 0) | Settings | A manual choice from the tile; deleted on plug, unplug or restart |
| Global setting `app_root_hdmi169_restore` | Settings | The size and density before 16:9, saved before switching and deleted after restoring, so a crash or reboot can't lose them |

The only hook is on `Instrumentation.callApplicationOnCreate`, to start once
SystemUI has a context; it's removed straight after. Everything else uses
SystemUI's own permission to set the screen size, so the module holds no
permissions and runs no command.

## TV resolution

The 16:9 size matches the resolution the phone sends the TV, but never draws
more pixels than the phone did before; above that, the TV upscales:

| Phone sends | Phone screen becomes (on a 1080 x 2340 phone) |
| --- | --- |
| 720p (1280x720) | 720x1280 |
| 1366x768 | 768x1365 |
| 1080p, 1440p or 4K | 1080x1920 |

The density is scaled by the same amount, so apps lay out exactly as they did
before; only the number of pixels changes. So a lower-resolution TV gets a
picture made for it rather than one shrunk down, and a 4K TV costs no extra
battery or heat. The phone decides what it sends; if that changes while
connected, the size follows.

It doesn't size things by how big the TV is. TVs often report their size
wrongly or not at all, and a bigger TV is usually watched from further away,
so what the phone shows already looks about the same size.

If the TV doesn't report a resolution, the phone's own width is kept. A TV that
isn't 16:9 (an old 4:3 projector, say) still gets a 16:9 picture, with bars.

## Restoring

It restores exactly the size and density the screen had before, including a
lower resolution chosen in the phone's own display settings (Samsung's FHD+,
for example). If you change the size or density yourself while connected, it
leaves yours alone. Wireless casting and
virtual displays don't count as connected.

## Recovery

The window manager saves a forced size and puts it back as the phone starts,
before any module loads; after a full restart temp root isn't back at all. So
the module undoes 16:9 when Android announces a shutdown or restart, before
anything is saved for the next boot.

A restart that skips that announcement (a crash, a hard restart from the power
button, or a soft restart that only restarts Android's system process) can
still leave 16:9 saved. Then the module undoes it as soon as it loads, a few
seconds into startup. If root doesn't come back, the screen stays 16:9 until
`adb shell wm size reset` and `adb shell wm density reset` (no root needed).

## Limits

- On Android 12 and 13 any app could send the tile's toggle broadcast
  (Android 14+ checks that it came from this module).
- Samsung DeX, or a phone set to open its own desktop on HDMI, replaces
  mirroring; the module only helps with mirroring.

## Tested on

Not yet tested on a device.
