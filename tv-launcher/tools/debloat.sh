#!/usr/bin/env bash
# Debloat an Android TV box over ADB — reversibly.
#
# Uses `pm disable-user` (NOT uninstall): every change can be undone with restore.sh
# or `adb shell pm enable <pkg>`. Nothing here touches the system partition.
#
# Usage:
#   ./debloat.sh <box-ip>            # step 1: dump the package list, change nothing
#   ./debloat.sh <box-ip> --apply    # step 2: disable everything listed in bloat.txt
#
# Enable ADB first: Settings → Device Preferences → About → click "Build" 7 times,
# then Settings → Developer options → USB debugging / Network debugging ON.

set -euo pipefail

IP="${1:?usage: $0 <box-ip> [--apply]}"
MODE="${2:-}"
DIR="$(cd "$(dirname "$0")" && pwd)"
LIST="$DIR/bloat.txt"
TARGET="$IP:5555"

adb connect "$TARGET" >/dev/null
adb -s "$TARGET" wait-for-device

if [[ "$MODE" != "--apply" ]]; then
  OUT="$DIR/packages-$(date +%Y%m%d-%H%M%S).txt"
  {
    echo "# model: $(adb -s "$TARGET" shell getprop ro.product.model | tr -d '\r')"
    echo "# board: $(adb -s "$TARGET" shell getprop ro.board.platform | tr -d '\r')"
    echo "# android: $(adb -s "$TARGET" shell getprop ro.build.version.release | tr -d '\r') (sdk $(adb -s "$TARGET" shell getprop ro.build.version.sdk | tr -d '\r'))"
    echo "# --- third-party (user-installed / preloaded to /data) ---"
    adb -s "$TARGET" shell pm list packages -3 -f | tr -d '\r' | sort
    echo "# --- system ---"
    adb -s "$TARGET" shell pm list packages -s -f | tr -d '\r' | sort
  } > "$OUT"
  echo "Wrote $OUT"
  echo "Review it, copy the package names you want gone into $LIST, then run:"
  echo "  $0 $IP --apply"
  exit 0
fi

[[ -f "$LIST" ]] || { echo "Missing $LIST"; exit 1; }

# Never disable these — doing so can leave the box unbootable or without input.
PROTECTED=(
  android com.android.systemui com.android.settings com.android.tv.settings
  com.android.providers.settings com.android.packageinstaller com.google.android.packageinstaller
  com.android.inputmethod.latin com.google.android.inputmethod.latin com.google.android.leanback.ime
  com.google.android.gms com.google.android.gsf com.android.vending
  com.google.android.webview com.android.webview com.android.shell
  com.custom.tvlauncher
)

LOG="$DIR/disabled.log"
while IFS= read -r line; do
  pkg="${line%%#*}"; pkg="$(echo "$pkg" | xargs)"
  [[ -z "$pkg" ]] && continue
  for p in "${PROTECTED[@]}"; do
    if [[ "$pkg" == "$p" ]]; then echo "SKIP (protected) $pkg"; continue 2; fi
  done
  if adb -s "$TARGET" shell pm disable-user --user 0 "$pkg" 2>&1 | tr -d '\r' | grep -q "new state: disabled"; then
    echo "disabled  $pkg"; echo "$pkg" >> "$LOG"
  else
    echo "FAILED    $pkg (not installed or not allowed)"
  fi
done < "$LIST"

echo "Done. Undo with: $DIR/restore.sh $IP"
