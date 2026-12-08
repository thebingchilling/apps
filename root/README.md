# root

LSPosed (Xposed API) modules and root modules.

## Target environment

- **Root:** temp root via an exploit. It gives a root shell that is lost on
  every reboot.
- **Hooking:** Zygisk + LSPosed, started again after root is gained each boot.
- **Device:** one specific device (model and Android version: TBD).

## Rules for modules in this folder

Because root goes away at reboot:

- Don't rely on boot-time hooks (`post-fs-data.sh`, `service.sh`,
  `/data/adb/service.d`). Nothing runs until the exploit has been run again.
- Every root module needs a start script that is safe to run more than once
  and can be run straight from the root shell after the exploit.
- Don't modify the boot image or `/system` permanently. Use overlays/bind
  mounts that are set up again each session.
- LSPosed modules only load once Zygisk/LSPosed is running, so apps started
  before that are not hooked until they restart.

Each module lives in its own subfolder.
