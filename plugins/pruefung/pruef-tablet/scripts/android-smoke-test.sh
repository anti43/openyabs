#!/usr/bin/env bash
# Smoke test of the Prüf-Tablet APK on an Android device or emulator (adb must see exactly one):
# installs the debug APK, starts the app and checks that it does not crash and that the UI,
# the Rust core and the native plugin (PruefNativePlugin) answer. Used by CI
# (.github/workflows/pruef-system.yml) and usable on a real tablet:
#   bash plugins/pruefung/pruef-tablet/scripts/android-smoke-test.sh [path/to.apk]
set -euo pipefail

PKG=org.openyabs.prueftablet
APK=${1:-$(find plugins/pruefung/pruef-tablet/src-tauri/gen/android/app/build/outputs/apk -name '*.apk' | head -n 1)}
OUT=${SMOKE_OUT:-android-smoke}
mkdir -p "$OUT"
[[ -f "$APK" ]] || { echo "APK nicht gefunden: $APK"; exit 1; }

adb wait-for-device
adb install -r "$APK"
adb logcat -c
adb shell am start -W -n "$PKG/.MainActivity"

ready=0
for _ in $(seq 1 90); do
  if adb logcat -d | grep -q 'pruef-tablet: bereit'; then
    ready=1
    break
  fi
  sleep 2
done

adb logcat -d > "$OUT/logcat.txt"
adb exec-out screencap -p > "$OUT/start.png" || true

if grep -E 'FATAL EXCEPTION|panicked at|UnsatisfiedLinkError|ClassNotFoundException.*PruefNativePlugin' "$OUT/logcat.txt"; then
  echo "App ist abgestürzt (siehe $OUT/logcat.txt)"
  exit 1
fi
if ! adb shell pidof "$PKG" > /dev/null; then
  echo "App läuft nicht mehr"
  exit 1
fi
if [[ $ready != 1 ]]; then
  echo "Bereit-Meldung fehlt (Oberfläche, Rust-Kern oder natives Plugin antwortet nicht)"
  tail -n 150 "$OUT/logcat.txt"
  exit 1
fi
grep 'pruef-tablet: bereit' "$OUT/logcat.txt" | tail -n 1
echo "Smoke-Test bestanden"
