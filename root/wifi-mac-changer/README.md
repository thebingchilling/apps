# Wi-Fi MAC Changer

A Vector (LSPosed) module with one job: **forget a Wi-Fi network, rejoin it,
and it gets a fresh random MAC.** Networks you keep saved are unchanged.

That's for networks that throttle or time-limit each device. When you're
throttled, forget the network in Wi-Fi settings and join it again: the network
sees a new device.

There is no app screen and nothing to set up. Everything else stays exactly
as Android normally does it.

## Why it's needed

Android already gives every saved network its own random MAC ("Use randomized
MAC"), but it works that MAC out from the network's name. Forgetting and
rejoining therefore gives the **same** MAC again. This module changes only
that: a newly saved network gets a truly random MAC.

## What changes, exactly

| Situation | Stock Android | With this module |
| --- | --- | --- |
| Network stays saved | Same MAC every time | Same MAC every time (unchanged) |
| Forget, then rejoin | Same MAC as before | **New random MAC** |
| Network set to "Phone MAC" in Wi-Fi settings | Real MAC | Real MAC (unchanged) |
| Android 16's own "refresh MAC" option, where the ROM has it | New MAC | New MAC (left to Android) |
| Passpoint / carrier Wi-Fi, networks suggested or requested by apps | Android's choice | Android's choice (unchanged) |

Networks already saved when you install the module keep the MAC they have.
Forget one once to give it a random MAC.

## Requirements

| | |
| --- | --- |
| Hook framework | **Vector** 2.1 or newer (libxposed API 101) |
| Android | 12–16 (API 31–36) |
| Root | Whatever starts Vector (KernelSU, APatch, Magisk) |
| Brands | Any whose Wi-Fi code matches (checked at start-up, see below) |

## Install

1. Install the APK. It has no launcher icon.
2. In Vector, enable **Wi-Fi MAC Changer**. Its scope is fixed to
   **System Framework**.
3. Restart so the system process starts with the hook.
4. Check Vector's log for `WifiMacChanger: Ready`. If it says
   `Not supported, doing nothing`, your ROM's Wi-Fi code differs and the module
   stays inactive.

## Safety

This module follows the rules in [`root/README.md`](../README.md).

- **One hook, one method:** `WifiConfigManager.getPersistentMacAddress`,
  Android's own "which random MAC does this saved network use" method. It's
  only installed if that method exists with the exact expected signature.
- **Android does everything else:** it applies the MAC, stores it with the
  saved network and keeps it, exactly as it does its own random MACs. The
  module makes no reconnects and has no timers, background work, app screen or
  settings.
- **Falls back on any error:** Android's own answer is used. After 3 errors
  the hook stops acting until the next restart.
- **Never holds up Android's Wi-Fi.** The hook only reads memory.
- **Writes nothing itself:** no files, partitions, `/efs`, `/persist`,
  properties or `/data/adb`. Your real hardware MAC is never changed.
- **Nothing for the root setup to conflict with:** no Zygisk module, no
  SELinux policy, no `system/` overlay, no permissions. Scope is the system
  process only.

### If something goes wrong

The hook's own code can't crash the system process: every error is caught. The
remaining risk is in the hooking itself (Vector), which every system-process
module shares. **Before enabling it the first time,** make sure you know how
to turn modules off without the phone fully booted: your root framework's safe
mode or disable option, or ADB enabled and authorized on your computer. If the
phone keeps restarting, disable the module (or Vector) that way.

If the system process crashes several times in a row, Android may restart into
a recovery screen offering **Try again** or **Factory data reset**. Choose
**Try again**, never factory reset, and disable the module as above. This
screen comes from Android itself and doesn't touch your partitions.

### Undo

Disable the module in Vector and restart. Networks saved while it was active
keep the random MAC Android stored for them. That's harmless, and forgetting
and rejoining such a network brings back Android's usual name-based MAC.

## How it works

`getPersistentMacAddress(config)` is called in two places, both inside
Android's own `WifiConfigManager`:

1. When a network is first saved, to pick the MAC to store with it. A new
   network starts with Android's placeholder `02:00:00:00:00:00`. The module
   returns a fresh random MAC instead of the name-based one.
2. At each connect, to check the stored MAC is still right. The module returns
   the stored MAC, so Android keeps it.

Checked against Google's Wi-Fi source for Android 12, 13, 14, 15 and 16 QPR2:
the method, its callers and the "new network starts with the placeholder"
behaviour are the same in all of them. Brands that change Google's Wi-Fi code
may differ, which is what the start-up check is for.

## Limits

- **You re-randomize by hand,** by forgetting the network. On secured networks
  that means typing the password again. Open hotspots are just a tap.
- **Sign-in pages come back** after a new MAC, because it's a new device.
- **Other ways a network can recognise you:**
  - **Device name (DHCP hostname):** on Android 15+, turn off "Send device
    name" for the network.
  - **Sign-in page cookies.**
  - **Account logins.**

  If a network uses any of these, a new MAC alone won't reset it.

## Building

The APK is built by GitHub Actions
([`.github/workflows/wifi-mac-changer.yml`](../../.github/workflows/wifi-mac-changer.yml))
on every push that changes this folder. Download it from the run's
**Artifacts**. Unit tests run first.

**Signing:** without signing secrets, the workflow builds a **debug** APK
signed with a throwaway key that changes every run. You then have to uninstall
before each update. For a stable key, add these repository secrets:

| Secret | Value |
| --- | --- |
| `WIFIMAC_KEYSTORE_BASE64` | your keystore, base64-encoded |
| `WIFIMAC_STORE_PASSWORD` | keystore password |
| `WIFIMAC_KEY_ALIAS` | key alias |
| `WIFIMAC_KEY_PASSWORD` | key password |

A keystore can be made on any computer with a JDK:

```bash
keytool -genkeypair -v -keystore wifimac.jks -alias wifimac -keyalg RSA -keysize 4096 -validity 10000
```

```bash
base64 -w0 wifimac.jks
```

## Tested on

| Device / ROM | Android | Root | Vector | Result |
| --- | --- | --- | --- | --- |
| *Not yet tested on a device* | | | | |

Add a row once it has been run on a real device.
