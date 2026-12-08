# root

LSPosed (Xposed API) modules and KernelSU modules.

## Target environment

| | |
| --- | --- |
| Device | Samsung, **One UI 8.5**, bootloader **locked** (model: TBD) |
| Root | **dfroot**: temp root that starts **KernelSU**, run automatically at every boot |
| Hooking | KernelSU + **Zygisk** → **LSPosed** |

Root comes from an exploit, not a patched boot image. It's gone each time the
device powers off, and comes back when dfroot runs again on the next boot.

## Rules for modules in this folder

### 1. Never trip the locked-bootloader checks (D2 error)

The bootloader is locked, so verified boot still checks the protected
partitions. Changing them can leave the device unable to boot (the D2
error), and with a locked bootloader you can't easily flash your way out.

- **Never write to a block device or partition** (`boot`, `init_boot`,
  `vendor_boot`, `system`, `vendor`, `product`, `odm`, `vbmeta`, `efs`,
  `persist`, `/dev/block/*`, ...). No `dd`, no `mount -o rw,remount`.
- Change system files **only through KernelSU's runtime mounts**, using the
  module's `system/` folder, which is mounted fresh each boot and never
  written to the real partitions.
- Keep all state in `/data` (module dir or `/data/adb/...`).
- Don't change Samsung security props or services (Knox, warranty bit,
  `ro.boot.*` verified-boot props) unless that's what the module is for and
  it has been tested.

### 2. Root arrives late in boot

dfroot only runs once Android is already up, so KernelSU's early boot stages
may happen before root exists.

- Put startup work in `service.sh` / `boot-completed.sh`, not
  `post-fs-data.sh`, until it's confirmed which stages run under dfroot.
- Scripts must be safe to run more than once, and must cope with the system
  already being fully booted.
- Apps that started before Zygisk/LSPosed came up aren't hooked until they
  restart. LSPosed modules should allow for that (for example, scope to apps
  that can be force-stopped, or tell the user to restart the app).

### 3. Be able to recover without root

If a module breaks boot, it must still be possible to recover with a locked
bootloader:

- Modules should do nothing harmful if root never arrives (for example, if
  dfroot fails).
- Prefer a quick way to disable a module (KernelSU manager toggle, or a
  `disable` file) over anything that needs a reflash.

## Layout

Each module lives in its own subfolder:

```
root/
  <lsposed-module>/   Android app project (Xposed API)
  <ksu-module>/       module.prop, service.sh, system/, ...
```
