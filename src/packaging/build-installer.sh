#!/usr/bin/env bash
# Builds an installer with its own Java runtime (jpackage, Java 21) from the
# distribution zip (./gradlew distributionZip).
#
#   src/packaging/build-installer.sh <deb|rpm|msi|dmg> <version>
#
# version: e.g. 1.3.2 (MSI and macOS: numbers only, MSI each part at most
# 255.255.65535, macOS the first number not 0); deb and rpm also take a
# pre-release with "~", e.g. 2.0.4~dev250, which sorts before 2.0.4.
# Needs: deb - dpkg-deb, fakeroot; rpm - rpmbuild; msi - WiX Toolset 3 on the
# PATH; dmg - macOS (sips, iconutil, hdiutil). The dmg is not signed.
# Result: build/installer/out/
set -euo pipefail

type="${1:?type: deb, rpm, msi or dmg}"
version="${2:?version, e.g. 1.3.2}"
root="$(cd "$(dirname "$0")/../.." && pwd)"
work="$root/build/installer"

zip=$(ls "$root"/build/distributions/openyabs-*.zip | grep -v /openyabs-plugins- | head -n 1)
rm -rf "$work"
mkdir -p "$work/unzipped" "$work/input" "$work/out"
(cd "$work/unzipped" && jar xf "$zip")
# the application: openyabs.jar and the libraries of its manifest (lib/*.jar, as
# with "java -jar"). jpackage puts every jar of the input on the class path, so
# only the jars directly in lib/ are taken, no subfolders
mkdir -p "$work/input/lib"
cp "$work/unzipped/openyabs/openyabs.jar" "$work/input/"
cp "$work/unzipped/openyabs/lib/"*.jar "$work/input/lib/"

common=(
  --type "$type"
  --name YaBS
  --app-version "$version"
  --vendor "openyabs"
  --description "YaBS - quotes, invoices, e-invoices, customers and products. All data stays on your computer."
  --copyright "GNU General Public License v3"
  --license-file "$root/src/main/resources/license/gpl-3"
  --input "$work/input"
  --main-jar openyabs.jar
  --main-class mpv5.Main
  # as "java -jar" with the Add-Opens of the manifest
  --java-options "--add-opens=java.base/java.lang=ALL-UNNAMED"
  --dest "$work/out"
)

case "$type" in
  deb|rpm)
    extra=(
      --icon "$root/src/main/resources/images/icon2_128.png"
      --linux-package-name yabs
      --linux-shortcut
      --linux-menu-group "Office;Finance"
      --linux-app-category office
      --resource-dir "$root/src/packaging/linux"
    )
    if [ "$type" = deb ]; then
      extra+=(--linux-deb-maintainer "openyabs@googlegroups.com")
    else
      extra+=(--linux-rpm-license-type "GPLv3")
    fi
    ;;
  msi)
    winpath() {
      if command -v cygpath >/dev/null 2>&1; then
        cygpath -w "$1"
      else
        printf '%s\n' "$1"
      fi
    }

    # Build the application image once (jlink + launcher), then wrap it as EN and DE MSIs
    # sharing the same ProductCode so torch.exe can create a clean 1031 (German) transform.
    mkdir -p "$work/app-image" "$work/out-de" "$work/win-res-en" "$work/win-res-de" "$work/mst"
    jpackage \
      --type app-image \
      --name YaBS \
      --app-version "$version" \
      --vendor "openyabs" \
      --description "YaBS - quotes, invoices, e-invoices, customers and products. All data stays on your computer." \
      --copyright "GNU General Public License v3" \
      --icon "$root/src/main/resources/images/icon.ico" \
      --input "$work/input" \
      --main-jar openyabs.jar \
      --main-class mpv5.Main \
      --java-options "--add-opens=java.base/java.lang=ALL-UNNAMED" \
      --dest "$work/app-image"

    product_uuid="$(powershell.exe -NoProfile -Command '[guid]::NewGuid().ToString().ToUpper()' | tr -d '\r\n')"

    cp "$root/src/packaging/windows/InstallDirNotEmptyDlg.wxs" "$work/win-res-en/"
    cp "$root/src/packaging/windows/MsiInstallerStrings_en.wxl" "$work/win-res-en/"
    cat > "$work/win-res-en/overrides.wxi" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<Include>
  <?ifdef JpProductCode ?><?undef JpProductCode ?><?endif ?>
  <?define JpProductCode="$product_uuid" ?>
