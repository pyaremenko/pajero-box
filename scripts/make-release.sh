#!/usr/bin/env bash
# Build a Pajero Box release into dist/<version>/:
#   PajeroBox-MT08-PJ<n>-45.iap, PajeroBox-MT08-PJ<n>-30.iap, PajeroSound-<version>.apk,
#   PajeroBox-Install-Guide-UA.pdf, SHA256SUMS.txt, PajeroBox-<version>.zip
# Needs: STOCK=<stock Hiworld .iap>, arm-none-eabi-gcc (TC=prefix), python3 with unicorn (RUN_E2E=0 to skip),
# JDK 17 + Android SDK (JAVA_HOME / ANDROID_HOME), android/keystore.properties, chromium (PDF; optional).
set -euo pipefail
VER="${1:?usage: STOCK=… scripts/make-release.sh <app version, e.g. 0.7.0>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${STOCK:?set STOCK=/path/to/3416-H1H2MT083A-250722.iap}"
PY="${PY:-python3}"
OUT="$ROOT/dist/$VER"
PJ="$(sed -n 's/^PATCH_VER ?= *//p' "$ROOT/fw/hiworld_mt08_patch/Makefile")"
mkdir -p "$OUT"

app_ver="$(sed -n "s/.*versionName '\(.*\)'.*/\1/p" "$ROOT/android/pajero-sound/build.gradle")"
[ "$app_ver" = "$VER" ] || { echo "versionName in build.gradle is $app_ver, not $VER" >&2; exit 1; }

echo "== firmware (PJ$PJ)"
make -s -C "$ROOT/fw/hiworld_mt08_patch" clean
make -s -C "$ROOT/fw/hiworld_mt08_patch" STOCK="$STOCK" PY="$PY" ${TC:+TC="$TC"}
make -s -C "$ROOT/fw/hiworld_mt08_patch" STOCK="$STOCK" PY="$PY" ${TC:+TC="$TC"} cap30
cp "$ROOT/fw/hiworld_mt08_patch/build/pjb-mt08.iap"       "$OUT/PajeroBox-MT08-PJ$PJ-45.iap"
cp "$ROOT/fw/hiworld_mt08_patch/build-cap30/pjb-mt08.iap" "$OUT/PajeroBox-MT08-PJ$PJ-30.iap"

if [ "${RUN_E2E:-1}" = 1 ]; then
  echo "== emulator e2e (takes a while)"
  "$PY" -I "$ROOT/tests/e2e_mt08_patch.py" --stock "$STOCK"
  "$PY" -I "$ROOT/tests/e2e_mt08_patch.py" --stock "$STOCK" --build-dir build-cap30 --max-vol 30
fi

echo "== app"
[ -f "$ROOT/android/keystore.properties" ] || [ -n "${PAJERO_KEYSTORE_PROPS:-}" ] \
  || { echo "android/keystore.properties missing: refusing to build a debug-signed release" >&2; exit 1; }
(cd "$ROOT/android" && ./gradlew -q :pajero-sound:testReleaseUnitTest :pajero-sound:assembleRelease)
cp "$ROOT/android/pajero-sound/build/outputs/apk/release/pajero-sound-release.apk" "$OUT/PajeroSound-$VER.apk"
"${ANDROID_HOME:?}/build-tools/34.0.0/apksigner" verify --print-certs "$OUT/PajeroSound-$VER.apk" | grep -i "SHA-256"

echo "== install guide PDF"
if command -v chromium >/dev/null || command -v google-chrome >/dev/null; then
  "${PDF_PY:-python3}" "$ROOT/scripts/docs_pdf.py" "$OUT/PajeroBox-Install-Guide-UA.pdf" \
    docs/INSTALL.md docs/APP.md docs/HARDWARE.md docs/FAQ.md
else
  echo "(no chromium: PDF skipped)"
fi

echo "== checksums + zip"
cd "$OUT"
rm -f SHA256SUMS.txt "PajeroBox-$VER.zip"
cp "$ROOT/LICENSE" "$ROOT/NOTICE.md" .
sha256sum ./*.iap ./*.apk ./*.pdf 2>/dev/null | sed 's| \./| |' > SHA256SUMS.txt
python3 - "PajeroBox-$VER.zip" <<'PYZ'
import glob, sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for f in sorted(glob.glob('*.iap') + glob.glob('*.apk') + glob.glob('*.pdf')) + ['SHA256SUMS.txt', 'LICENSE', 'NOTICE.md']:
        z.write(f)
PYZ
cat SHA256SUMS.txt
ls -la "$OUT"
