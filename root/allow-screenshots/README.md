# Allow Screenshots

Vector (LSPosed) module. Lets you take screenshots and screen recordings of apps that block them
(`FLAG_SECURE`), and stops apps from being told that you took a screenshot.

Built for general Android 12+ (API 31+): it hooks the standard AOSP code, with
One UI, HyperOS and ColorOS extras that are skipped where they don't exist.
Based on LSPosed's [Enable Screenshot](https://github.com/LSPosed/DisableFlagSecure)
(GPL-3.0), cut down to screenshots and screenshot detection.

## Install

1. Install `allow-screenshots.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System Framework** and
   **System UI** (System UI is only hooked on Android 12-13).
3. The hooks load when system_server starts, so they need a soft reboot after
   root arrives: keep DirtyFrag's **Auto reboot** on, or soft-reboot from the
   KernelSU manager. A full reboot drops root.

## What it changes

Everything happens in memory, in system_server (and SystemUI on Android 12-13).
No files, props, settings or partitions are touched, nothing keeps running, and
it holds no permissions. Every hook runs in `PROTECTIVE` mode: if it throws,
Vector runs the original method instead.

| Hook | Where | Why |
| --- | --- | --- |
| `WindowState.isSecureLocked` returns `false`, except when the window's surface secure flag is being set (surface creation, `relayoutWindow`, `refreshSecureSurfaceState`, and `refreshImeSecureFlag` for the keyboard) | system_server | Screenshot checks stop treating secure windows as secure; the surface itself keeps its secure flag, so secure apps stay hidden from other apps' screen sharing and recording, and Android 15+'s sensitive-content protection during screen sharing still works |
| `VirtualDisplayAdapter.createVirtualDisplayLocked`: any virtual display a preinstalled (system) app creates is made secure, whether or not it uses a media projection, so the phone's own recorder works on any brand | system_server | Your recordings include secure apps; a third-party app's recording or screen share (a remote-support or scam app, say) still shows them black. Each virtual display is logged as `virtual display by <package> ...: made secure` or `left as is` |
| `ScreenCapture(Internal)` / `SurfaceControl` `nativeCaptureDisplay` and `nativeCaptureLayers`: capture args set to include secure layers | system_server (and SystemUI on 12-13) | The screenshot includes the secure window instead of a black area |
| `ScreenshotHardwareBuffer.containsSecureLayers` returns `false` | system_server | The screenshot isn't discarded for holding secure content |
| `ActivityTaskManagerService.registerScreenCaptureObserver` does nothing | system_server, Android 14+ | Apps can't register for screenshot notifications |
| `ActivityManagerService.checkPermission`: `CAPTURE_BLACKOUT_CONTENT` checked as `READ_FRAME_BUFFER` | system_server, Android 12-13 | Lets the system screenshot capture secure content on those versions |
| `WmScreenshotController.canBeScreenshotTarget` returns `true` | One UI only | One UI's own screenshot block |
| `WindowManagerServiceImpl.notAllowCaptureDisplay` returns `false` | HyperOS only | HyperOS's own screenshot block |
| `OplusLongshotMainWindow.hasSecure` returns `false` | ColorOS only | ColorOS's long screenshot block |

It also deoptimizes the few system_server methods that could have
`isSecureLocked` inlined, so the hook isn't skipped.

Side effect: secure apps also show in the recent-apps thumbnails, since those
are screen captures too.

## Not covered

- Screen recording of secure content by apps you installed yourself (third-party recorders, screen sharing). Any preinstalled app that records, casts or shares the screen can see secure apps too: Smart View, Google Cast, Google Meet's screen sharing, and WhatsApp's where it came with the phone. Don't share your screen with someone you don't trust.
- Screen-recording detection (Android 15+): apps can still tell they're being recorded.
- Apps that detect screenshots the old way, by watching the screenshots folder.
- DRM video (Netflix and the like) stays black: that's protected in hardware.

## Tested on

Not yet tested on a device.
