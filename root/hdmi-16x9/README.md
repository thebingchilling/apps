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
2. Enable it in Vector. Its scope is fixed: **System Framework** and **System UI**.
3. Soft reboot, then add the **HDMI 16:9** tile
   to Quick Settings.

## When 16:9 is on

- **On:** only when you plug in an HDMI or USB-C display and it's confirmed
  connected (it reports a real resolution). Nothing else switches 16:9 on.
- **Off:** the moment the display is unplugged.
- **Tile:** shows whether 16:9 is on. Tapping it only switches 16:9 **off**,
  for when you want the normal screen while still connected; it stays off
  until you unplug and plug in again. Tapping it while 16:9 is off does
  nothing: the tile can never switch 16:9 on.
- **Starting up never switches it on.** A display that's already connected when
  the phone (or System UI) starts, or that shows up in the first minute after,
  is left alone: unplug and plug it in again. Restarting always turns 16:9 off.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a receiver for the tile | SystemUI process | Notices displays being connected and tile taps; SystemUI is always running, so nothing extra stays running |
| Forced screen size of the built-in screen: 16:9 at the TV's resolution | Window manager (`setForcedDisplaySize`, what `wm size` uses) | Only while a plugged-in display is connected |
| Forced screen density, scaled with the size | Window manager (`setForcedDisplayDensityForUser`, what `wm density` uses) | Keeps everything the same size on screen (same layout in dp), whatever the TV's resolution |
| Global setting `app_root_hdmi169_override` (0) | Settings | Switched off from the tile; deleted on plug, unplug or restart |
| Global setting `app_root_hdmi169_restore` | Settings | The size and density before 16:9, saved before switching and deleted after restoring, so a crash or reboot can't lose them |

Hooks:

| Hook | Process | Why |
| --- | --- | --- |
| `Instrumentation.callApplicationOnCreate` | SystemUI | Starts the module once SystemUI has a context; removed straight after |
| `DisplayWindowSettings.setForcedSize` and `setForcedDensity`: while 16:9 is on, only the values from before are saved | system_server | So 16:9 is never saved and no restart can bring it back (see Never sticks) |

Everything else uses SystemUI's own permission to set the screen size, so the
module holds no permissions and runs no command.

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

A display that doesn't report a resolution doesn't count as connected, so
nothing changes. A TV that isn't 16:9 (an old 4:3 projector, say) still gets a 16:9 picture, with bars.

## Restoring

It restores exactly the size and density the screen had before, including a
lower resolution chosen in the phone's own display settings (Samsung's FHD+,
for example). If you change the size or density yourself while connected, it
leaves yours alone. Wireless casting and
virtual displays don't count as connected.

## Never sticks

16:9 is only ever on while a plugged-in display is connected. It never
survives a restart:

- **Not saved.** Android normally saves a forced size and density
  (`/data/system/display_settings.xml` and two settings) and puts them back as
  the phone starts, before any module loads; after a full restart temp root
  isn't back at all. While 16:9 is on, the module's system_server hooks let
  through only the size and density from before (so restoring them is saved
  as normal), so the saved values stay the ones from before, and any restart
  (a crash, a forced restart, a soft restart) comes back without 16:9. The
  module writes nothing to that file itself.
- **Undone at shutdown.** When Android announces a shutdown or restart, the
  module switches 16:9 off.
- **Undone at start.** If 16:9 is still on when the module loads, it's
  switched off at once, and starting up never switches it on.

A side effect: a size or density you change yourself while 16:9 is on isn't
saved either, so it's lost at the next restart.

If the system_server hooks can't load (the phone's Android changed those
methods), the module logs it and the last two still apply; only a crash or
forced restart while 16:9 is on could then leave it saved. Then
`adb shell wm size reset` and `adb shell wm density reset` fix it, no root
needed.

## Limits

- On Android 12 and 13 any app could send the tile's broadcast and switch
  16:9 off (never on); Android 14+ checks that it came from this module.
- Samsung DeX, or a phone set to open its own desktop on HDMI, replaces
  mirroring; the module only helps with mirroring.

## Tested on

Not yet tested on a device.
