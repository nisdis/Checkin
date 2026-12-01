#!/usr/bin/env bash
# Re-enable every package debloat.sh disabled (reads disabled.log).
set -euo pipefail
IP="${1:?usage: $0 <box-ip>}"
DIR="$(cd "$(dirname "$0")" && pwd)"
TARGET="$IP:5555"
adb connect "$TARGET" >/dev/null
adb -s "$TARGET" wait-for-device
sort -u "$DIR/disabled.log" | while IFS= read -r pkg; do
  [[ -z "$pkg" ]] && continue
  adb -s "$TARGET" shell pm enable "$pkg" | tr -d '\r'
done
