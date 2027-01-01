#!/usr/bin/env bash
# Termux's glibc (LGPL-2.1, made for Android's rules) pointed at this app's folder, and our programs from /native, as APK libraries.
set -euo pipefail
cd "$(dirname "$0")/.."; base=https://packages.termux.dev/apt/termux-glibc; work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
one() { # abi path sha256 compiler loader
  local d="$work/$1" o="app/src/main/jniLibs/$1"; mkdir -p "$d" "$o"; curl -fsS --retry 3 -o "$d/g.deb" "$base/$2"; echo "$3  $d/g.deb" | sha256sum -c --quiet
  dpkg-deb --fsys-tarfile "$d/g.deb" | tar -x -C "$d" --wildcards '*/glibc/lib/*.so*'; local lib; lib=$(find "$d" -type d -path '*/glibc/lib' | head -1)
  for f in "$5" libc.so.6 libm.so.6 libdl.so.2 libpthread.so.0 librt.so.1 libutil.so.1 libresolv.so.2 libnss_dns.so.2 libnss_files.so.2 libanl.so.1; do
    python3 - "$(readlink -f "$lib/$f")" "$o/libg-$f.so" <<'P'
import sys
old, new = b"/data/data/com.termux/files/usr/glibc", b"/data/data/dev.deskcompat/files/g"
b = open(sys.argv[1], "rb").read(); open(sys.argv[2], "wb").write(b.replace(old, new + b"/" * (len(old) - len(new))))
P
  done
  local w="-Wall -Wno-misleading-indentation -Wno-nonnull-compare -Wno-nonnull -Wno-unused-value -Wno-return-local-addr"
  "$4" -O2 $w -s -fPIC -shared -fvisibility=hidden -o "$o/libcda-direct.so" native/direct.c -ldl
  "$4" -O2 $w -s -static -o "$o/libcda-client.so" native/run.c; "$4" -O2 $w -s -DSERVER -o "$o/libcda-server.so" native/run.c; "$4" -O2 $w -s -o "$o/libcda-run.so" native/run.c
  chmod 755 "$o"/libg-* "$o"/libcda-*; }
one arm64-v8a pool/stable/g/glibc/glibc_2.44_aarch64.deb 5392d254e84c436e96783bcb6ffffe429d6b24c7ad00490f23f06f66c4769fb6 aarch64-linux-gnu-gcc ld-linux-aarch64.so.1
one x86_64 pool/stable/g/glibc/glibc_2.44_x86_64.deb d5b59a9b4612ee7d3dcf905dcda752abcee1777d475b5cfbc40e04dbe461344e x86_64-linux-gnu-gcc ld-linux-x86-64.so.2
ls -la app/src/main/jniLibs/*/lib{g-,cda-}*
