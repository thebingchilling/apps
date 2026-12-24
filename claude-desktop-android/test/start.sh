#!/bin/bash
# Start, trial, rollback and clean-up of device/start.sh with a pretend Node. usage: start.sh
exec 2>/dev/null; set -u; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; R=$T/claude; mkdir -p "$R/versions"
sed "s#/opt/claude#$R#; s#/opt/node/bin/node#$T/node#" "$(dirname "$0")/../device/start.sh" > "$T/start.sh"
printf '#!/bin/bash\nread -r k; echo "key=$k url=${3:-} $CDA_ELECTRON $CDA_CHROME"; [ "${HEALTHY:-0}" = 1 ] && touch "$CDA_HEALTHY"; [ "${KILL:-0}" = 1 ] && kill -9 $PPID; exit ${CODE:-0}\n' > "$T/node"; chmod +x "$T/node"
v() { mkdir -p "$R/versions/$1/resources"; printf "Chrome/4.5.6.7\nElectron/1.2.3\n" > "$R/versions/$1/runtime"; ln -sfn "versions/$1" "$R/next"; }
go() { echo secret | bash "$T/start.sh" "$@" 2>/dev/null; }; cur() { basename "$(readlink "$R/current")"; }; n=0
is() { if [ "$2" = "$3" ]; then n=$((n+1)); else echo "FAIL $1: got '$2', wanted '$3'"; exit 1; fi; }
v 1; is "key and link reach Claude" "$(HEALTHY=1 go claude://x)" "key=secret url=claude://x 1.2.3 4.5.6.7"; is first "$(cur)" 1
v 2; HEALTHY=1 KILL=1 go >/dev/null; is "killed after success" "$(cur)" 2; go >/dev/null; is "stays" "$(cur)" 2; is "trial over" "$([ -L "$R/trying" ] || echo done)" done
v 3; CODE=1 go > "$T/o"; is "says so" "$(grep -c '^ROLLBACK 3' "$T/o")" 1; is "failed version goes back" "$(cur)" 2; is "marked bad" "$([ -e "$R/bad-3" ] && echo yes)" yes
v 4; for i in 1 2 3; do KILL=1 go >/dev/null; is "try $i" "$(cur)" 4; done; HEALTHY=1 KILL=1 go >/dev/null; is "three silent deaths go back" "$(cur)" 2
v 5; HEALTHY=1 KILL=1 go >/dev/null; v 6; HEALTHY=1 KILL=1 go >/dev/null; go >/dev/null; sleep 1; is "keeps only the proven version" "$(ls "$R/versions" | tr '\n' ' ')" "6 "
v 7; CODE=1 go >/dev/null; is "can still go back" "$(cur)" 6
echo "start ok: $n checks"
