# Quartz Bridge

A Vector module that gives [Quartz](https://github.com/thebingchilling/quartz) its root features. All
code that runs inside Android lives here; Quartz itself never uses root. Quartz shows its
**Root options** menu only while this module answers from inside Android.

**Version 0.1.0 only checks.** It hooks nothing and changes nothing. It reports whether the phone's
Android has the code the planned features need:

| Feature | Part | Where |
| --- | --- | --- |
| VPN over hotspot | choosing the VPN as the hotspot's network, turning off acceleration | tethering service |
| Mock location | location, satellite data, Wi-Fi scans | system process |
| Mock location | cell data | phone process |

## Install

1. Needs Android 12 or newer and Vector 2.1 or newer (libxposed API 101).
2. Install the APK, turn on Quartz Bridge in Vector and keep its recommended scope.
3. Restart the way your root tool needs for Vector modules to load. The module never restarts anything itself.
4. Open Quartz Bridge about a minute after Android has started. It says what was found, or why the
   module isn't active.

With temporary root, the module can only be active when Vector loads before Android's own services
start. If root arrives later, it stays off and does nothing.

## Safety

- No `su`, scripts, partition writes, system settings or property changes. Nothing outlives a reboot.
- Its code in Android's processes waits for the boot to finish, runs on its own threads and catches
  every error, so a failure there leaves the feature off.
- It looks classes and methods up without running them, and asks which code exists, never which brand.
- Only its own app can ping the code inside Android, and its provider answers only Quartz, by package
  name and signature. Quartz's signing key is public in its repository, so that isn't proof against
  forgery: Quartz needs a private key before the module takes commands.
- To undo it, turn it off in Vector and reboot.

## How it works

Quartz calls `status` on the `app.quartz.bridge.status` provider. The provider sends a
permission-protected ping to each process, and `Responder` answers from there, so an answer always
means the module is running now. Nothing is stored.

## Tested on

| | |
| --- | --- |
| Phones, any brand | none yet |
| Android 12 to 16 | the needed code is in each version's AOSP source; not run |
| Android 17 | not checked |

## Build

```bash
./gradlew testDebugUnitTest assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. It is signed with the debug key of the machine
that built it, so an APK from another machine needs the old one uninstalled first.
