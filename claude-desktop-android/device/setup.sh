#!/bin/bash
# Runs inside the Ubuntu environment on the phone. usage: setup.sh install | update | slim
# Prints "STEP <text>" for the app's progress screen.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive LC_ALL=C.UTF-8 HOME=/root
arch=$(dpkg --print-architecture); node_v=24.24.0; root=/opt/claude; mkdir -p "$root/versions" "$root/dl"
FPR=31DDDE24DDFAB679F42D7BD2BAA929FF1A7ECACE
apt_() { apt-get -q -o Dpkg::Use-Pty=0 -o Acquire::Retries=3 -o APT::Sandbox::User=root "$@"; }
# Leave out what a phone never needs: manuals, translations and apt's own caches.
lean() {
  printf 'path-exclude /usr/share/%s/*\n' man locale info doc > /etc/dpkg/dpkg.cfg.d/cda-lean; echo 'path-include /usr/share/doc/*/copyright' >> /etc/dpkg/dpkg.cfg.d/cda-lean
  printf 'Dir::Cache::pkgcache "";\nDir::Cache::srcpkgcache "";\nAcquire::Languages "none";\n' > /etc/apt/apt.conf.d/99cda-lean
}
# One version: the bundled pages only business setups open, V8 caches made for Electron, and files stored twice.
lean_version() {
  rm -rf "$1/resources/ion-dist.asar" "$1/resources/app.asar/compile-cache"
  local r="$1/resources"
  if [ -d "$r/app.asar.unpacked" ] && [ ! -L "$r/app.asar.unpacked" ] && (cd "$r/app.asar.unpacked" && find . ! -type d -print0 | while IFS= read -r -d '' f; do cmp -s "$f" "../app.asar/$f" || exit 1; done); then
    rm -rf "$r/app.asar.unpacked"; ln -s app.asar "$r/app.asar.unpacked"   # only when every file is there twice
  fi
}
slim() {
  lean; for v in "$root"/versions/*/; do [ -d "$v" ] && lean_version "${v%/}"; done
  rm -rf /opt/node/include /opt/node/share /usr/share/man/* /usr/share/locale/* /usr/share/info/* /var/cache/apt/*.bin /var/cache/apt/archives/*.deb; find /usr/share/doc -type f ! -name copyright -delete
  find /var/lib/apt/lists -type f ! -name '*claude*' ! -name lock -delete   # "apt update" brings these back when wanted
  touch /opt/cda-slim-1
}
base() {
  lean
  echo "STEP Installing git and system libraries"
  rm -f /usr/sbin/policy-rc.d; printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d; chmod +x /usr/sbin/policy-rc.d
  dpkg --configure -a || true; apt_ update; apt_ install -y -f || true   # finish anything an interrupted setup left half done
  apt_ install -y --no-install-recommends ca-certificates curl git gnupg less openssh-client ripgrep xz-utils procps libpipewire-0.3-0t64 libstdc++6; apt_ clean
  echo "STEP Installing Node $node_v"
  case $arch in arm64) n=arm64 sum=1d72b6c0f94bed300f455af7a57c373b1b899cf6768c51176b336a200db5de31;; amd64) n=x64 sum=e18f625c59096773a08eabc889e41a9b44a265478ca3ad36441b66f8216dde17;; *) echo "unsupported: $arch"; exit 1;; esac
  curl -fsSL --retry 3 -o /tmp/node.tar.xz "https://nodejs.org/dist/v$node_v/node-v$node_v-linux-$n.tar.xz"
  echo "$sum  /tmp/node.tar.xz" | sha256sum -c --quiet; rm -rf /opt/node; mkdir -p /opt/node
  tar -xJf /tmp/node.tar.xz -C /opt/node --strip-components=1 --no-same-owner --exclude='*/include' --exclude='*/share'; rm /tmp/node.tar.xz
  for b in node npm npx; do ln -sf "/opt/node/bin/$b" "/usr/local/bin/$b"; done
  # Trust exactly one key: the one shipped in this app, checked again by fingerprint.
  got=$(gpg --show-keys --with-colons /opt/cda/anthropic.asc | awk -F: '/^fpr/{print $10; exit}'); [ "$got" = "$FPR" ] || { echo "signing key mismatch"; exit 1; }
  cp /opt/cda/anthropic.asc /usr/share/keyrings/claude-desktop-archive-keyring.asc
  echo "deb [arch=$arch signed-by=/usr/share/keyrings/claude-desktop-archive-keyring.asc] https://downloads.claude.ai/claude-desktop/apt/stable stable main" > /etc/apt/sources.list.d/claude-desktop.list
  touch /opt/cda-base-1
}
claude() {
  echo "STEP Checking Anthropic for the latest Claude Desktop"
  apt_ update -o Dir::Etc::sourcelist=sources.list.d/claude-desktop.list -o Dir::Etc::sourceparts=- -o APT::Get::List-Cleanup=0
  v=$(apt-cache policy claude-desktop | awk '/Candidate:/{print $2}'); [[ "$v" =~ ^[0-9][0-9A-Za-z.+~-]*$ ]] || { echo "no version found"; exit 1; }
  if [ -e "$root/versions/$v/.complete" ]; then echo "STEP Claude Desktop $v is up to date"; return; fi
  if [ -e "$root/bad-$v" ]; then echo "STEP Skipping $v: it did not start on this phone"; return; fi
  echo "STEP Downloading Claude Desktop $v"; cd "$root/dl"; rm -f ./*.deb
  apt_ download claude-desktop   # apt checks the repository signature and this file's checksum
  deb=$(ls ./*.deb); t="$root/versions/.tmp"; rm -rf "$t"; mkdir -p "$t"
  echo "STEP Unpacking Claude Desktop $v"; r=./usr/lib/claude-desktop
  # Only what the main process reads; not Electron itself or the Cowork VM pieces.
  dpkg-deb --fsys-tarfile "$deb" | tar -x -C "$t" --strip-components=4 --no-same-owner --exclude='*/smol-bin.*' --exclude='*/virtiofsd' --exclude='*/ion-dist.asar' "$r/resources"
  dpkg-deb --fsys-tarfile "$deb" | tar -xO "$r/claude-desktop" | grep -aoE '(Electron|Chrome)/[0-9]+\.[0-9]+\.[0-9]+(\.[0-9]+)?' | sort -u > "$t/runtime" || true
  mv "$t/resources/app.asar" "$t/app.asar.file"
  /opt/node/bin/node /opt/cda/unasar.js "$t/app.asar.file" "$t/resources/app.asar.unpacked" "$t/resources/app.asar"; rm "$t/app.asar.file" ./*.deb; lean_version "$t"
  touch "$t/.complete"; rm -rf "$root/versions/$v"; mv "$t" "$root/versions/$v"; ln -sfn "versions/$v" "$root/next"
  if [ "${1:-}" = prime ]; then echo "STEP Preparing Claude Desktop $v"; /opt/node/bin/node /opt/cda/runtime/prime.js "$root/versions/$v/resources" || true; fi
  echo "STEP Claude Desktop $v is ready"
}
case "${1:-}" in install) [ -e /opt/cda-base-1 ] || base; claude; slim;; update) claude prime;; slim) slim;; *) echo "usage: setup.sh install|update|slim"; exit 2;; esac