</Include>
EOF

    cp "$root/src/packaging/windows/InstallDirNotEmptyDlg.wxs" "$work/win-res-de/"
    cp "$root/src/packaging/windows/MsiInstallerStrings_de.wxl" "$work/win-res-de/"
    cat > "$work/win-res-de/overrides.wxi" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<Include>
  <?ifdef JpProductCode ?><?undef JpProductCode ?><?endif ?>
  <?define JpProductCode="$product_uuid" ?>
  <?ifdef JpProductLanguage ?><?undef JpProductLanguage ?><?endif ?>
  <?define JpProductLanguage=1031 ?>
</Include>
EOF

    msi_common=(
      --type msi
      --app-image "$work/app-image/YaBS"
      --name YaBS
      --app-version "$version"
      --vendor "openyabs"
      --description "YaBS - quotes, invoices, e-invoices, customers and products. All data stays on your computer."
      --copyright "GNU General Public License v3"
      --license-file "$root/src/main/resources/license/gpl-3"
      --icon "$root/src/main/resources/images/icon.ico"
      --win-menu
      --win-menu-group YaBS
      --win-shortcut
      --win-shortcut-prompt
      --win-dir-chooser
      # fixed: a newer MSI replaces an installed older version
      --win-upgrade-uuid "6f1d3a52-9c0e-4b7a-8f3e-2d5b9a7c4e11"
    )

    jpackage -J-Duser.language=en -J-Duser.country=US \
      "${msi_common[@]}" \
      --resource-dir "$work/win-res-en" \
      --dest "$work/out"

    jpackage -J-Duser.language=de -J-Duser.country=DE \
      "${msi_common[@]}" \
      --resource-dir "$work/win-res-de" \
      --dest "$work/out-de"

    en_msi="$(ls "$work/out/"*.msi | head -n 1)"
    de_msi="$(ls "$work/out-de/"*.msi | head -n 1)"
    mst="$work/mst/1031.mst"

    torch.exe -p -t language "$(winpath "$en_msi")" "$(winpath "$de_msi")" -out "$(winpath "$mst")"
    powershell.exe -NoProfile -ExecutionPolicy Bypass \
      -File "$(winpath "$root/src/packaging/windows/embed-msi-lang.ps1")" \
      -MsiPath "$(winpath "$en_msi")" \
      -MstPath "$(winpath "$mst")" \
      -Lcid 1031

    ls -l "$work/out"
    exit 0
    ;;
  dmg)
    # the icon as .icns, made from the png
    iconset="$work/YaBS.iconset"
    mkdir -p "$iconset"
    png="$root/src/main/resources/images/icon2_128.png"
    for size in 16 32 64 128 256 512; do
      sips -z "$size" "$size" "$png" --out "$iconset/icon_${size}x${size}.png" >/dev/null
    done
    for size in 16 32 128 256; do
      cp "$iconset/icon_$((size * 2))x$((size * 2)).png" "$iconset/icon_${size}x${size}@2x.png"
    done
    rm -f "$iconset/icon_64x64.png"
    iconutil -c icns "$iconset" -o "$work/YaBS.icns"
    extra=(
      --icon "$work/YaBS.icns"
      --mac-package-name YaBS
      --mac-package-identifier org.openyabs.yabs
      --mac-app-category public.app-category.business
    )
    ;;
  *)
    echo "unknown type: $type (deb, rpm, msi or dmg)" >&2
    exit 1
    ;;
esac

jpackage "${common[@]}" "${extra[@]}"
if [ "$type" = dmg ]; then
  # one dmg per processor (arm64 = Apple silicon, x86_64 = Intel)
  for f in "$work/out/"*.dmg; do
    mv "$f" "${f%.dmg}-$(uname -m).dmg"
  done
fi
ls -l "$work/out"
