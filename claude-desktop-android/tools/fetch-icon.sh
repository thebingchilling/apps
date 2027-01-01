#!/usr/bin/env bash
# Takes Claude's icon out of Anthropic's own package and shapes it for Android launchers. The result is not kept in this
# repository. usage: fetch-icon.sh [icon.png]   (without a file it downloads the current package)
set -euo pipefail
cd "$(dirname "$0")/.."; work=$(mktemp -d); trap 'rm -rf "$work"' EXIT; icon=${1:-}
if [ -z "$icon" ]; then
  repo=https://downloads.claude.ai/claude-desktop/apt/stable; curl -fsS --retry 3 -o "$work/list" "$repo/dists/stable/main/binary-amd64/Packages"
  read -r path sum < <(awk '/^Version: /{v=$2} /^Filename: /{f=$2} /^SHA256: /{s=$2} /^$/{if(f)print v,f,s; f=""} END{if(f)print v,f,s}' "$work/list" | sort -V | tail -1 | cut -d' ' -f2-)
  curl -fsS --retry 3 -o "$work/c.deb" "$repo/$path"; echo "$sum  $work/c.deb" | sha256sum -c --quiet
  dpkg-deb --fsys-tarfile "$work/c.deb" | tar -xO ./usr/lib/claude-desktop/resources/icon.png > "$work/icon.png"; icon=$work/icon.png
fi
o=app/src/icon/res; rm -rf app/src/icon; mkdir -p $o/mipmap-xxxhdpi $o/mipmap-anydpi-v26
python3 -I - "$icon" $o/mipmap-xxxhdpi <<'P'
import sys
from PIL import Image
i = Image.open(sys.argv[1]).convert('RGBA'); w, h = i.size; full, mid = 432, 288; off = (full - mid) // 2  # launchers show about the middle two thirds
# The icon's background runs from top to bottom only. Carry each row's colour out to the edges, behind the rounded corners.
row = lambda y: i.getpixel((w // 2 if y < h * .1 or y > h * .9 else w // 100, min(max(y, 3), h - 4)))[:3]
bg = Image.new('RGB', (full, full))
for y in range(full): bg.paste(row(int((y - off) * h / mid)), (0, y, full, y + 1))
fg = Image.new('RGBA', (full, full)); fg.paste(i.resize((mid, mid), Image.LANCZOS), (off, off))
bg.save(sys.argv[2] + '/claude_bg.png'); fg.save(sys.argv[2] + '/claude_fg.png')
P
echo '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@mipmap/claude_bg"/><foreground android:drawable="@mipmap/claude_fg"/></adaptive-icon>' > $o/mipmap-anydpi-v26/ic_launcher.xml
ls -la $o/*
