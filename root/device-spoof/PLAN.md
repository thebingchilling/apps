# Device Spoof: plan

A Vector (libxposed) module that gives each chosen app a complete, believable
fake device: a real flagship's identity (a **profile**) with values
randomised inside what that real device could report. Built for general
Android 12+, to `root/README.md`'s rules. The IDs below (A1, B3, ...) are the
ones from the identifier list worked out on 2026-12-08.

## Scope

**In:** everything an app can read about the device (lists A-G), per app,
in the app's own process.

**Out, by the rules or by nature:**

| Item | Why |
| --- | --- |
| X1 Key attestation / Play Integrity | Signed by the phone's secure hardware; faking it needs fake signing keys, not hooks |
| X2 Verified-boot and Knox props (`ro.boot.verifiedbootstate`, `ro.boot.flash.locked`, `warranty_bit`, `ro.boot.vbmeta.*`, `ro.config.knox`, ...) | Rule 1: never spoofed; the CI check rejects them. Apps keep seeing the real values |
| F8 Public IP | Seen by servers; needs a VPN, not a module |
| C6 Firebase / app-instance IDs | The app's own data; "clear data" already resets them |
| H Root and hook hiding | A different job, so a separate module (rule 0: one job per module) |

## How it fits the rules

- **Per app, in memory only.** Hooks run inside the apps the user picks in
  Vector. Nothing system-wide: no `resetprop`, no file or partition changes,
  system_server and SystemUI untouched. Unscoped apps see the real phone.
- **Never the real Android version.** `SDK_INT` stays real (changing it breaks
  apps). Profiles are kept per Android version, and only profiles matching the
  phone's own version are offered.
- **Every hook `PROTECTIVE`**; a missing class or method skips that hook.
- **No permissions.** The settings app is the module's job, so it's allowed by
  rule 0, but it stays minimal: plain Java and framework views, no AndroidX,
  no icon beyond the system default, no background service.
- **Settings reach the hooked apps through Vector** (libxposed service, remote
  preferences): no files left in other apps' data, no world-readable files.
- **Root stack apps must never be scoped.** Vector's scope list is the user's
  choice; the README says so plainly. (A built-in deny list would name those
  packages, which rule 6's check forbids.)

## Profiles

A profile is one real device on one Android version, every value taken from
that device's real firmware and hardware so nothing contradicts anything else:

- **Build:** brand, manufacturer, model, device, product, board, hardware, SoC,
  fingerprint and every partition's fingerprint, build ID, display, host, user,
  build time, bootloader, baseband, incremental, security patch, ABIs, kernel
  version string, user agents.
- **Hardware:** screen size and density, refresh rates, HDR, RAM, storage,
  CPU cores and `cpuinfo`, GPU strings, sensor list (names, vendors, ranges),
  cameras, codecs, system features, battery technology and capacity.
- **Software:** default keyboard and fonts that device ships with, Widevine
  level, Play services and WebView versions.

**Randomising inside a profile** (seeded, so an app keeps its identity until
told otherwise):

| What | How |
| --- | --- |
| Android ID, GSF ID, Widevine ID, advertising ID, app set ID, IMEI/serial for old apps | Random, in the right format (IMEI with the model's real TAC and a valid check digit) |
| Build | One of the profile's several real releases (fingerprint, incremental, patch kept together) |
| Storage / RAM | One of the model's real variants (e.g. 256/512 GB, 12/16 GB) |
| Free storage, battery level and temperature, boot time, uptime | Plausible ranges |
| Sensor calibration | Small per-identity offsets, so calibration can't fingerprint the phone |
| Device name, Bluetooth name | The model's default name, optionally with a random suffix |

**First set of "flagship styles"** (each a profile family, Android 16 first):
Google Pixel (latest Pro), Samsung Galaxy S Ultra, Samsung Galaxy Z Fold,
Xiaomi (latest Ultra), OnePlus (latest), Sony Xperia 1, Motorola Edge,
Nothing Phone. Real values come from public sources: factory images and
firmware listings for builds, spec sheets and public device dumps for
hardware. Each profile cites its sources in its file.

## Architecture

```
root/device-spoof/
  src/main/assets/profiles/*.json    one file per device and Android version
  src/main/java/.../hook/            the module (runs in scoped apps)
  src/main/java/.../ui/              the settings app (plain framework views)
  src/main/java/.../identity/        profile + seed -> every value (shared, pure Java, unit-tested)
```

- **Identity engine** (pure Java, no Android types): takes a profile and a seed
  and returns every value. Unit tests run in CI (plain JVM) and check that each
  generated identity is self-consistent (format, check digits, ranges).
- **Settings app:** list of scoped apps; per app: profile (or "random
  flagship"), "new identity", and switches for the riskier groups (location,
  network, telephony). Writes to Vector's remote preferences.
- **Module:** at app start reads its app's settings, builds the identity once,
  installs only the hooks whose group is on.

## Hook layers

| Layer | Covers | Notes |
| --- | --- | --- |
| Java, framework APIs | A, B (Java side), C1, C5, C7, D (Java side), E, F, G | Hooks in `android.*` classes inside the app's process: `Build` fields, `SystemProperties`, `Settings`, `TelephonyManager`, `SubscriptionManager`, `WifiInfo`, `ConnectivityManager`, `BluetoothAdapter`, `LocationManager`, `SensorManager`, `CameraCharacteristics`, `Display`, `ActivityManager`, `StatFs`, `BatteryManager`, `PackageManager`, `MediaDrm`, `MediaCodecList`, `GLES20.glGetString`, `WebSettings`, `TimeZone`, `Locale`, `InputMethodManager` |
| Play services IDs | C2-C4 | Values come from Google Play services over binder; spoofed on the app's side of the binder call where possible, otherwise later in Play services' own process (riskier, its own decision) |
| Native | B and D read natively: `__system_property_get`, `/proc/cpuinfo`, `/proc/meminfo`, `/proc/version`, `/sys/...` | Vector's native hook API (C++, a `native_init.list` library). Most code and most risk, so last |

## Phases

Each phase ships as a release, gets tested on the reference device, then the
next starts.

1. **Foundation:** profile format, identity engine and its tests, 3 profiles
   (Pixel, Galaxy S Ultra, Xiaomi), settings app, Vector remote preferences.
   Hooks: B (Java), C1, D1-D2, E, F1-F2.
2. **Telephony, network, location:** A1-A6, F3-F7, G1 (off, fixed point, or
   offset), G2.
3. **Apps and accounts:** G3, G4 (hide chosen apps from the list), G5.
4. **Hardware fingerprint:** D3-D9, C5, C7, B8-B9.
5. **Remaining profiles:** the rest of the flagship styles.
6. **Native layer.**
7. **Play services IDs** (C2-C4).

Separately, later: a root-hiding module (H).

## Open decisions

1. Identity per app (apps can't link you) or one shared identity for all scoped apps?
2. When a new identity is made: only when asked, on every app launch, or on a timer?
3. Location: off by default, fixed point, or real location with an offset?
4. Phase 7 needs hooks in Google Play services' own process: allowed?
5. The settings app: is a minimal plain-Java app (one list, one detail screen) fine?
