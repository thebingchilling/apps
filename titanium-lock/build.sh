#!/bin/bash
# usage: ANDROID_HOME=... ./build.sh titanium.apk output.apk
set -euo pipefail
[ $# = 2 ] || { echo "usage: $0 titanium.apk output.apk" >&2; exit 2; }
in=$(realpath "$1") out=$(realpath -m "$2")
here=$(dirname "$(realpath "$0")")
package=app.titaniumlock
label="Titanium Lock"
provider=io.github.titaniumlock.LockProvider
keystore=$here/../.github/signing/debug.keystore

tools=$(ls -d "$ANDROID_HOME"/build-tools/* | grep -E '/[0-9.]+$' | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-* | grep -E 'android-[0-9.]+$' | sort -V | tail -1)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail() { echo "::error::$*" >&2; exit 1; }

echo "== Compiling the lock"
mkdir "$work/classes" "$work/files"
javac --release 11 -Xlint:-options,-deprecation -cp "$platform/android.jar" \
  -d "$work/classes" "$here"/src/io/github/titaniumlock/*.java
"$tools/d8" --release --min-api 33 --lib "$platform/android.jar" --output "$work" \
  $(find "$work/classes" -name "*.class")

echo "== Adding it to Titanium"
last=$(unzip -Z1 "$in" | sed -nE 's/^classes([0-9]*)\.dex$/\1/p' | sed 's/^$/1/' | sort -n | tail -1)
dex=classes$((last + 1)).dex
mv "$work/classes.dex" "$work/files/$dex"
python3 "$here/tools/patch_apk.py" "$in" "$work/files" "$package" "$label" "$provider"
cp "$in" "$work/app.apk"
zip -qd "$work/app.apk" 'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/*.EC' 'META-INF/MANIFEST.MF' || [ $? = 12 ]
(cd "$work/files" && zip -qrDX0 "$work/app.apk" .)

echo "== Signing"
"$tools/zipalign" -P 16 4 "$work/app.apk" "$work/aligned.apk"
"$tools/apksigner" sign --alignment-preserved true --ks "$keystore" --ks-pass pass:android \
  --ks-key-alias androiddebugkey --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"

echo "== Checking"
"$tools/apksigner" verify "$work/signed.apk"
"$tools/zipalign" -c -P 16 4 "$work/signed.apk" || fail "bad alignment"
"$tools/aapt2" dump badging "$work/signed.apk" > "$work/badging.txt"
grep -q "^package: name='$package' " "$work/badging.txt" || fail "package not renamed"
grep -q "^application-label:'$label'" "$work/badging.txt" || fail "app not renamed"
"$tools/aapt2" dump xmltree --file AndroidManifest.xml "$work/signed.apk" > "$work/manifest.txt"
grep -q "\"$provider\"" "$work/manifest.txt" || fail "lock missing from the manifest"
# Android refuses the install if the real Titanium already owns one of these names.
python3 - "$work/manifest.txt" "$package" <<'PY' || fail "would clash with the real Titanium"
import re, sys
tag, clashes = None, []
for line in open(sys.argv[1]):
    if m := re.match(r"\s*E: (\S+)", line):
        tag = m[1]
    m = re.search(r'android:(name|authorities)\(\w+\)="([^"]*)"', line)
    if m and (m[1] == "authorities" or tag == "permission"):
        clashes += [n for n in m[2].split(";") if not (n + ".").startswith(sys.argv[2] + ".")]
sys.exit(f"{clashes}" if clashes else 0)
PY
mv "$work/signed.apk" "$out"
echo "Done: $out"
