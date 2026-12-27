# root

Vector / LSPosed (Xposed API) modules and root modules for **temp-rooted**
Android devices.

**Always target Android in general, never one brand.** Every module is built
against standard Android (AOSP) behaviour; see [rule 1](#1-always-target-general-android).

## What "temp root" means here

Root comes from an exploit or loader that runs **after** Android has booted,
not from a patched boot image. The bootloader usually stays **locked**,
verified boot is still on, and root is gone each time the device powers off.

Modules here must work across that whole group:

| Varies by device | Examples |
| --- | --- |
| Temp-root tool | dfroot, other exploit-based loaders |
| Root framework it starts | KernelSU (and forks), APatch, Magisk |
| Zygisk provider | ZygiskNext, ReZygisk, Magisk's built-in Zygisk |
| How root starts | automatically at boot, or run by hand after boot |
| Brand / skin | Samsung One UI, Pixel, Xiaomi HyperOS, OnePlus, ... |

**First test device** (where testing starts, not what modules are built for): Samsung, One UI 8.5,
locked bootloader, dfroot → KernelSU → Zygisk → LSPosed, auto-rooted at boot.

## Rules for modules in this folder

### 1. Always target general Android

- Build against standard Android (AOSP) code and APIs. Don't make a module, or
  a feature of one, that only works on a single brand or skin.
- Check for the feature, class or method a module needs, not for the brand or
  model. Where Android versions differ, pick the matching variant at runtime.
- If a device's Android differs, turn off only the affected feature and say
  why. Never guess.
- Don't hardcode names that vary by device, such as network interfaces
  (`wlan0`, `ap0`, ...); get them from Android.
- Passing on the first test device doesn't make a module supported everywhere:
  list the devices and versions it hasn't been tested on as untested.

### 2. Never touch what verified boot checks

With a locked bootloader, changing a verified partition can leave the device
unable to boot, and usually there's no unlocked bootloader to flash your way
out. What that failure looks like depends on the brand (for example a "D2"
error on Samsung, or a "device is corrupt" / red-state screen on others), but
the fix is the same everywhere: don't cause it.

- **Never write to a block device or partition** (`boot`, `init_boot`,
  `vendor_boot`, `system`, `vendor`, `product`, `odm`, `vbmeta`, `efs`,
  `persist`, `/dev/block/*`, ...). No `dd`, no `mount -o rw,remount`.
- Change system files **only through the root framework's runtime mounts**
  (the module's `system/` folder), which are set up fresh each boot and never
  written to the real partitions.
- Keep all state in `/data` (the module dir or `/data/adb/...`).
- Don't touch brand security features (Samsung Knox / warranty bit, verified-
  boot `ro.boot.*` props, and the like) unless that's what the module is for
  and it has been tested on that brand.

### 3. Don't assume when root starts, or which framework is running

- Root may arrive late in boot, or only when the user runs the tool by hand.
  Put startup work in `service.sh` / `boot-completed.sh`, not
  `post-fs-data.sh`. Early stages may already have happened before root
  exists.
- Scripts must be safe to run more than once, and work whether the system is
  still booting or fully up.
- Stick to features KernelSU, APatch and Magisk all support (`module.prop`,
  `service.sh`, `system/`, `uninstall.sh`, `action.sh`). If a module needs
  something only one framework has, it must detect that framework
  (`$KSU`, `$APATCH`, `$MAGISK_VER_CODE`) and fall back or fail cleanly.
- Use `/system/bin/sh`-compatible shell, and the framework's own `busybox` when
  it exists. Don't assume `bash` or a specific toolbox.

### 4. Vector / LSPosed modules: plan for late hooking

- Apps that started before Zygisk/LSPosed came up aren't hooked until they
  restart. Scope to apps that can be restarted, or tell the user to restart
  the app.
- Look classes and methods up at runtime and skip the hook if they're missing,
  so the module doesn't crash apps on other ROMs.
- Set `minSdk`/target versions to the range actually tested.

### 5. Be able to recover without root

- A module must do nothing harmful if root never arrives (the exploit fails,
  or the user doesn't run it).
- Disabling a module from the root manager app (or with a `disable` file)
  must be enough to undo it. Nothing should need a reflash.

## Layout

Each module lives in its own subfolder:

```
root/
  <lsposed-module>/   Android app project (Xposed API)
  <root-module>/      module.prop, service.sh, system/, ...
```

Each module's own README should say which root frameworks, Android versions
and brands it has been tested on.

## Modules

| Module | What it does |
| --- | --- |
| [`quartz-bridge/`](quartz-bridge/) | Sends the hotspot through the phone's VPN and removes the mock mark from locations; untested on a phone |
