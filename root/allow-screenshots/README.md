# Allow Screenshots

Vector (LSPosed) module. Lets you take screenshots and screen recordings of apps that block them
(`FLAG_SECURE`), and stops apps from being told that you took a screenshot.

Built for general Android 12+ (API 31+): it hooks the standard AOSP code, with
One UI, HyperOS and ColorOS extras that are skipped where they don't exist.
Based on LSPosed's [Enable Screenshot](https://github.com/LSPosed/DisableFlagSecure)
(GPL-3.0), cut down to screenshots, screen recording and screenshot detection.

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
| `WindowState.isSecureLocked` always returns `false` | system_server | No window counts as secure, so secure apps show in screenshots and in every screen recording, screen share and cast. This also turns off Android 15+'s hiding of one-time codes and passwords during screen sharing |
| `ScreenCapture(Internal)` / `SurfaceControl` `nativeCaptureDisplay` and `nativeCaptureLayers`: capture args set to include secure layers | system_server (and SystemUI on 12-13) | The screenshot includes the secure window instead of a black area |
| `ScreenshotHardwareBuffer.containsSecureLayers` returns `false` | system_server | The screenshot isn't discarded for holding secure content |
| `ActivityTaskManagerService.registerScreenCaptureObserver` does nothing | system_server, Android 14+ | Apps can't register for screenshot notifications |
| `ActivityManagerService.checkPermission`: `CAPTURE_BLACKOUT_CONTENT` checked as `READ_FRAME_BUFFER` | system_server, Android 12-13 | Lets the system screenshot capture secure content on those versions |
| `WmScreenshotController.canBeScreenshotTarget` returns `true` | One UI only | One UI's own screenshot block |
| `WindowManagerServiceImpl.notAllowCaptureDisplay` returns `false` | HyperOS only | HyperOS's own screenshot block |
| `OplusLongshotMainWindow.hasSecure` returns `false` | ColorOS only | ColorOS's long screenshot block |

It also deoptimizes the few system_server methods that could have
`isSecureLocked` inlined, so the hook isn't skipped.

Side effects: secure apps also show in the recent-apps thumbnails, and in any
app's screen recording or screen share, including one a scammer asks you to
start. Only share your screen with someone you trust.

## Not covered

- Screen-recording detection (Android 15+): apps can still tell they're being recorded.
- Apps that detect screenshots the old way, by watching the screenshots folder.
- DRM video (Netflix and the like) stays black: that's protected in hardware.

## Tested on

Not yet tested on a device.
