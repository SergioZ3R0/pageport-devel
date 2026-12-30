#!/usr/bin/env bash
# Builds desktopApp/icons/pageport.icns from icons/pageport.png (macOS only: uses sips + iconutil).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/desktopApp/icons/pageport.png"
OUT="$ROOT/desktopApp/icons/pageport.icns"
TMP="$(mktemp -d)"
ICONSET="$TMP/Pageport.iconset"
mkdir -p "$ICONSET"
for size in 16 32 128 256 512; do
  sips -z "$size" "$size" "$SRC" --out "$ICONSET/icon_${size}x${size}.png" >/dev/null
  double=$((size * 2))
  sips -z "$double" "$double" "$SRC" --out "$ICONSET/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$OUT"
rm -rf "$TMP"
echo "Generated $OUT"
