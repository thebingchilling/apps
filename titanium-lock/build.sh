#!/bin/bash
# Adds the lock to an official Titanium APK and signs it with the debug key.
# usage: ANDROID_HOME=... ./build.sh titanium.apk output.apk
set -euo pipefail
[ $# = 2 ] || { echo "usage: $0 titanium.apk output.apk" >&2; exit 2; }
in=$(realpath "$1") out=$(realpath -m "$2")
here=$(dirname "$(realpath "$0")")
package=io.github.jqssun.helium
provider=io.github.titaniumlock.LockProvider

tools=$(ls -d "$ANDROID_HOME"/build-tools/* | grep -E '/[0-9.]+$' | sort -V | tail -1)
platform=$(ls -d "$ANDROID_HOME"/platforms/android-* | grep -E 'android-[0-9.]+$' | sort -V | tail -1)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fail() { echo "error: $*" >&2; exit 1; }

"$tools/aapt2" dump badging "$in" > "$work/before.txt"
grep -q "^package: name='$package' " "$work/before.txt" || fail "this isn't Titanium"

echo "== Compiling the lock"
mkdir "$work/classes" "$work/dex"
javac --release 11 -Xlint:-options,-deprecation -cp "$platform/android.jar" \
  -d "$work/classes" "$here"/src/io/github/titaniumlock/*.java
"$tools/d8" --release --min-api 29 --lib "$platform/android.jar" --output "$work/dex" \
  $(find "$work/classes" -name "*.class")

echo "== Adding it to Titanium"
cp "$in" "$work/app.apk"
last=$(unzip -Z1 "$in" | sed -nE 's/^classes([0-9]*)\.dex$/\1/p' | sed 's/^$/1/' | sort -n | tail -1)
dex=classes$((last + 1)).dex
mv "$work/dex/classes.dex" "$work/$dex"
unzip -p "$in" AndroidManifest.xml > "$work/original.xml"
python3 "$here/tools/patch_manifest.py" \
  "$work/original.xml" "$work/AndroidManifest.xml" "$provider" .titaniumlock
(cd "$work"
 zip -qd app.apk 'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/*.EC' 'META-INF/MANIFEST.MF' || [ $? = 12 ]
 zip -qX app.apk AndroidManifest.xml
 zip -qX0 app.apk "$dex")

echo "== Aligning and signing"
"$tools/zipalign" -P 16 4 "$work/app.apk" "$work/aligned.apk"
"$tools/apksigner" sign --alignment-preserved true --ks "$here/debug.keystore" \
  --ks-pass pass:android --ks-key-alias titanium-lock --v4-signing-enabled false \
  --out "$work/signed.apk" "$work/aligned.apk"

echo "== Checking"
"$tools/apksigner" verify --print-certs "$work/signed.apk" > "$work/cert.txt"
want=$(keytool -exportcert -keystore "$here/debug.keystore" -storepass android \
  -alias titanium-lock 2>/dev/null | sha256sum | cut -d' ' -f1)
grep -q "$want" "$work/cert.txt" || fail "signed with the wrong key"
"$tools/zipalign" -c -P 16 4 "$work/signed.apk" || fail "bad alignment"
"$tools/aapt2" dump badging "$work/signed.apk" > "$work/after.txt"
diff "$work/before.txt" "$work/after.txt" || fail "app details changed"
"$tools/aapt2" dump xmltree --file AndroidManifest.xml "$work/signed.apk" > "$work/manifest.txt"
[ "$(grep -c "\"$provider\"" "$work/manifest.txt")" = 1 ] || fail "lock missing from manifest"
unzip -p "$work/signed.apk" "$dex" | cmp - "$work/$dex" || fail "lock code missing"
# Apart from the lock and the signature, every file must still be Titanium's.
python3 - "$in" "$work/signed.apk" "$dex" <<'PY' || fail "other files changed"
import sys, zipfile
def contents(path):
    return {i.filename: (i.CRC, i.file_size, i.compress_type) for i in zipfile.ZipFile(path).infolist()
            if not (i.filename.startswith("META-INF/") and i.filename.endswith((".SF", ".RSA", ".EC", ".MF")))}
before, after = contents(sys.argv[1]), contents(sys.argv[2])
changed = {n for n in before.keys() | after.keys() if before.get(n) != after.get(n)}
sys.exit(changed != {"AndroidManifest.xml", sys.argv[3]} and f"unexpected changes: {changed}")
PY
mv "$work/signed.apk" "$out"
echo "Done: $out"
