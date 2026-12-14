#!/usr/bin/env bash
set -euo pipefail

BASE="app/src/main/assets/luts/daedal"
TMP="${RUNNER_TEMP:-/tmp}/daedal-lut-packs"
mkdir -p "$TMP" "$BASE"

declare -A PACKS=(
  [wedding]="DAEDAL_Wedding_Pack.zip"
  [film-mono]="DAEDAL_Film_and_Mono_Pack.zip"
  [cinematic]="DAEDAL_Cinematic_Pack.zip"
  [clean-commercial]="DAEDAL_Clean_Commercial_Pack.zip"
)

URL_BASE="https://github.com/luciansofronie/daedal-downloads/releases/download/packs-v1"

for category in "${!PACKS[@]}"; do
  archive="${PACKS[$category]}"
  target="$BASE/$category"
  mkdir -p "$target" "$TMP/$category"
  curl --fail --location --retry 3 --retry-all-errors \
    "$URL_BASE/$archive" -o "$TMP/$archive"
  unzip -oq "$TMP/$archive" -d "$TMP/$category"
  find "$TMP/$category" -type f -iname '*.cube' -exec cp -f {} "$target/" \;
  count=$(find "$target" -maxdepth 1 -type f -iname '*.cube' | wc -l)
  test "$count" -gt 0
  echo "DAEDAL $category: $count .cube files"
done

total=$(find "$BASE" -type f -iname '*.cube' | wc -l)
echo "Total DAEDAL LUTs bundled: $total"
test "$total" -eq 44

cat > "$BASE/DAEDAL_LICENSE.txt" <<'EOF'
DAEDAL LUT collections bundled in this application:
- Wedding Looks
- Film & Mono
- Cinematic Looks
- Clean Commercial

Source: https://daedal.art/luts/
Download repository: https://github.com/luciansofronie/daedal-downloads
License: CC0 1.0. Each upstream archive includes its own LICENSE.txt.
These are creative LUTs designed for Rec.709 input. Convert/correct Log footage
to Rec.709 before applying a creative LUT.
EOF

echo "=== DAEDAL LUT inventory ==="
find "$BASE" -type f -iname '*.cube' -printf '%P\n' | sort
