#!/bin/sh
# Launcher for OpenYaBS in sandboxed environments (Flatpak and Snap).
# Ensures the working directory, embedded H2 database, local settings, logs,
# Java Preferences, and temporary files reside in a persistent writable user
# directory instead of the read-only application bundle (/app or /snap).
set -eu

case "$0" in
    */*)
        LAUNCHER_PATH="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)/$(basename -- "$0")"
        ;;
    *)
        RESOLVED="$(command -v -- "$0" 2>/dev/null || true)"
        case "$RESOLVED" in
            */*) LAUNCHER_PATH="$(CDPATH= cd -- "$(dirname -- "$RESOLVED")" && pwd)/$(basename -- "$RESOLVED")" ;;
            *)   LAUNCHER_PATH="$0" ;;
        esac
        ;;
esac

if [ -f /.flatpak-info ] || [ -n "${FLATPAK_ID:-}" ]; then
    APP_HOME="/app/share/openyabs"
    DATA_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/openyabs"
    CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/openyabs"
    TMP_DIR="${CACHE_DIR}/tmp"
    USER_HOME_PROP=""
    JAVA_BIN="${JAVA_HOME:-/app/jre}/bin/java"
elif [ -n "${SNAP:-}" ] && [ -n "${SNAP_USER_COMMON:-}" ]; then
    APP_HOME="${SNAP}/share/openyabs"
    # Use SNAP_USER_COMMON so H2 database and settings persist across Snap refreshes without duplication
    DATA_DIR="${SNAP_USER_COMMON}/openyabs"
    CACHE_DIR="${SNAP_USER_COMMON}/openyabs/Cache"
    TMP_DIR="${SNAP_USER_COMMON}/openyabs/tmp"
    if [ -n "${SNAP_REAL_HOME:-}" ] && [ -r "${SNAP_REAL_HOME}" ] && [ -x "${SNAP_REAL_HOME}" ]; then
        # Direct JFileChooser & FirstStart default export directory to the user's real Documents folder
        USER_HOME_PROP="-Duser.home=${SNAP_REAL_HOME}"
    else
        USER_HOME_PROP="-Duser.home=${DATA_DIR}"
    fi
    if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/java" ]; then
        JAVA_BIN="${JAVA_HOME}/bin/java"
    elif [ -x "${SNAP}/jre/bin/java" ]; then
        JAVA_BIN="${SNAP}/jre/bin/java"
    else
        JAVA_BIN=""
        for candidate in "${SNAP}"/usr/lib/jvm/java-21-openjdk-*/bin/java; do
            if [ -x "$candidate" ]; then
                JAVA_BIN="$candidate"
                break
            fi
        done
        if [ -z "$JAVA_BIN" ]; then
            JAVA_BIN="$(command -v java)"
        fi
    fi
else
    APP_HOME="$(CDPATH= cd -- "$(dirname -- "$LAUNCHER_PATH")/.." && pwd)/share/openyabs"
    DATA_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/openyabs"
    CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/openyabs"
    TMP_DIR="${TMPDIR:-/tmp}/openyabs-$(id -u)"
    USER_HOME_PROP=""
    JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
fi

mkdir -p \
    "${DATA_DIR}" \
    "${DATA_DIR}/h2" \
    "${DATA_DIR}/plugins" \
    "${DATA_DIR}/.java" \
    "${CACHE_DIR}" \
    "${TMP_DIR}"

# Move CWD into persistent storage so relative writes (e.g. install.log) never hit read-only bundles
cd "${DATA_DIR}"

HAS_APPDIR=false
for arg in "$@"; do
    case "$arg" in
        -appdir|-appdir=*|--appdir|--appdir=*|-dir|-dir=*|--dir|--dir=*|-path|-path=*|--path|--path=*|-devmode|--devmode)
            HAS_APPDIR=true
            break
            ;;
    esac
done

if [ "$HAS_APPDIR" = "false" ]; then
    set -- -appdir "${DATA_DIR}" "$@"
fi

# Prevent grey/blank Swing windows on non-reparenting/tiling XWayland/Wayland compositors
export _JAVA_AWT_WM_NONREPARENTING="${_JAVA_AWT_WM_NONREPARENTING:-1}"

run_jvm() {
    exec "${JAVA_BIN}" \
        --add-opens=java.base/java.lang=ALL-UNNAMED \
        -Duser.dir="${DATA_DIR}" \
        -Djava.io.tmpdir="${TMP_DIR}" \
        -Djava.util.prefs.userRoot="${DATA_DIR}/.java" \
        -Djpackage.app-path="${LAUNCHER_PATH}" \
        -Dswing.aatext=true \
        -Dawt.useSystemAAFontSettings=on \
        -Dswing.bufferPerWindow=false \
        "$@"
}

if [ -n "${USER_HOME_PROP}" ]; then
    run_jvm "${USER_HOME_PROP}" -jar "${APP_HOME}/openyabs.jar" "$@"
else
    run_jvm -jar "${APP_HOME}/openyabs.jar" "$@"
fi
