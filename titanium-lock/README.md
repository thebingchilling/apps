# titanium-lock

Adds a passcode screen to the official
[Titanium Browser](https://github.com/jqssun/android-titanium-browser). It
doesn't need root or a system screen lock.

It doesn't compile Chromium. `build.sh` takes the official APK, adds one small
code file and one manifest entry, and signs it again. The lock only uses
Android's public features, not Titanium's own code, so new Titanium versions
shouldn't normally break it.

## Updating

1. On GitHub, open **Actions > Titanium with lock > Run workflow**.
2. When it finishes, install the APK from **Releases** over the old one.

Aim for about once a month, because old browsers miss security fixes. Your
passcode and browser data stay.

**First install:** Android won't install this over official Titanium, because
the signing key is different. Export your bookmarks and passwords, then
uninstall the official app. Uninstalling erases its data.

## What it does

- Asks for a passcode of at least 6 characters on first start.
- Locks on every fresh start, when the screen turns off, and after a minute in
  the background.
- After 5 wrong attempts in a row, makes you wait: 30 seconds, then doubling up
  to an hour. Restarting the app or phone doesn't skip the wait.
- Keeps pages out of the recent-apps preview.

If you forget the passcode, the only way in is to clear Titanium's data.

## What it doesn't do

- It doesn't encrypt anything. It won't stop root, forensic tools, or anyone who
  can read the app's files.
- Downloads, notifications and synced data are outside the lock.
- **The signing key is public.** `debug.keystore` is in this repo, so anyone
  can sign an APK that your phone accepts as an update to this one, and that
  could read your browser data. Only install APKs from this repo's Releases.

## Building it yourself

Needs a JDK, Python 3, `zip`, and an Android SDK with build tools 35 or newer.

```bash
ANDROID_HOME=~/Android/Sdk ./build.sh titanium.apk titanium-lock.apk
```

`test/run.sh` tests the passcode code. `test/emulator.sh` tries to get past the
lock on an emulator, and runs on GitHub whenever the lock changes.
