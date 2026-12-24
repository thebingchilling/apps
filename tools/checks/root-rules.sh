#!/usr/bin/env bash
# Fails when a root or LSPosed module breaks the hard rules in root/README.md (rule 6).
set -euo pipefail

dir="${1:?module folder}"
fail=0

check() {
  local rule="$1" pattern="$2" hits
  hits="$(grep -rnIiE "$pattern" "$dir" --exclude=README.md --exclude-dir=build --exclude-dir=.gradle || true)"
  if [ -n "$hits" ]; then
    while IFS= read -r hit; do
      echo "::error file=${hit%%:*}::$rule: ${hit#*:}"
    done <<<"$hits"
    fail=1
  fi
}

check 'partition or block-device write (rule 1)' '(^|[^a-z_])dd[[:space:]]+(if|of)=|/dev/block|remount|blockdev'
check 'Knox or verified-boot state (rule 1)' 'warranty_bit|ro\.boot\.flash\.locked|verifiedbootstate|ro\.boot\.vbmeta|veritymode|ro\.config\.knox|ro\.security\.|com\.samsung\.android\.knox|knoxguard|/efs|sec_efs|/persist|/steady|/spu([^a-z]|$)|(^|[^a-z])tima([^a-z]|$)'
check 'kernel module or kernel memory (rule 1)' 'insmod|modprobe|/dev/k?mem|/proc/kcore'
check 'reboot or power command (rule 2)' '(^|[^a-z_])reboot([^a-z_]|$)|sys\.powerctl|soft-reboot|svc[[:space:]]+power'
check 'SELinux change (rule 2)' 'setenforce|/sys/fs/selinux'
check 'root stack path or app (rule 2)' '/data/adb/(ksu|ksud|metamodule|modules|magisk|ap)([^a-z]|$)|df\.root|me\.weishu\.kernelsu|com\.rifsxd\.ksunext|org\.lsposed\.manager'

for d in initrc preinit; do
  if [ -e "$dir/$d" ]; then
    echo "::error file=$dir/$d::$d/ is not available after a late load (rule 3)"
    fail=1
  fi
done

# Only root modules have one at the top; an LSPosed module's META-INF/xposed/module.prop is another format.
if [ -f "$dir/module.prop" ]; then
  for key in id name version versionCode author description; do
    if ! grep -qE "^$key=.+" "$dir/module.prop"; then
      echo "::error file=$dir/module.prop::module.prop has no $key (rule 6)"
      fail=1
    fi
  done
fi

# LSPosed modules all share one layout (root/README.md, "Every LSPosed module is built the same way").
xposed="$dir/src/main/resources/META-INF/xposed"
if [ -d "$dir/app" ] || [ -d "$dir/src/main/res" ] || [ -d "$xposed" ]; then
  lsposed_rule() { echo "::error file=$1::$2 (LSPosed layout)"; fail=1; }
  [ -d "$dir/app" ] && lsposed_rule "$dir/app" "no app/ folder: the project sits at the module's top level"
  [ -d "$dir/src/main/res" ] && lsposed_rule "$dir/src/main/res" "no res/ folder: no icon, strings or other resources"
  for f in .gitignore README.md build.gradle proguard-rules.pro settings.gradle \
           src/main/AndroidManifest.xml src/main/resources/META-INF/xposed/java_init.list \
           src/main/resources/META-INF/xposed/scope.list; do
    [ -f "$dir/$f" ] || lsposed_rule "$dir/$f" "missing $f"
  done
  manifest="$dir/src/main/AndroidManifest.xml"
  if [ -f "$manifest" ]; then
    # A Quick Settings tile has to name an icon; one of Android's own adds no file.
    grep 'android:icon' "$manifest" | grep -qv 'android:icon="@android:drawable/' \
      && lsposed_rule "$manifest" "no android:icon, except Android's own on a Quick Settings tile"
    grep -q 'android:description="@android:string/unknownName"' "$manifest" \
      || lsposed_rule "$manifest" 'android:description must be @android:string/unknownName (no summary)'
    grep -qE 'android:label="[^@"][^"]*"' "$manifest" || lsposed_rule "$manifest" "android:label must be written inline"
  fi
  expected=$'minApiVersion=101\ntargetApiVersion=102\nstaticScope=true'
  [ "$(cat "$xposed/module.prop" 2>/dev/null)" = "$expected" ] \
    || lsposed_rule "$xposed/module.prop" "module.prop must be exactly: ${expected//$'\n'/, }"
fi

mapfile -t scripts < <(find "$dir" -name '*.sh' -not -path '*/build/*' -not -path '*/.gradle/*')
if [ "${#scripts[@]}" -gt 0 ] && ! shellcheck -s sh "${scripts[@]}"; then
  echo "::error::shellcheck failed (rule 6)"
  fail=1
fi

exit "$fail"
