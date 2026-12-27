# Quartz Bridge

A Vector module with two jobs and nothing to set:

1. While a VPN is on, the phone's hotspot goes through it. Any VPN app that carries all traffic works.
2. Locations mocked by any app no longer carry Android's mock mark.

It has no connection to [Quartz](https://github.com/thebingchilling/quartz) or any other app. **No
version has run on a phone yet.**

## Install

1. Needs Android 12 or newer and Vector 2.1 or newer (libxposed API 101).
2. Install the APK, turn on Quartz Bridge in Vector and keep its recommended scope.
3. Restart the way your root tool needs for Vector modules to load. The module never restarts anything itself.
4. Open Quartz Bridge about a minute after Android has started. It says whether each job is on.

With temporary root, the module only works when Vector loads before Android's own services start. If
root arrives later, it stays off and does nothing.

## The hooks

| Where | Method | What the hook does |
| --- | --- | --- |
| tethering service | `TetherMainSM.setUpstreamNetwork` | passes the VPN instead of the network Android picked |
| tethering service | `TetheringConfiguration` constructor | turns eBPF acceleration off |
| system process | `Location.writeToParcel` | sends apps a copy without the mock mark |

- Android's own tethering code does the routing, address translation and DNS for the VPN.
- Acceleration has to be off because accelerated connections skip routing: those already open would go
  on beside a VPN that comes up later. If it can't be turned off, the hotspot gets no network while a VPN
  is on.
- A VPN that comes up over a running hotspot first cuts it off for an instant, so hardware acceleration
  lets go of open connections too.
- When the VPN goes away, the hotspot goes back to normal at once, like the phone. While a VPN app
  reconnects, connected devices can briefly go out beside it.
- A blocking VPN, such as Quartz's kill switch, blocks the hotspot too.
- The hotspot is IPv4 only while a VPN is on. A VPN for a work profile, for
  part of the internet or for IPv6 only is ignored. One limited to some of the phone's apps still counts.
- Android's own "Block connections without VPN" setting covers the phone's apps, not the hotspot: with it
  on and the VPN down, connected devices still get the normal connection.
- Android itself still sees the mock mark. Satellite, Wi-Fi and cell data stay real, so an app that
  compares them can still notice.

## Safety

- No `su`, scripts, partition writes, system settings or property changes.
- **Crash guard.** Before anything risky (start, first use of a VPN or of a mocked location), a marker file is written; two calm minutes later it is
  deleted. If a job starts and finds the marker from the same boot, its process died there, so that job
  stays off until the phone reboots. A restart of Android within those two minutes counts as a crash.
- Classes and methods are looked up at runtime. If one is missing, that job stays off.
- Trouble with the VPN blocks the hotspot; while one is on, it never falls back to going beside it.
- Every callback catches its errors, and Vector runs the original code if a hook fails.
- To undo it, turn it off in Vector and restart Android. The marker files are
  `/data/system/quartz_bridge` and `quartz_bridge` in the tethering app's device-protected data.

## Tested on

| | |
| --- | --- |
| Phones, any brand | none yet |
| Android 12, 13, 14 and 15 framework classes (Robolectric) | `HooksTest` runs the hooks on them, with stand-ins for the tethering classes |
| Google's builds for Android 12, 13 and 16 (emulator images) | the tethering classes, methods and fields are there; not run |
| Android 12 to 17 | read in each version's AOSP source; not run |

## Build

```bash
./gradlew testReleaseUnitTest lintRelease assembleRelease
```

The APK is `app/build/outputs/apk/release/app-release.apk`. Never install a debug build: it would load a
debuggable app into the system process. It is signed with the debug key of the machine
that built it, so an APK from another machine needs the old one uninstalled first.
