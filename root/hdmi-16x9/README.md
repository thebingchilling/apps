# HDMI 16:9

Vector (LSPosed) module. When an HDMI or USB-C display is connected, the
phone's screen is cut to 16:9, so the mirrored picture fills the TV; when it's
disconnected, the screen goes back to normal. Only the shape changes: the
screen keeps its own width, resolution and density, so everything stays the
same size. It's the same as running `wm size` yourself, then `wm size reset`,
done for you. On Samsung it does what Smart View's "Full screen on connected
device" does instead, so apps don't leave a black bar for the camera cutout.

Built for general Android 12+ (API 31+): it uses standard Android code, with
Samsung's own calls as an extra, looked up at runtime and skipped when they
aren't there.

## Install

1. Install `hdmi-16x9.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System Framework** and **System UI**.
3. Soft reboot.

## When 16:9 is on

- **On:** only when you plug in an HDMI or USB-C display and it's confirmed
  connected (it reports a real resolution). Nothing else switches 16:9 on.
- **Off:** when the display is unplugged: once Android has removed it and it
  hasn't come back within 1.5 seconds. Nothing else switches 16:9 off; in
  particular, popup view, split screen and similar modes briefly change what
  the TV's display reports, and that's ignored, so the screen doesn't flash
  between sizes.
- **Starting up never switches it on.** A display that's already connected when
  the phone (or System UI) starts, or that shows up in the first minute after,
  is left alone: unplug and plug it in again. Restarting always turns 16:9 off.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a shutdown receiver | SystemUI process | Notices displays being connected and the phone shutting down; SystemUI is always running, so nothing extra stays running |
| Forced screen size of the built-in screen: the largest 16:9 that fits it (1080x2340 becomes 1080x1920) | Window manager (`setForcedDisplaySize`, what `wm size` uses) | Only while a plugged-in display is connected. Density is never changed |
| On Samsung, instead: the same size through `SemWindowManager.setForcedDisplaySizeDensity` (in its cutout mode when the phone has a cutout, at your own density), plus `DisplayManager.semFitToActiveDisplay(true)`; undone with `semFitToActiveDisplay(false)` and `clearForcedDisplaySizeDensity` (or your size from before) | Samsung window and display managers | This is what Smart View's "Full screen on connected device" does. With plain `wm size`, Android still reports the cutout inside the 16:9 picture, and apps that avoid it (Titanium, for example) leave a black bar on that side in landscape. If a Samsung call fails, it falls back to `wm size` |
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

It restores exactly the size the screen had before, never a 16:9 one: if the
screen was already 16:9 when you plugged in (Smart View's own mode, say), it
goes back to the phone's own size. If you change the size yourself while
connected, it leaves yours alone, unless yours is 16:9 too. Wireless casting
and virtual displays don't count as connected.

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
  switched off at once, and starting up never switches it on. Samsung's fit
  mode left on with no display connected is cleared too, at start and after
  every unplug.
- **Checked after switching.** Right after 16:9 goes on, the module reads
  Android's saved size (`display_size_forced`). If 16:9 got saved anyway (a
  Samsung call saving it by another route, or the save hook not loading), it
  switches straight back and stays off until you plug in again; Vector's log
  says `16:9 was saved`.
- **Unplugging can't be missed.** If Android never reports the TV's display
  as removed, any later display change that finds it gone counts as an unplug.

A side effect: a size you change yourself while 16:9 is on isn't saved either,
so it's lost at the next restart.

If the save hook can't load (the phone's Android changed that method), the
module logs it, and the check after switching turns 16:9 straight back off.
If something ever did leave 16:9 saved, `adb shell wm size reset`
fixes it, no root needed.

## Limits

- Samsung DeX, or a phone set to open its own desktop on HDMI, replaces
  mirroring; the module only helps with mirroring.

## Tested on

Not yet tested on a device.
