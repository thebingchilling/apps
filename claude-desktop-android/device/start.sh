#!/bin/bash
# Starts Claude Desktop, moving to a new version only if it proves itself, else going back.
set -uo pipefail
root=/opt/claude; cd "$root"
# Android can kill us at any moment, so settle the last run first: proven good, or one more failed try.
if [ -L trying ]; then
  if [ -e healthy ]; then rm -f trying tries
  else
    echo x >> tries
    if [ "$(wc -l < tries)" -ge 3 ] && [ -L previous ] && [ "$(readlink previous)" != "$(readlink current)" ]; then
      bad=$(readlink current); touch "bad-${bad#versions/}"; ln -sfn "$(readlink previous)" current; rm -f trying tries; echo "STEP Went back from ${bad#versions/}, which did not start"
    fi
  fi
fi
rm -f healthy
if [ -L next ]; then
  n=$(readlink next)
  if [ -L current ] && [ "$(readlink current)" != "$n" ]; then ln -sfn "$(readlink current)" previous; fi
  ln -sfn "$n" current; rm -f trying tries; mv next trying
fi
[ -L current ] || { echo "Claude Desktop is not installed"; exit 3; }
cur=$(readlink current)
# Once a version has proven itself, the one before it goes. Done here because Android usually ends us without a goodbye.
( [ -L trying ] && prev=$(readlink previous 2>/dev/null) || { prev=; rm -f previous; }; for d in versions/*/; do d=${d%/}; [ -d "$d" ] && [ "$d" != "$cur" ] && [ "$d" != "$prev" ] && nice -n 19 rm -rf "$d"; done ) & # does not hold up the start
[ -e /opt/cda-slim-1 ] || /bin/bash /opt/cda/setup.sh slim < /dev/null   # once, for setups made before this existed
rt="$cur/runtime"
CDA_ELECTRON=; CDA_CHROME=; if [ -r "$rt" ]; then while IFS=/ read -r k v || [ -n "$k" ]; do case $k in Electron) CDA_ELECTRON=${CDA_ELECTRON:-$v};; Chrome) CDA_CHROME=$v;; esac; done < "$rt"; fi; export CDA_ELECTRON CDA_CHROME CDA_HEALTHY="$root/healthy" CDA_REPORT="$root/missing.txt"
[ -n "$CDA_ELECTRON" ] || unset CDA_ELECTRON; [ -n "$CDA_CHROME" ] || unset CDA_CHROME
/opt/node/bin/node /opt/cda/runtime/boot.js "$root/$cur/resources" "$@"; code=$?
if [ -L trying ]; then
  if [ -e healthy ]; then rm -f trying tries
  elif [ $code -ne 0 ] && [ -L previous ] && [ "$(readlink previous)" != "$cur" ]; then rm -f trying tries; touch "bad-${cur#versions/}"; ln -sfn "$(readlink previous)" current; echo "ROLLBACK ${cur#versions/}"; exit 75; fi
fi
exit $code
