# Wi-Fi MAC Changer

A Vector (LSPosed) module that gives **chosen Wi-Fi networks a new random MAC on
every connection**, with an optional timer that rotates it automatically. It's
for networks that throttle or time-limit each device: a new MAC looks like a
new device, so the limit resets.

Networks you don't add are never touched.

## What you get

One screen with:

- **Status:** whether the hook is running, the current network and its MAC.
- **Add this network:** puts the network you're connected to on the list.
- **List of networks**, each set to:
  - **Random** (default): a new random MAC every time you connect. Optional
    **rotate every N minutes** reconnects with a fresh MAC on a timer. It
    waits while you're on a call, then rotates straight after.
  - **Custom** (advanced): one fixed MAC you type in.
- **New MAC now:** reconnects the current network with a fresh MAC.

Nothing is remembered between connections: each connect picks a new MAC.

## Requirements

| | |
| --- | --- |
| Hook framework | **Vector** 2.1 or newer (libxposed API 101) |
| Android | 12–16 (API 31–36) |
| Root | Whatever starts Vector (KernelSU, APatch, Magisk); the app itself needs no root |
| Brands | Any, as long as the self-check passes (see below) |

## Install

1. Install the APK.
2. In Vector, enable **Wi-Fi MAC Changer**. Its scope is fixed to
   **System Framework**; the app also has a button to request it.
3. Restart, so the system process starts with the hook.
4. Open the app. The status should say **Hook: ready**.
5. Connect to a network that throttles you and tap **Add this network**.

## Safety

This module follows the rules in [`root/README.md`](../README.md):

- **Off until you add a network.** An empty list changes nothing.
- **Self-check before doing anything.** Hooks are only installed if every
  Android method they need is found on your ROM, with the exact expected
  signature. If not, the status says **not supported on this ROM** and nothing
  is hooked.
- **Falls back on any error.** Every hook uses Android's own result if
  anything goes wrong. After 3 errors the module stops acting until you tap
  **Re-enable**.
- **Never touches what verified boot checks.** No partitions, `/efs`,
  `/persist`, system properties, `/data/adb` files or Android settings are
  written. Your real hardware MAC is never changed. The only stored data is the
  network list, kept by Vector.
- **Never holds up Android's Wi-Fi.** Hooks on Android's Wi-Fi thread only
  read memory. Settings are loaded on the module's own thread; until they
  load, Android behaves normally.
- **No reconnect storms.** Rotations are at least 15 seconds apart, and a
  rotation never pulls you back if you've moved to another network.
- **Nothing for the root setup to conflict with.** No Zygisk module, no
  SELinux policy, no `system/` overlay. Scope is the system process only.
- **Only the genuine app can control the hook.** Commands and status are
  accepted only from an app signed with the same key as the module APK that
  Vector loaded.
- **No reconnect loops on unusual ROMs.** If a ROM asks for the MAC far more
  often than Android does, the module keeps the current MAC instead of making
  a new one each time.
- **Undo:** remove the network from the list (applies on the next connect), or
  turn the module off in Vector and restart.

## If something goes wrong

The hook's own code can't crash the system process: every Java error is
caught and Android's normal behaviour is used. The remaining risk is in the
hooking itself (Vector), which every system-process module shares. If the
phone keeps restarting after you enable the module:

1. **Before enabling it the first time:** make sure you know how to turn
   modules off without the phone fully booted. That means your root
   framework's safe mode or disable option, or ADB enabled and authorized on
   your computer.
2. Disable Wi-Fi MAC Changer in Vector, or disable Vector itself, using that
   method. Nothing outside the system process's memory was changed, so
   disabling it fully undoes it.

**Uninstalling:** remove all networks from the list first, or restart after
uninstalling. A running hook keeps its last list until the next restart, and
once the app is gone nothing can change it.

**After updating the APK,** restart. Until then the old hook keeps running and
may refuse the new app's commands.

## How it works

Since Android 12, before each connection Android's Wi-Fi code
(`ClientModeImpl.configureRandomizedMacAddress`) asks
`WifiConfigManager.getRandomizedMacAndUpdateIfNeeded()` which MAC to use, then
applies it through the Wi-Fi driver. For listed networks the module lets that
method run as normal and swaps its answer for a fresh random MAC (or your custom
one), so Android applies it the same way it applies its own random MACs.

If the network is set to "Phone MAC" in Wi-Fi settings, Android calls
`ClientModeImpl.setCurrentMacToFactoryMac()` instead. For listed networks the
module sends that through the random path too.

Rotation disconnects and asks Android to scan and auto-join again, the same as
after any Wi-Fi drop, so the reconnect goes through the hook and gets a new
MAC. It deliberately doesn't use the "connect to this network" call that
Settings uses, because that saves a connect preference into Android's Wi-Fi
settings. If another saved network is stronger at that moment, Android may join
that one instead. The timer runs in the system process, so brands that kill
background apps can't stop it.

These methods were checked against Google's Wi-Fi source for Android 12, 13,
14, 15 and 16 QPR2: names and signatures match in all of them. Brands that
change Google's Wi-Fi code may differ, which is what the self-check is for.

## Limits

- **Sign-in pages come back.** A new MAC is a new device, so captive portals
  ("accept terms") ask again after every change. Android shows its usual
  "Sign in to network" notification.
- **Other ways a network can recognise you:**
  - **Device name (DHCP hostname):** on Android 15+, turn off "Send device
    name" for that network in Wi-Fi settings.
  - **Sign-in page cookies:** use a private tab.
  - **Account logins:** room number, email or voucher.

  If a network uses any of these, a new MAC alone won't reset it.
- **Custom MACs must be "locally administered"** (second hex digit 2, 6, A or
  E). Android refuses any other MAC for this path.
- **Boot gap:** with temp root, Wi-Fi may connect with Android's normal MAC
  before Vector loads. The next connection uses the module's MAC.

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

With the secrets set, the workflow builds a signed **release** APK.

## Tested on

| Device / ROM | Android | Root | Vector | Result |
| --- | --- | --- | --- | --- |
| *Not yet tested on a device* | | | | |

Add a row once it has been run on a real device.
