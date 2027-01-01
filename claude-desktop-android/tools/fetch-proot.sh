#!/usr/bin/env bash
# Fetches Termux's proot (GPL-2.0, https://github.com/termux/proot) and its two libraries, pinned by
# checksum, and lays them out as APK native libraries, the one place Android always lets apps execute from.
set -euo pipefail
cd "$(dirname "$0")/.."; base=https://packages.termux.dev/apt/termux-main; work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
get() { # abi path sha256
  local d="$work/$1/$(basename "$2" .deb)"; mkdir -p "$d"; curl -fsS --retry 3 -o "$d/p.deb" "$base/$2"; echo "$3  $d/p.deb" | sha256sum -c --quiet
  dpkg-deb -x "$d/p.deb" "$work/$1/root"; }
get arm64-v8a pool/main/p/proot/proot_5.1.107.107_aarch64.deb 5436ecca1fa271ec1dfb8e48dd5df9bd2a6eba4e29c7f5066a07bddc7906beb3
get arm64-v8a pool/main/libt/libtalloc/libtalloc_2.6.0_aarch64.deb 9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d
get arm64-v8a pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb 0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6
get x86_64 pool/main/p/proot/proot_5.1.107.107_x86_64.deb 0a50677953d87827cd24dc7c049496dc5fdd823656096cac74630b2a7ca32f93
get x86_64 pool/main/libt/libtalloc/libtalloc_2.6.0_x86_64.deb 55769ac31bb6ff4ac4ef3df9e12d4d78a48ac788047d3b45581bdcf577c93fff
get x86_64 pool/main/liba/libandroid-shmem/libandroid-shmem_0.7_x86_64.deb ffa9e4c87467b158b148d0ff92dda796aa038276c2075af3269cdcdb06f25797
for abi in arm64-v8a x86_64; do
  u="$work/$abi/root/data/data/com.termux/files/usr"; o="app/src/main/jniLibs/$abi"; mkdir -p "$o"
  install -m755 "$u/bin/proot" "$o/libproot.so"; install -m755 "$u/libexec/proot/loader" "$o/libproot-loader.so"
  install -m755 "$(readlink -f "$u/lib/libtalloc.so.2")" "$o/libtalloc.so"; install -m755 "$u/lib/libandroid-shmem.so" "$o/libandroid-shmem.so"
  # Android only unpacks lib*.so names, so drop the version suffix.
  patchelf --set-soname libtalloc.so "$o/libtalloc.so"; patchelf --replace-needed libtalloc.so.2 libtalloc.so --remove-rpath "$o/libproot.so"
done
ls -la app/src/main/jniLibs/*
