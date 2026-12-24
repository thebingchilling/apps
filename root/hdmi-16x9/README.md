# HDMI 16:9

Vector (LSPosed) module. When an HDMI, USB-C or wireless display is connected, the
phone's screen is cut to 16:9, so the mirrored picture fills the TV; when it's
disconnected, the screen goes back to normal. Only the shape changes: the
screen keeps its own width, resolution and density, so everything stays the
same size. It's the same as running `wm size` yourself, then `wm size reset`,
done for you. On Samsung it does what Smart View's "Full screen on connected
device" does instead, so apps don't leave a black bar for the camera cutout.

While a display is plugged in it also does what Smart View does for a mirrored
screen (see [While connected](#while-connected)): the power button and the
screen timeout show a black screen on the phone instead of locking it, so the
TV keeps playing, and notifications never show or ring on the TV.

A wireless display (Miracast, which Smart View uses) counts as HDMI: Android
itself is told it's a plugged-in display, so everything here, and Android's own
desktop mode where the phone has it for HDMI, treats it the same (see
[Wireless](#wireless)).

Built for general Android 12+ (API 31+): it uses standard Android code, with
Samsung's own calls as an extra, looked up at runtime and skipped when they
aren't there.

## Install

1. Install `hdmi-16x9.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System Framework** and **System UI**.
3. Soft reboot.

## When 16:9 is on

- **On:** only when you connect an HDMI, USB-C or wireless display and it's confirmed
  connected (it reports a real resolution). Nothing else switches 16:9 on.
- **Off:** when the display is unplugged: once Android has removed it and it
  hasn't come back within 1.5 seconds. Nothing else switches 16:9 off; in
  particular, popup view, split screen and similar modes briefly change what
  the TV's display reports, and that's ignored, so the screen doesn't flash
  between sizes.
- **Starting up never switches it on.** A display that's already connected when
  the phone (or System UI) starts, or that shows up in the first minute after,
  is left alone: unplug and plug it in again. Restarting always turns 16:9 off.

## While connected

Learned from Smart View and Samsung's own system code; nothing of theirs is
copied.

- **Black screen.** Pressing power, the screen timing out, and other
  screen-offs that would lock the phone (Samsung's own included) cover the
  phone's screen in plain black instead, showing nothing, at minimum
  brightness, while the TV keeps showing everything. It's tagged with Samsung's
  "internal presentation only" flag, the one Smart View uses, so it stays off
  the TV. Double-tap it or press power to bring the phone back; any other touch
  is ignored, and the double tap itself goes nowhere. The volume buttons only
  change the volume. It needs that Samsung flag and Android 13 or later:
  elsewhere everything locks as usual. The accessibility "Lock screen" action
  still locks.
- **Short screen timeout.** While the black screen can stand in for locking
  (connected, unlocked, no call), the screen timeout is at most 10 seconds, so
  the phone goes black soon after you stop touching it. Your own timeout
  setting is never changed (up to 3.9 it was; a value left over is put back
  once).
- **Never locks while connected.** The screen-off that would lock the phone is
  held back and the black screen shows instead. Locks that are about security
  or hardware still work, and the black screen then goes away: lockdown mode,
  Find My Mobile and other device admins (screen-off apps that lock as a device
  admin included), closing a cover or a foldable, the TV going into standby
  (HDMI-CEC), and the system's own screen-offs.
- **Calls come through.** A ringing or active call, phone or internet calls
  (anything that puts the phone in call mode), removes the black screen. It
  doesn't jump back when the call ends, so it never covers what you're doing;
  the screen timeout brings it back once the call is over and the phone is
  left alone. A power press while it rings or during a call
  does what it always does (silence, or end the call). An alarm or timer
  ringing, or anything playing a ringtone, removes it the same way. Seen from
  the call state and what's playing, so it works for any app.
- **Power button kept for the rest.** Long press (power menu) and the multiple
  presses (camera, Emergency SOS) are untouched; only a single press, which
  would lock the phone, changes.
- **Unplugging locks.** If the display is unplugged while the black screen is
  up, the phone's screen turns off and it locks as usual, so it's never left
  unlocked.
- **Notifications stay off the TV.** It turns off Smart View's own "show
  notifications on the connected device" setting
  (`smart_view_show_notification_on`), which makes Samsung's System UI keep the
  status bar, the notification shade, pop-up notifications and edge lighting off
  the TV. Your own value is saved first and put back when you unplug, at
  shutdown, and at the next start if no display is connected.
- **Notifications never ring.** Notification sounds and vibration are off while
  a display is connected. Calls (call notifications and ringtones) and alarms
  are left alone; so is media.
- **When it doesn't apply.** Locked phone, an active call, or no display
  connected: the power button and timeout behave as normal.
- Toasts (short messages like "Copied") aren't notifications and can still
  show on the TV.

## Wireless

- **Connecting and disconnecting stay the same.** You start and stop casting
  where you always did, and the module doesn't touch that code. Android asks
  before using a newly plugged-in display; that step is skipped for a wireless
  one, since you already picked it.
- **Mirror or desktop follows HDMI.** A wireless display opens the way a
  plugged-in one is set to. If HDMI is set to open a desktop, so does wireless.
- **Losing the connection counts as unplugging**, once the display hasn't come
  back within 1.5 seconds: the size is restored, and the phone locks if the
  black screen was up.
- **Desktop doesn't stick.** Android saves mirror or desktop for each display;
  for wireless ones the module keeps that from being saved. Android may still
  remember window layouts and how screens are arranged, as it does for HDMI.
- If Android's code for any of this isn't found, wireless displays stay
  wireless: 16:9 and the black screen still work, desktop doesn't.

## Desktop (DeX)

- 16:9 is only for mirroring. While the TV shows a desktop of its own, the
  phone keeps its normal shape; switching between mirroring and desktop while
  connected switches 16:9 with it, within a few seconds.
- The power button and the timeout only turn the phone's own screen black. The
  desktop stays on, and an idle desktop doesn't black out a phone in use.
- Where Android says the TV could show a desktop, 16:9 waits 1.5 seconds after
  connecting to see whether one opens.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a shutdown receiver | SystemUI process | Notices displays being connected and the phone shutting down; SystemUI is always running, so nothing extra stays running |
| Forced screen size of the built-in screen: the largest 16:9 that fits it (1080x2340 becomes 1080x1920) | Window manager (`setForcedDisplaySize`, what `wm size` uses) | Only while a plugged-in display is connected. Density is never changed |
| On Samsung, instead: the same size through `SemWindowManager.setForcedDisplaySizeDensity` (in its cutout mode when the phone has a cutout, at your own density), plus `DisplayManager.semFitToActiveDisplay(true)`; undone with `semFitToActiveDisplay(false)` and `clearForcedDisplaySizeDensity` (or your size from before) | Samsung window and display managers | This is what Smart View's "Full screen on connected device" does. With plain `wm size`, Android still reports the cutout inside the 16:9 picture, and apps that avoid it (Titanium, for example) leave a black bar on that side in landscape. If a Samsung call fails, it falls back to `wm size` |
| A black window (Samsung type 2407, "internal presentation only", keeps the screen on at minimum brightness) | SystemUI process | The black screen; only while it's shown |
| Global setting `smart_view_show_notification_on` set to 0, your value kept in `app_root_hdmi169_notify` | Settings | Keeps notifications off the TV while connected |
| Global setting `app_root_hdmi169_armed` | Settings | Tells system_server when the black screen may replace locking (connected, unlocked, no call). It holds the boot count and the time it was written, so a value left from an earlier start (a soft reboot included) is ignored, and it's ignored unless system_server itself sees a plugged-in display |
| Global setting `app_root_hdmi169_restore` | Settings | The size before 16:9, saved before switching and deleted after restoring, so a crash or reboot can't lose it |

Hooks:

| Hook | Process | Why |
| --- | --- | --- |
| `Instrumentation.callApplicationOnCreate` | SystemUI | Starts the module once SystemUI has a context; removed straight after |
| `DisplayWindowSettings.setForcedSize`: while 16:9 is on, only the size from before is saved | system_server | So 16:9 is never saved and no restart can bring it back (see Never sticks) |
| `PowerManagerService.dozePowerGroupLocked` | system_server | Where a power press, the screen timeout, and other screen-offs start turning the screen off. Every reason is held back except device admin, lid or cover, fold, HDMI-CEC standby and the system's own (force suspend, quiescent, display groups), so Samsung's own reasons count too. While armed, that's held back and System UI is asked for the black screen; if that doesn't come up, or System UI doesn't answer at all (not listening, or restarting), the screen goes off after all. Its own fallbacks skip the doze step so they're never held back. Android 12 doesn't have this method, so there everything locks as usual. The status setting notes every screen-off reason let through while connected. A phone set to skip the doze step goes another way and locks as usual. A TV showing a desktop has a power group of its own; while armed it's just kept on |
| `PowerManagerService.getScreenOffTimeoutLocked` | system_server | While armed, a timeout over 10 seconds counts as 10, so the black screen comes on quickly. Only hooked when the hook above is in place, so it can't lock the phone early |
| `WifiDisplayAdapter.WifiDisplayDevice.getDisplayDeviceInfoLocked` | system_server | Reports a wireless display as a plugged-in one, with the flag that lets Android switch it between mirroring and desktop (Android 16 and later, when it does that for HDMI) |
| `ExternalDisplayPolicy.handleExternalDisplayConnectedLocked` | system_server | Skipped for wireless displays only, so connecting gets no extra confirm step. Not there before Android 15 |
| `DisplayWindowSettingsProvider.getOverrideSettings` and `updateOverrideSettings` | system_server | For wireless displays only: files their settings the way Android files a virtual display's, which it never saves. Only where the flag above exists |
| `disableNotificationEffects` (`NotificationAttentionHelper`, or `NotificationManagerService` on Android 12 and 13) | system_server | Mutes notifications while connected, except calls and alarms |

That's nine hooks, one of them removed straight after start. The
system_server side starts itself the first time one of its hooks runs (its own
display listener and the armed setting), so it needs no start hook; calls and
alarms are seen from System UI without one.

Everything else uses SystemUI's own permissions (screen size, settings, the
black window, call state), so the module holds no permissions and runs no
command.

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
connected, it leaves yours alone, unless yours is 16:9 too. Virtual displays
don't count as connected.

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

## Checking what it did

The module keeps its last 15 events (armed, power press held back, black
screen on, why it was refused) in a setting, readable without a log viewer:

```bash
adb shell settings get global app_root_hdmi169_status
```

or `su -c settings get global app_root_hdmi169_status` in a root terminal on
the phone.

## Limits

- Wireless means Miracast. Google Cast (Chromecast) doesn't create a wireless
  display in Android, so it isn't covered.
- Android can switch plugged-in displays off when the phone is critically hot;
  that now goes for wireless ones too.
- The black screen needs a Samsung phone; on others the phone locks as usual.
- A screensaver set to start while charging starts instead of the black screen.
- If the module is switched off, or the phone dies, while connected, Smart
  View's "show notifications" setting stays off until the module runs again or
  you switch it back on in Smart View's settings.

## Tested on

- Samsung, One UI 8.5 (Android 16), wired HDMI: 16:9 with Smart View's fit mode, and
  the power button showing the black screen instead of locking (3.5).
- Wireless, and desktop on the TV (4.0): not tested on a phone yet.
