# titanium-lock

The official [Titanium Browser](https://github.com/jqssun/android-titanium-browser)
with its own passcode lock. It installs as a separate app, **Titanium Lock**
(`app.titaniumlock`), next to the real Titanium. It doesn't need root or a
system screen lock.

It doesn't compile Chromium. `build.sh` takes the official APK, renames it, adds
one small code file and one manifest entry, and signs it again. The lock only
uses Android's public features, not Titanium's own code, so new Titanium
versions shouldn't normally break it.

## Updating

1. On GitHub, open **Actions > Build titanium-lock > Run workflow**.
2. When it finishes, install the APK from **Releases** over the old one.

Aim for about once a month, because old browsers miss security fixes. Your
passcode and browser data stay. Nothing is shared with the real Titanium, so
this copy starts out empty.

## What it does

Needs Android 13 or newer.

- Asks for a passcode of at least 6 digits on first start, using the phone's number
  keyboard.
- Follows the device's Material 3 colours and light or dark theme.
- Locks on every fresh start, when the screen turns off, and as soon as you leave
  the app, including for a file picker or share screen.
- After 5 wrong attempts in a row, makes you wait: 30 seconds, then doubling up
  to an hour. Restarting the app or phone doesn't skip the wait.
- Keeps pages out of the recent-apps preview.

If you forget the passcode, the only way in is to clear Titanium's data.

## What it doesn't do

- It doesn't encrypt anything. It won't stop root, forensic tools, or anyone who
  can read the app's files.
- Downloads, notifications and synced data are outside the lock.
- **The signing key is public** (`.github/signing/debug.keystore`), so anyone can
  sign an APK that your phone accepts as an update to this one, and that could
  read your browser data. Only install APKs from this repo's Releases.

## Rules

- Keep the lock on Android's public features. Titanium's own class names change
  between versions.
- If the build finds the old package name somewhere new, teach
  `tools/patch_apk.py` about it. Don't skip the check: it's what stops this app
  clashing with the real Titanium.
- `test/run.sh` tests the passcode code. Everything else is tested on the phone.
