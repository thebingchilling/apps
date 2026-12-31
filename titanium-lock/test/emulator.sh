#!/bin/bash
# Drives a locked APK on the connected emulator, and tries to get past the lock.
# usage: test/emulator.sh app.apk screenshot-folder
set -uo pipefail
apk=$1 shots=$2
pkg=io.github.jqssun.helium
mkdir -p "$shots"
step=0

screen() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb exec-out cat /sdcard/ui.xml 2>/dev/null
}
fail() {
  echo "FAILED: $1"
  screen > "$shots/failed.xml"
  adb exec-out screencap -p > "$shots/failed.png"
  adb logcat -d > "$shots/logcat.txt"
  grep -E 'FATAL|AndroidRuntime|titaniumlock' "$shots/logcat.txt" | tail -40
  exit 1
}
expect() { # text, what it proves
  for _ in $(seq 20); do
    if screen | grep -qF "$1"; then
      step=$((step + 1))
      adb exec-out screencap -p > "$shots/$step.png"
      echo "ok: $2"
      return
    fi
    sleep 2
  done
  fail "$2 (never saw \"$1\")"
}
expect_unlocked() {
  for _ in $(seq 20); do
    ui=$(screen)
    if grep -q "package=\"$pkg\"" <<< "$ui" && ! grep -qE 'Titanium is locked|asscode' <<< "$ui"; then
      step=$((step + 1))
      adb exec-out screencap -p > "$shots/$step.png"
      echo "ok: $1"
      return
    fi
    sleep 2
  done
  fail "$1"
}
enter() { adb shell input text "$1"; sleep 1; adb shell input keyevent ENTER; }
launch() { adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; }
wake() { adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard; }

adb install -r "$apk" || fail "install"
adb logcat -c
launch
expect "Set a passcode" "first start asks for a passcode"
enter 123
expect "Use at least 6 characters" "short passcode refused"
adb shell input keyevent --longpress DEL DEL DEL DEL
enter secret99
expect "Confirm passcode" "asks to confirm"
enter secret99
expect_unlocked "Titanium opens after setup"

adb shell input keyevent SLEEP; sleep 2; wake; launch
expect "Titanium is locked" "screen-off locks"
enter wrong999
expect "Wrong passcode" "wrong passcode refused"
adb shell input keyevent BACK; sleep 2; launch
expect "Titanium is locked" "back doesn't get past the lock"
adb shell am start -a android.intent.action.VIEW -d https://example.com -p $pkg > /dev/null
expect "Titanium is locked" "a link from another app doesn't get past the lock"
enter secret99
expect_unlocked "right passcode opens Titanium"

adb shell am force-stop $pkg; launch
expect "Titanium is locked" "a restart locks"
enter secret99
expect_unlocked "passcode still works after a restart"

adb shell input keyevent HOME; sleep 65; launch
expect "Titanium is locked" "a minute in the background locks"

adb install -r "$apk" > /dev/null || fail "reinstall"
launch
expect "Titanium is locked" "passcode survives installing over the top"
for _ in 1 2 3 4 5; do enter wrong999; sleep 3; done
expect "Too many wrong attempts" "repeated wrong attempts are delayed"
adb shell am force-stop $pkg; launch
expect "Too many wrong attempts" "a restart doesn't skip the delay"
echo "All emulator checks passed"
