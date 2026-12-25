# HDMI 16:9

Vector (LSPosed) module. When an HDMI, USB-C or wireless display is connected, the
phone's screen is cut to 16:9, so the mirrored picture fills the TV; when it's
disconnected, the screen goes back to normal. Only the shape changes: the
screen keeps its own width, resolution and density, so everything stays the
same size. It's the same as running `wm size` yourself, then `wm size reset`,
done for you. Apps also stop leaving a black bar for the camera, which is
outside the 16:9 picture.

While a display is connected (see [While connected](#while-connected)), the
power button and the screen timeout show a black screen on the phone instead of
locking it, so the TV keeps playing, and notifications never show or ring on
the TV. The TV only mirrors the phone; Android's own desktop never opens on it.

It also casts to a Miracast TV itself, with a menu opened from a Quick Settings
tile (see [Casting](#casting)), without the phone's own casting feature.

Built for general Android 12+ (API 31+): standard Android code only, nothing
made for one brand.

## Install

1. Install `hdmi-16x9.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System Framework** and **System UI**.
3. Soft reboot.

Updating from 4.0 or earlier: unplug the display first, so the old version
puts back everything it changed.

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

- **Black screen.** Pressing power, the screen timing out, and other
  screen-offs that would lock the phone cover the
  phone's screen in plain black instead, showing nothing, at minimum
  brightness, while the TV keeps showing everything. It carries the mark
  Android uses for rounded corners, which are drawn on the phone's own screen
  and never on a mirrored one, so it stays off the TV. Double-tap it or press
  power to bring the phone back; any other touch is ignored, and the double tap itself goes nowhere. The volume buttons only
  change the volume. It needs Android 13 or later: on
  Android 12 everything locks as usual. The accessibility "Lock screen" action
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
- **Notifications stay off the TV.** The status bar and the notification shade,
  pop-up notifications included, get the same mark as the black screen, so they
  stay on the phone. Android leaves marked windows out of the phone's own
  screenshots and screen recordings too. It's undone when you unplug.
- **Notifications never ring.** Notification sounds and vibration are off while
  a display is connected. Calls (call notifications and ringtones) and alarms
  are left alone; so is media.
- **When it doesn't apply.** Locked phone, an active call, or no display
  connected: the power button and timeout behave as normal.
- Toasts (short messages like "Copied") aren't notifications and can still
  show on the TV.

## The menu with a cable

The **Cast to TV** tile's menu works the same for an HDMI or USB-C display, and one the
phone's own casting connected:

- **One app** puts only that app on the TV, as [below](#casting). The phone goes back to
  its normal shape, and locks and notifies as normal.
- **Whole screen** goes back to the mirrored phone in 16:9.
- **Disconnect** makes the TV black and gives the phone its normal shape and sound back,
  with the cable still in. The display is then listed in the menu; tap it to bring the
  picture back. Unplugging does the same as always.

Nothing is remembered: after any disconnect, a short dropout included, the TV starts with the
whole screen again, and **One app** has to be picked again.

The TV's picture for one app is a window of System UI's on that display, at up to 1080p.
Android sends the chosen app's sound to the TV itself; the rest is moved to the
phone's speaker, about a tenth of a second late. The volume keys still set the TV's volume then, not
the speaker's. While the phone's screen is off and nothing plays, the module stops listening, so the
phone can sleep. With headphones on, or a display without sound, Android decides as usual.
Protected video stays black when it's cast as one app.

## Wireless

A wireless display (Miracast) connected in the phone's own way gets the same
16:9, black screen and quiet notifications. The module doesn't touch connecting
or disconnecting. Losing the connection counts as unplugging once the display
hasn't come back within 1.5 seconds.

## Casting

Add the **Cast to TV** tile to Quick Settings and tap it. The menu lists Miracast
displays nearby; tap one to connect. While casting, the same tile opens the menu
with **Disconnect**. Closing the menu doesn't stop the
cast. No root request: it runs inside Android's own processes.

- The TV gets the phone's screen at up to 1920x1080, 30 pictures a second, plus
  everything above: 16:9, the black screen and quiet notifications.
- **Sound** goes to the TV as 48 kHz stereo, uncompressed, which every Miracast TV has
  to accept, and the phone's own speaker is silent for it. That's what apps play:
  media and games. Ringtones, alarms and calls stay on the phone. When casting one app, only that
  app's sound goes to the TV, and everything else plays on the phone. After 10
  seconds of silence nothing is sent until something plays. If Android refuses, or
  copying the sound stops partway, the sound is back on the phone and the picture carries on.
- **One app.** While casting, **One app** lists the apps that are open. Pick one and
  it goes into Android's own floating window (picture-in-picture), the TV shows
  only that app, and the phone goes back to its normal shape and works as usual:
  no black screen, and nothing else on the phone reaches the TV. Moving the window
  doesn't move the picture. The app draws at the TV's size, and Android's window shows
  it scaled down, so the TV gets a sharp picture. Apps that don't offer a floating window get
  one too while they're cast, at their usual size; some pause in it. Tap the window
  to use the app full screen; it floats again when you leave it. If Android still
  refuses, the app is cast while it's open, and the TV goes black when you leave it. Turning the phone's
  screen off stops the app, so the picture stops too. **Whole screen** goes back.
- **Test display.** Behind the menu's three dots, so it isn't picked by accident: a display that exists only on
  this phone, for trying things without a TV. It answers like a TV, receives and
  checks the picture, and the menu plays what arrived, as a TV would show it (the phone
  plays the sound), with how many pictures came and what was lost or broken. It covers everything except finding a TV
  and joining it over Wi-Fi Direct, and what a particular TV is fussy about.
- Android only copies what may be shown elsewhere: protected video stays black.
- System UI may not open network connections, so system_server opens the ones for
  the TV and hands them over, which Android's rules allow. System UI gets no access
  to anything else on the network.
- The TV connection only listens on the address shared with that TV, and refuses
  anything connecting from the phone itself, so another app can't get at the
  picture. The test display's connection takes only the test display.
- It searches only while the menu is open, and the menu closes when you
  go Home, the screen turns off or the black screen comes on.
- Android isn't asked to remember the TV, so nothing of it stays in the phone's
  Wi-Fi Direct list. The TV may ask for permission each time.

## Battery and speed

- **With no TV connected** nothing runs: no timers, no polling, no app of its own
  in the background. What's left is a few listeners in processes that are always
  running, and hooks that check one value and move on.
- **Opening Quick Settings** doesn't start the module's app; only tapping the tile
  does, which is why the tile isn't lit while casting.
- **While casting**, the phone's own video chip does the encoding, and sound is only
  copied, never compressed. On Android 15
  and later the copy for the TV is drawn only as often as it's sent (30 times a
  second), not at the phone's full 90 or 120. Android 12 and 13 can't limit it, and
  Android 14's screen compositor can crash when asked to. On
  a still screen the last picture is repeated for about a second, then nothing is
  sent until something changes.
- **While casting one app**, the module checks its size and window four times a second.
- The test display costs as much as a real cast, so disconnect it when done.

## Mirroring only

Android 16 and later can open a desktop on a connected display. The module
answers "mirror only" for plugged-in and wireless displays when Android asks,
so that never happens. Switching the module off brings the choice back.

## What it changes

| Change | Where | Why |
| --- | --- | --- |
| Once at start: a display listener and a shutdown receiver | SystemUI process | Notices displays being connected and the phone shutting down; SystemUI is always running, so nothing extra stays running |
| While connected: listeners for calls, sounds, the lock screen and the screen going on or off | SystemUI process | Decide when the black screen may replace locking. Taken off again when the display goes |
| Forced screen size of the built-in screen: the largest 16:9 that fits it (1080x2340 becomes 1080x1920) | Window manager (`setForcedDisplaySize`, what `wm size` uses) | Only while a plugged-in display is connected. Density is never changed |
| A black window (type 2024, marked for the phone's own screen only, keeps the screen on at minimum brightness) | SystemUI process | The black screen; only while it's shown |
| The status bar and notification shade marked for the phone's own screen only (`setSkipScreenshot`, put on again each time Android gives them a new surface) | SystemUI process | Keeps notifications off the TV while connected |
| Global setting `app_root_hdmi169_armed` | Settings | Tells system_server when the black screen may replace locking (connected, unlocked, no call). It holds the boot count and the time it was written, so a value left from an earlier start (a soft reboot included) is ignored, and it's ignored unless system_server itself sees a plugged-in display |
| While casting: a virtual display that copies the screen, and a video encoder | system_server and SystemUI | The picture for the TV. Both go when casting ends or System UI stops |
| While casting: an audio policy that hands media and game sound to System UI, taken off again when casting ends | SystemUI process | The sound for the TV. Android removes it by itself if System UI stops |
| While casting one app: its size, its "supports picture-in-picture" mark and "enter it when left" | system_server, in memory only | A sharp picture, and a floating window for any app. Put back when casting it ends |
| While casting one app: a private virtual display with a copy of that app's picture, and the app put in picture-in-picture | system_server | Android's own way of sharing one app pauses while the app is in the floating window (Android 15 and later) |
| While the menu is open or casting: a Wi-Fi Direct search and connection, announcing the phone as a Miracast source | system_server | Finds the TV and joins it. Android forgets the announcement when Wi-Fi is switched off |
| While one app is on a plugged-in display, or it's disconnected in the menu: a black window on it, with the app's picture in it | SystemUI process | Android stops mirroring to a display that has a window. Mirroring comes back when it's removed, or System UI stops |
| In the same cases: an audio policy that hands every other app's media and game sound to System UI, which plays it on the phone's speaker | SystemUI process | Only the chosen app's sound is on the TV. Android removes it by itself if System UI stops |
| A Quick Settings tile, a service in the module's own app | The module's app | Opens the menu. It holds no permissions and does nothing else |
| Two receivers, one for the tile and one for System UI | SystemUI and system_server | Open the menu, and carry requests between the two. The first only obeys this module's app, the second only System UI |
| Global setting `app_root_hdmi169_restore` | Settings | The size before 16:9, saved before switching and deleted after restoring, so a crash or reboot can't lose it |

Hooks:

| Hook | Process | Why |
| --- | --- | --- |
| `Instrumentation.callApplicationOnCreate` | SystemUI | Starts the module once SystemUI has a context; removed straight after |
| `DisplayWindowSettings.setForcedSize`: while 16:9 is on, only the size from before is saved | system_server | So 16:9 is never saved and no restart can bring it back (see Never sticks) |
| `PowerManagerService.dozePowerGroupLocked` | system_server | Where a power press, the screen timeout, and other screen-offs start turning the screen off. Every reason is held back except device admin, lid or cover, fold, HDMI-CEC standby and the system's own (force suspend, quiescent, display groups), so a brand's own reasons count too. While armed, that's held back and System UI is asked for the black screen; if that doesn't come up, or System UI doesn't answer at all (not listening, or restarting), the screen goes off after all. Its own fallbacks skip the doze step so they're never held back. Android 12 doesn't have this method, so there everything locks as usual. The status setting notes every screen-off reason let through while connected. A phone set to skip the doze step goes another way and locks as usual. A display with a power group of its own is just kept on while armed |
| `PowerManagerService.getScreenOffTimeoutLocked` | system_server | While armed, a timeout over 10 seconds counts as 10, so the black screen comes on quickly. Only hooked when the hook above is in place, so it can't lock the phone early |
| `DisplayDevice.shouldOnlyMirror` | system_server | Answers yes for plugged-in and wireless displays, so Android never opens a desktop on them. Not there before Android 16 |
| `DisplayContent.calculateDisplayCutoutForRotation` | system_server | While the phone's screen is cut to 16:9 (by `wm size` too) and isn't 16:9 itself, reports no camera cutout. Android otherwise reports it inside the 16:9 picture, and apps that avoid it leave a black bar in landscape |
| `disableNotificationEffects` (`NotificationAttentionHelper`, or `NotificationManagerService` on Android 12 and 13) | system_server | Mutes notifications while connected, except calls and alarms |

That's seven hooks, one of them removed straight after start. The methods that
call the two display ones are recompiled without shortcuts
(`deoptimize`), or they could skip them. The
system_server side starts itself the first time one of its hooks runs (its own
display listener and the armed setting), so it needs no start hook; calls and
alarms are seen from System UI without one.

Everything the module does on its own thread in system_server, and on System
UI's main thread, goes through one place that catches and logs errors, so a
fault in it can't restart either. It runs in System UI's main process only, not
in its helpers (one takes screenshots on some phones).

Everything else uses SystemUI's own permissions (screen size, settings, the
black window, call state), so the module holds no permissions and runs no
command.

## Size

The 16:9 size keeps the screen's short side (its width in portrait) and cuts
the long side; on a screen that's already wider than 16:9 (some tablets) it
cuts the short side instead, so it never draws past the panel. It starts from
the size the screen has at the time, so a lower resolution chosen in the
phone's own display settings stays.

A display that doesn't report a resolution doesn't count as connected, so
nothing changes. A TV that isn't 16:9 (an old 4:3 projector, say) still gets a
16:9 picture, with bars.

## Restoring

It restores exactly the size the screen had before, never a 16:9 one: if the
screen was already 16:9 when you plugged in, it
goes back to the phone's own size. If you change the size yourself while
connected, it leaves yours alone, unless yours is 16:9 too. Virtual displays
don't count as connected, except the module's own while casting.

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
  switched off at once, and starting up never switches it on: a display found
  in the first minute has to be plugged in again, while casting always counts.
- **Checked after switching.** Right after 16:9 goes on, the module reads
  Android's saved size (`display_size_forced`). If 16:9 got saved anyway (the
  save hook not loading, say), it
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

- Miracast only, no Google Cast (Chromecast).
- A leftover Wi-Fi Direct connection to something else can get in the way of a new
  one; switching Wi-Fi off and on clears it.
- Pop-ups a brand draws in windows of its own, outside the status bar and the
  notification shade, still show on the TV.
- A brand's own desktop mode that doesn't ask Android first isn't blocked.
- A screensaver set to start while charging starts instead of the black screen.

## Tested on

- Samsung, One UI 8.5 (Android 16), wired HDMI: the power button showing the black
  screen instead of locking (3.5, with an older kind of black screen).
- 5.0 and later (new black screen, notifications kept off the TV, no camera bar,
  mirroring only, casting): not tested on a phone yet.
