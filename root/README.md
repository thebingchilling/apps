# root

LSPosed (Xposed API) modules and root modules.

**Target: temp root.** These are built for devices that are rooted only
temporarily (root is lost on reboot), so modules must not assume a
permanently installed root manager, persistent `post-fs-data`/`service.d`
boot scripts, or a modified boot image.

Each module lives in its own subfolder.
