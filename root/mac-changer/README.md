# MAC Changer

Vector (LSPosed) module. Forget a Wi-Fi network and join it again, and it gets a
fresh random MAC, so a network that throttles or time-limits each device sees a
new one. Networks you keep saved are unchanged.

Android already gives each saved network its own random MAC, but it works that
MAC out from the network's name, so forgetting and rejoining gives the same MAC
again. This module only changes that: a newly saved network gets a truly
random MAC, which Android then stores and keeps like its own.

Built for general Android 12+ (API 31+): it hooks the standard AOSP Wi-Fi code,
checked against Google's source for Android 12 to 16. A ROM whose Wi-Fi code
differs is detected at start-up and left alone.

## Install

1. Install `mac-changer.apk` from this repository's releases.
2. Enable it in Vector. Its scope is fixed: **System Framework**.
3. The hook loads when system_server starts, so it needs a soft reboot after
   root arrives: keep DirtyFrag's **Auto reboot** on, or soft-reboot from the
   KernelSU manager. A full reboot drops root.
4. To check it works: forget a network, join it again, and look for
   `MacChanger: Newly saved network: fresh random MAC` in Vector's log. The
   new MAC shows in the network's Wi-Fi settings (on One UI: ⚙ → **View
   more**). `Ready` in the log only means the hook was placed; no "Newly
   saved" line means this ROM picks MACs another way and the module does
   nothing.

**After every reboot, forget and rejoin again.** Android re-checks a network's
MAC at each connect and resets it to its own answer. Until root and Vector are
back, that answer is the old name-based MAC, so a network that auto-connects
early goes back to it.

## What it changes

Everything happens in memory, in system_server. No files, props, settings or
partitions are touched, nothing keeps running, and it holds no permissions.
Every hook runs in `PROTECTIVE` mode: if it throws, Vector runs the original
method instead. After 3 errors it stops acting until the next restart.

| Hook | Where | Why |
| --- | --- | --- |
| `WifiConfigManager.getPersistentMacAddress` returns a new random MAC for a newly saved network, and the stored MAC for one already saved | system_server | Android asks this when a network is saved and at each connect; the answer is the MAC it stores and uses |
| `SystemServiceManager.startServiceFromJar` and `loadClassFromLoader`, passed straight through | system_server | Wi-Fi code has its own class loader; these only catch it loading, so the hook above can be placed |

Left exactly as Android does it: networks set to **Phone MAC**, Passpoint and
carrier Wi-Fi, networks suggested or requested by apps, and networks already
saved before the module was enabled (forget one once to give it a random MAC).

Disabling the module puts each network back on Android's name-based MAC the
next time it connects.

## Not covered

- Networks are re-randomized by hand, by forgetting them. On secured networks
  that means typing the password again.
- Sign-in pages come back after a new MAC, because it's a new device.
- Networks can also recognise you by device name (on Android 15+ turn off
  **Send device name** for the network), sign-in page cookies or account
  logins. A new MAC doesn't reset those.

## Tested on

Not yet tested on a device.
