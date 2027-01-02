#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="${1:-/opt/windroid-test-lab/images}"
BASE=/opt/windroid-test-lab
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT="$BASE/results/$STAMP"
LOG="$BASE/logs/$STAMP"
mkdir -p "$OUT" "$LOG"
exec > >(tee "$LOG/run.log") 2>&1
echo "WinDroid Test Lab smoke report: $STAMP"
echo "Input directory: $ROOT"
echo
for bin in qemu-system-x86_64 qemu-system-i386 qemu-system-aarch64 qemu-img; do
  if command -v "$bin" >/dev/null 2>&1; then
    echo "[OK] $bin: $(command -v "$bin")"
    "$bin" --version | head -n 1 || true
  else
    echo "[MISSING] $bin"
  fi
done
echo
if [[ ! -d "$ROOT" ]]; then echo "[ERROR] input directory does not exist"; exit 2; fi
find "$ROOT" -maxdepth 1 -type f -printf '%f\t%s bytes\n' | sort | tee "$OUT/files.tsv"
while IFS= read -r -d '' f; do
  name="$(basename "$f")"
  echo "---- $name ----"
  file "$f" || true
  sha256sum "$f" | tee -a "$OUT/SHA256SUMS"
  case "${name,,}" in
    *.apk)
      if command -v aapt >/dev/null 2>&1; then aapt dump badging "$f" >"$OUT/$name.badging.txt" 2>&1 || echo "[WARN] aapt could not parse APK"; else echo "[INFO] aapt not installed; APK metadata not decoded"; fi
      unzip -t "$f" >"$OUT/$name.zipcheck.txt" 2>&1 && echo "[OK] APK ZIP container valid" || echo "[FAIL] APK ZIP container invalid"
      ;;
    *.iso)
      python3 - "$f" <<'PY'
import sys
p=sys.argv[1]
with open(p,'rb') as h:
    h.seek(16*2048)
    d=h.read(7)
print("[OK] ISO9660 primary volume descriptor" if len(d)==7 and d[1:6]==b'CD001' else "[WARN] ISO9660 PVD not found at standard location")
PY
      ;;
    *.wim|*.esd|*.swm)
      echo "[INFO] Windows image container detected by extension; use DISM on Windows to validate indexes and servicing."
      ;;
  esac
done < <(find "$ROOT" -maxdepth 1 -type f -print0)
echo
echo "Report: $OUT"
echo "Log: $LOG/run.log"
