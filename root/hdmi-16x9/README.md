# HDMI 16:9

Vector (LSPosed) module. When an HDMI or USB-C display is connected, the
phone's screen is cut to 16:9, so the mirrored picture fills the TV; when it's
disconnected, the screen goes back to normal. Only the shape changes: the
screen keeps its own width, resolution and density, so everything stays the
same size. It's the same as running `wm size` yourself, then `wm size reset`,
done for you.

**On Samsung, Smart View does the work instead.** Plugging in posts a "TV
connected" notification that opens Smart View's settings; tap **Phone aspect
ratio** there and pick **Full screen on connected device** (or back). Smart
View's own mode handles the camera cutout, so apps don't leave a black bar for
it, which plain `wm size` can't do. Unplugging switches Smart View's mode back
off, since Smart View itself only does that when a wireless session ends. Smart
View's floating controller doesn't appear: it only runs for wireless sessions.

Built for general Android 12+ (API 31+): it uses standard Android code, with
Samsung's own calls as an extra, looked up at runtime and skipped when they
aren't there.

## Install

1. Install `hdmi-16x9.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System Framework** and **System UI**.
3. Soft reboot.

## When 16:9 is on (phones without Smart View)

- **On:** only when you plug in an HDMI or USB-C display and it's confirmed
  connected (it reports a real resolution). Nothing else switches 16:9 on.
- **Off:** the moment the display is unplugged.
- **Settling:** both wait until the display has stayed plugged in, or
  unplugged, for 1.5 seconds. A display that drops out and comes straight back
  (it can while the phone reshapes, in popup view for example) changes nothing,
  so the screen doesn't flash between sizes.
- **Starting up never switches it on.** A display that's already connected when
  the phone (or System UI) starts, or that shows up in the first minute after,
  is left alone: unplug and plug it in again. Restarting always turns 16:9 off.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a shutdown receiver | SystemUI process | Notices displays being connected and the phone shutting down; SystemUI is always running, so nothing extra stays running |
| On Samsung: a "TV connected" notification (System UI, channel "HDMI 16:9") while the display is plugged in, opening Smart View's settings | SystemUI process | Smart View's aspect ratio page isn't exported, so its settings page is as close as an app can link |
| On Samsung, on unplug or shutdown, only if Smart View's mode is on: `DisplayManager.semFitToActiveDisplay(false)` and `SemWindowManager.clearForcedDisplaySizeDensity()`; also at start if it's on with no display connected | Samsung display and window managers | Exactly what Smart View does when its session ends. A cable unplug isn't a Smart View session, so without this the phone would stay 16:9 |
| Phones without Smart View: forced screen size of the built-in screen: the largest 16:9 that fits it (1080x2340 becomes 1080x1920) | Window manager (`setForcedDisplaySize`, what `wm size` uses) | Only while a plugged-in display is connected. Density is never changed |
| Global setting `app_root_hdmi169_restore` | Settings | The size before 16:9, saved before switching and deleted after restoring, so a crash or reboot can't lose it |

Hooks:

| Hook | Process | Why |
| --- | --- | --- |
| `Instrumentation.callApplicationOnCreate` | SystemUI | Starts the module once SystemUI has a context; removed straight after |
| `DisplayWindowSettings.setForcedSize`: while 16:9 is on, only the size from before is saved | system_server | So 16:9 is never saved and no restart can bring it back (see Never sticks) |

Everything else uses SystemUI's own permission to set the screen size, so the
module holds no permissions and runs no command.

## Size

The 16:9 size keeps the screen's short side (its width in portrait) and cuts
the long side; on a screen that's already wider than 16:9 (some tablets) it
cuts the short side instead, so it never draws past the panel. It starts from
the size the screen has at the time, so a lower resolution chosen in the
phone's own display settings (Samsung's FHD+, for example) stays.

A display that doesn't report a resolution doesn't count as connected, so
nothing changes. A TV that isn't 16:9 (an old 4:3 projector, say) still gets a
16:9 picture, with bars.

## Restoring

It restores exactly the size the screen had before. If you change the size
yourself while connected, it leaves yours alone. Wireless casting and
virtual displays don't count as connected.

## Never sticks

16:9 is only ever on while a plugged-in display is connected. It never
survives a restart:

- **Not saved.** Android normally saves a forced size
  (`/data/system/display_settings.xml` and a setting) and puts it back as
  the phone starts, before any module loads; after a full restart temp root
  isn't back at all. While 16:9 is on, the module's system_server hook lets
  through only the size from before (so restoring it is saved as normal), so
  the saved value stays the one from before, and any restart
  (a crash, a forced restart, a soft restart) comes back without 16:9. The
  module writes nothing to that file itself.
- **Undone at shutdown.** When Android announces a shutdown or restart, the
  module switches 16:9 off.
- **Undone at start.** If 16:9 is still on when the module loads, it's
  switched off at once, and starting up never switches it on.

A side effect: a size you change yourself while 16:9 is on isn't saved either,
so it's lost at the next restart.

If the save hook can't load (the phone's Android changed that method), the
module logs it and the last two still apply; only a crash or forced restart
while 16:9 is on could then leave it saved. Then `adb shell wm size reset`
fixes it, no root needed.

## Limits

- Samsung DeX, or a phone set to open its own desktop on HDMI, replaces
  mirroring; the module only helps with mirroring.

## Tested on

Not yet tested on a device.
