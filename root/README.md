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

**Build for general Android, never for one brand.** Every module works on any
Android device the root stack runs on: it hooks the standard (AOSP) code first.
A brand's own code path (One UI, HyperOS, ColorOS, ...) is only ever an extra
hook, looked up at runtime and skipped when it isn't there. The reference
device below is where modules get tested first, not what they're built for.

**Reference device** (the one these get tested on first): Samsung, One UI 8.5,
locked bootloader, auto-rooted at boot:

- [DirtyFrag](https://github.com/mitschud/DirtyFrag), the Samsung fork of
  [DFRoot](https://github.com/diabl0w/DFRoot), with Autorun on.
- [diabl0w's Samsung KernelSU](https://github.com/diabl0w/KernelSU/releases),
  late-loaded by DirtyFrag (so `post-fs-data.sh` never runs; see rule 3).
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
    beyond what the manifest needs. One exception, allowed by the owner:
    `hdmi-16x9` has a Quick Settings tile, which has to be a service and name an
    icon (one of Android's own).
  - Plain Java with no dependencies (no Kotlin stdlib, no AndroidX); the
    Xposed/libxposed API is `compileOnly`. Release builds use R8 with
    `minifyEnabled` and `shrinkResources`.
  - Don't opt in to Vector's hot reload.
- Each module's README lists every change and hook it makes, and why.

### 1. Never trip Knox, never touch what verified boot checks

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
- **Never trip Knox.** Knox's warranty bit is an e-fuse the bootloader blows
  when it boots something Samsung didn't sign; it can't be reset. Modules only
  ever change things at runtime, in memory and in `/data`, which is why they
  can't reach it. Keep it that way:
  - No flashing, no boot images, no writes to any partition (above).
  - Never touch Samsung's security areas: `efs` / `sec_efs`, `/mnt/vendor/efs`,
    `persist`, `steady`, `spu`, the vault or download-mode bytes.
  - Never set, spoof or delete Knox or verified-boot state: `ro.boot.warranty_bit`,
    `ro.warranty_bit`, `ro.boot.flash.locked`, `ro.boot.verifiedbootstate`,
    `ro.boot.vbmeta.*`, `ro.boot.veritymode`, `ro.config.knox`, `ro.security.*`.
  - Never disable, kill, freeze, uninstall or hook Knox and Samsung security
    apps and services (`com.samsung.android.knox.*`, `com.sec.android.*security*`,
    Knox Guard, Device Care's security parts, `secure_storage`, `tima`).
  - Never load kernel modules (`insmod`, `modprobe`) or write to kernel memory
    (`/dev/mem`, `/dev/kmem`, `/proc/kcore`): Samsung's kernel protection (RKP,
    DEFEX) watches the kernel, and only the root tool goes there.
- Never touch the root tool's own device-level settings: Samsung's vault or
  download-mode bytes (what DirtyFrag's Recovery Writer changes), the tool's
  autorun, or its files. Those belong to the owner and the tool; no module
  has a reason to change them.

### 2. Never break root

Root on these devices lives only until the next reboot, and the root tool, its
KernelSU and the Zygisk/LSPosed stack are what keep it. A module must never
get in their way.

- **Never reboot, soft-reboot or shut down** (`reboot`, `svc power reboot`,
  `setprop sys.powerctl`, `ksud ... soft-reboot`, killing `zygote` or
  `system_server`). A reboot drops root until the tool runs again.
- Never touch the root stack's files or apps: `/data/adb/ksu`, `/data/adb/ksud`,
  `/data/adb/metamodule`, other modules' folders under `/data/adb/modules`, the
  KernelSU manager, NeoZygisk, Vector and its manager, or the root tool
  (DirtyFrag, `df.root`). No LSPosed module scopes or hooks any of them.
- Never change SELinux (`setenforce`, `/sys/fs/selinux`). Add only the
  rules a module needs, in `sepolicy.rule`, and never rules that deny.
- Never remove, replace or wrap `su`, `ksud`, `magisk` or `busybox`, and never
  change `PATH` for other processes.
- Never crash what the root stack runs inside: a module's scripts exit 0 on
  any error (log it and stop), and an LSPosed hook catches everything it
  throws so a failed hook can't take an app, System UI or system_server down.
- Nothing may block boot: no waiting loops in blocking stages
  (`late-load.sh`, `post-fs-data.sh`, `post-mount.sh`), which KernelSU now
  times out.

### 3. Don't assume when root starts, or which framework is running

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

### 4. LSPosed modules: plan for late hooking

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

### 5. Be able to recover without root

- A module must do nothing harmful if root never arrives (the exploit fails,
  or the user doesn't run it).
- Disabling a module from the root manager app (or with a `disable` file)
  must be enough to undo it. Nothing should need a reflash.

### 6. CI enforces these rules

Every root module's build workflow fails the build when a module's files
contain any of: partition or block-device writes (`dd`, `/dev/block`,
`remount`, `blockdev`), the Knox and verified-boot props and security areas in
rule 1, `insmod` / `modprobe` / `/dev/mem` / `/dev/kmem`, any reboot or
power command, `setenforce` or writes to `/sys/fs/selinux`, paths into the root
stack in rule 2, `initrc/` or `preinit/`, or a `module.prop` without `id`,
`name`, `version`, `versionCode`, `author` and `description`. Shell scripts
pass `shellcheck`, and LSPosed APKs hold no permissions. A module that needs
an exception doesn't get one: it gets rethought.

## Layout

Each module lives in its own subfolder:

```
root/
  <lsposed-module>/   Android app project (Xposed API)
  <root-module>/      module.prop, service.sh, system/, ...
```

Each module's own README should say which root frameworks, Android versions
and brands it has been tested on.

## Every LSPosed module is built the same way

Copy an existing module (`allow-screenshots/` is the smallest) and change only
the names. A new module that looks different from the others is wrong, however
well it works. CI checks the parts marked ✓.

- **Name:** short and plain, what it does in two or three words: folder
  `mac-changer`, label `MAC Changer`. No brand or tech prefixes (not
  `wifi-mac-changer`, not "Wi-Fi MAC Changer"), no version or "module" in it.
- **Ids:** package and `applicationId` `app.root.<name without dashes>`; the
  entry class's name (`MacChanger`) is also its log tag.
- **One Gradle project, no `app/` folder** ✓: `.gitignore`, `README.md`,
  `build.gradle`, `proguard-rules.pro`, `settings.gradle` and `src/main/` at the
  module's top level. Java in one package, `src/main/java/app/root/<name>/`.
- **Manifest** ✓: only `<application>` with `android:label` written inline,
  `android:description="@android:string/unknownName"` (no summary text in
  Vector) and `tools:ignore="MissingApplicationIcon"`. No icon, no `res/`
  folder, no strings, no activities, no permissions.
- **`META-INF/xposed/`** ✓: `java_init.list` (the entry class),
  `scope.list`, and a `module.prop` of exactly `minApiVersion=101`,
  `targetApiVersion=102`, `staticScope=true`.
- **`build.gradle`:** the same as the other modules: the same Android Gradle
  plugin and `io.github.libxposed:api` versions, R8 with `minifyEnabled` and
  `shrinkResources`, signed with `signingConfigs.debug` (the repo's shared
  key), `vcsInfo.include false`, `dependenciesInfo.includeInApk false`,
  `enableKotlin = false`. The only dependency is the `compileOnly` libxposed API.
  When one module moves to a newer version, all of them do.
- **No unit tests or extra tooling:** nothing beyond what the other modules
  have.
- **Workflow:** `.github/workflows/<name>.yml`, a copy of another module's with
  the names changed: `Build <name>`, root rules, build, no-permissions check,
  and a release `<name>-<version>-<build>` holding `<name>.apk`. Add it to
  `cleanup.yml`.
- **Version:** `versionName` is two numbers (`'1.2'`); bump it and
  `versionCode` with each change.
- **README:** the same sections as the others, kept short: a title and a
  paragraph starting "Vector (LSPosed) module.", **Install** (from the
  releases, scope, soft reboot after root arrives), **What it changes** (one
  table row per hook: hook, where, why), **Not covered**, **Tested on**. No
  module list in this file or the top-level README.
- **Commits:** `<name>: what changed`, lowercase after the colon.
