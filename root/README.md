# root

LSPosed (Xposed API) modules and root modules for **temp-rooted** Android
devices, on any brand.

## What "temp root" means here

Root comes from an exploit or loader that runs **after** Android has booted,
not from a patched boot image. The bootloader usually stays **locked**,
verified boot is still on, and root is gone each time the device powers off.

Modules here must work across that whole group:

| Varies by device | Examples |
| --- | --- |
| Temp-root tool | DFRoot, its forks (DirtyFrag), other exploit-based loaders |
| Root framework it starts | KernelSU (and forks, often late-loaded), APatch, Magisk |
| Zygisk provider | NeoZygisk, ZygiskNext, ReZygisk, Magisk's built-in Zygisk |
| How root starts | automatically at boot, or run by hand after boot |
| Brand / skin | Samsung One UI, Pixel, Xiaomi HyperOS, OnePlus, ... |

**Reference device** (the one these get tested on first): Samsung, One UI 8.5,
locked bootloader, auto-rooted at boot:

- [DirtyFrag](https://github.com/mitschud/DirtyFrag), the Samsung fork of
  [DFRoot](https://github.com/diabl0w/DFRoot), with Autorun on.
- [diabl0w's Samsung KernelSU](https://github.com/diabl0w/KernelSU/releases),
  late-loaded by DirtyFrag (so `post-fs-data.sh` never runs; see rule 2).
- [NeoZygisk](https://github.com/JingMatrix/NeoZygisk) →
  [Vector](https://github.com/JingMatrix/Vector) (LSPosed).

Root, `su` and every loaded module are gone at each reboot until DirtyFrag runs
again. DirtyFrag makes SELinux permissive and has its own **KernelSU Modules**
switch, applied before `ksud` starts: setting it to Disabled and rerooting is
the first way out of a broken module. The owner also uses DirtyFrag's Recovery
Writer; that is the owner's choice, made in DirtyFrag, and no module goes near
it (rule 1).

## Rules for modules in this folder

### 0. Absolute minimum: the fewest changes, the smallest build

Every module does one job with the least it can touch. Less code, fewer hooks
and fewer files mean less that can go wrong on a device with no easy way back.

- **One job per module.** Two unrelated tweaks are two modules.
- **Fewest changes.** Change only the props, files or methods the job needs.
  Prefer one `resetprop` over a `system/` overlay, and one file over a folder.
- **Fewest stages.** Use one script stage (normally `service.sh`). Add another
  only when the job can't work without it.
- **No extras.** No icons (app icon, `actionIcon`, `webuiIcon`), no WebUI
  (`webroot/`), no `action.sh`, no settings screen, no launcher activity, no
  update checker (`updateJson`), no bundled binaries, unless that thing is the
  module's job.
- **Nothing left running.** No daemons, loops, watchers or background
  services. Do the change once and exit.
- **LSPosed modules:**
  - The fewest hooks, on the narrowest methods, in the fewest apps. Scope only
    the target apps; never `android` (system_server) or System UI unless the
    job is there.
  - Prefer an after-hook that adjusts a result over replacing a method.
  - No permissions, no services, no receivers, no providers, no resources
    beyond what the manifest needs.
  - Plain Java with no dependencies (no Kotlin stdlib, no AndroidX); the
    Xposed/libxposed API is `compileOnly`. Release builds use R8 with
    `minifyEnabled` and `shrinkResources`.
  - Don't opt in to Vector's hot reload.
- Each module's README lists every change and hook it makes, and why.

### 1. Never touch what verified boot checks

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
- Never touch the root tool's own device-level settings: Samsung's vault or
  download-mode bytes (what DirtyFrag's Recovery Writer changes), the tool's
  autorun, or its files. Those belong to the owner and the tool; no module
  has a reason to change them.

### 2. Don't assume when root starts, or which framework is running

- Root may arrive late in boot, or only when the user runs the tool by hand.
  When KernelSU is loaded late (`ksud late-load`, as DFRoot does),
  **`post-fs-data.sh` does not run**: `late-load.sh` runs in its place. Put
  startup work in `service.sh` / `boot-completed.sh`; if something truly must
  run before mounting, ship it in both `post-fs-data.sh` and `late-load.sh`.
- `service.sh` and `boot-completed.sh` may run after the phone has finished
  booting. Check the state you need rather than waiting for a boot event.
- Scripts must be safe to run more than once, and work whether the system is
  still booting or fully up.
- `system/` is only mounted when a **metamodule** is installed (KernelSU 3.x
  doesn't mount modules itself; `meta-overlayfs` is the official one). A
  module that needs `system/` says so in its README. Scripts, `system.prop`
  and `sepolicy.rule` work without one.
- Never use `initrc/` or `preinit/`: they don't exist after a late load.
- Stick to features KernelSU, APatch and Magisk all support (`module.prop`,
  `service.sh`, `system/`, `uninstall.sh`). If a module needs something only
  one framework has, it must detect that framework and fall back or fail
  cleanly. Detect KernelSU with `$KSU` (and a late load with
  `$KSU_LATE_LOAD = 1`), APatch with `$APATCH`; never use `$MAGISK_VER_CODE`
  to tell them apart, since KernelSU fakes it.
- Use `/system/bin/sh`-compatible shell, and the framework's own `busybox` when
  it exists. Don't assume `bash` or a specific toolbox.
- Don't rely on SELinux being permissive. Some loaders (DFRoot) make it
  permissive, others don't; add the rules you need in `sepolicy.rule`.

### 3. LSPosed modules: plan for late hooking

- Apps that started before Zygisk/LSPosed came up aren't hooked until they
  restart. Scope to apps that can be restarted, or tell the user to restart
  the app.
- Don't hardcode one brand's classes or methods without a fallback: look
  them up at runtime and skip the hook if they're missing, so the module
  doesn't crash apps on other brands' ROMs.
- Use the modern libxposed API (Vector supports API 100-102) rather than the
  legacy Xposed API. Vector needs a Zygisk provider; NeoZygisk is the one it
  recommends.
- Set `minSdk`/target versions to the range actually tested.

### 4. Be able to recover without root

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
