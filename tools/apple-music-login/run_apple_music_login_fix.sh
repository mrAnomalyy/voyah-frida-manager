#!/usr/bin/env bash
# ==============================================================================
# VOYAH H53 — One-Shot Apple Music 7.0.3 Login Helper
#
# Runs apple_music_login_fix.js in tethered mode using the bundled frida-inject-15
# binary on the head unit (no Python or host Frida installation required).
#
# Automatically handles ADB root elevation when persistent root is installed,
# and restores ADB root back to OFF on exit if it was originally OFF.
#
# Usage:
#   ./run_apple_music_login_fix.sh
#   ADB_SERIAL=<serial> ./run_apple_music_login_fix.sh
# ==============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
HOOK_JS="$SCRIPT_DIR/apple_music_login_fix.js"
TARGET_PKG="com.apple.android.music"
MAIN_ACTIVITY="com.apple.android.music/.common.MainActivity"
REMOTE_JS="/data/local/tmp/apple_music_login_fix.js"
TMP_TOGGLE="/data/local/tmp/am_toggle_adb_root.sh"

ENABLED_ADB_ROOT=0
STAGED_TMP_BIN=0
TOGGLE_SCRIPT=""

if ! command -v adb >/dev/null 2>&1; then
    echo "[-] 'adb' not found in PATH. Install Android Platform Tools first."
    exit 1
fi

# Auto-detect ADB serial if not provided
if [ -z "${ADB_SERIAL:-}" ]; then
    ADB_SERIAL=$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')
fi

if [ -z "${ADB_SERIAL:-}" ]; then
    echo "[-] No ADB device detected. Connect the USB cable and verify 'adb devices'."
    exit 1
fi

adb_cmd() {
    adb -s "$ADB_SERIAL" "$@"
}

echo "=================================================================="
echo "  VOYAH H53 — Apple Music 7.0.3 One-Shot Login Fix"
echo "  Target Device: $ADB_SERIAL"
echo "=================================================================="

# 1. Verify / temporarily enable true ADB root (uid=0, gid=0)
CURRENT_UID=$(adb_cmd shell id -u 2>/dev/null | tr -d '\r\n' || echo "")

if [ "$CURRENT_UID" != "0" ]; then
    echo "[*] ADB is in safe shell mode (uid=$CURRENT_UID). Checking persistent root..."

    if adb_cmd shell "[ -f /data/local/voyahmods/toggle_adb_root.sh ]" 2>/dev/null; then
        TOGGLE_SCRIPT="/data/local/voyahmods/toggle_adb_root.sh"
    else
        adb_cmd push "$REPO_ROOT/device/toggle_adb_root.sh" "$TMP_TOGGLE" >/dev/null
        adb_cmd shell "chmod 755 $TMP_TOGGLE" >/dev/null 2>&1 || true
        TOGGLE_SCRIPT="$TMP_TOGGLE"
    fi

    CAN_ROOT=0
    if adb_cmd shell "su 0,shell id -u" 2>/dev/null | grep -q "0"; then
        CAN_ROOT=1
    fi

    if [ "$CAN_ROOT" = "0" ]; then
        adb_cmd shell "rm -f $TMP_TOGGLE" >/dev/null 2>&1 || true
        echo ""
        echo "[-] Persistent root is not installed on this vehicle yet."
        echo "    Run the one-time root setup first, then re-run this script:"
        echo "      cd \"$REPO_ROOT/root-prerequisites\" && ./setup_root.sh"
        exit 1
    fi

    echo "[*] Temporarily enabling ADB root over USB..."
    adb_cmd shell "su 0,shell sh $TOGGLE_SCRIPT on" >/dev/null 2>&1 || true
    sleep 2
    adb_cmd wait-for-device

    NEW_UID=$(adb_cmd shell id -u 2>/dev/null | tr -d '\r\n' || echo "")
    if [ "$NEW_UID" != "0" ]; then
        adb_cmd shell "rm -f $TMP_TOGGLE" >/dev/null 2>&1 || true
        echo "[-] Failed to obtain root ADB session (uid=$NEW_UID)."
        exit 1
    fi
    ENABLED_ADB_ROOT=1
fi
echo "[+] Root ADB session active (uid=0)."

cleanup() {
    echo ""
    echo "[*] Cleaning up temporary one-shot hook..."
    adb_cmd shell "pkill -f '$REMOTE_JS' 2>/dev/null || true; rm -f '$REMOTE_JS'" >/dev/null 2>&1 || true
    if [ "$STAGED_TMP_BIN" = "1" ]; then
        adb_cmd shell "rm -f /data/local/tmp/frida-inject-15 /data/local/tmp/libnoselinux.so" >/dev/null 2>&1 || true
    fi
    echo "[*] Restarting Apple Music cleanly on stock code (no Frida)..."
    adb_cmd shell "am force-stop $TARGET_PKG" >/dev/null 2>&1 || true
    sleep 1
    adb_cmd shell "am start -n $MAIN_ACTIVITY --display 0" >/dev/null 2>&1 || true
    if [ "$ENABLED_ADB_ROOT" = "1" ] && [ -n "$TOGGLE_SCRIPT" ]; then
        echo "[*] Restoring USB ADB back to safe mode (adb root off)..."
        adb_cmd shell "sh $TOGGLE_SCRIPT off" >/dev/null 2>&1 || true
        sleep 1
        adb_cmd wait-for-device >/dev/null 2>&1 || true
        adb_cmd shell "rm -f $TMP_TOGGLE" >/dev/null 2>&1 || true
    fi
    echo "[+] Done! Apple Music is now running cleanly on stock without any hooks."
}
trap cleanup INT TERM EXIT

# 2. Ensure frida-inject-15 and libnoselinux.so are available on device
INJECT_BIN="/data/local/voyahmods/frida-inject-15"
SHIM_LIB="/data/local/voyahmods/libnoselinux.so"

if ! adb_cmd shell "[ -x $INJECT_BIN ]" 2>/dev/null; then
    echo "[*] Staging bundled frida-inject-15 to /data/local/tmp..."
    INJECT_BIN="/data/local/tmp/frida-inject-15"
    SHIM_LIB="/data/local/tmp/libnoselinux.so"
    adb_cmd push "$REPO_ROOT/bin/frida-inject-15" "$INJECT_BIN" >/dev/null
    adb_cmd push "$REPO_ROOT/bin/libnoselinux.so" "$SHIM_LIB" >/dev/null
    adb_cmd shell "chmod 755 $INJECT_BIN && chmod 644 $SHIM_LIB"
    STAGED_TMP_BIN=1
fi

# 3. Verify Apple Music is installed
if ! adb_cmd shell "pm list packages $TARGET_PKG" | grep -q "$TARGET_PKG"; then
    echo "[-] Apple Music ($TARGET_PKG) is not installed on the head unit."
    echo "    Install Apple Music 7.0.3 APK first, then re-run this script."
    exit 1
fi

# 4. Gentle Wi-Fi check (non-blocking)
if adb_cmd shell "dumpsys wifi | grep -q 'Wi-Fi is disabled'" 2>/dev/null; then
    echo "[!] Note: Wi-Fi is currently disabled on the head unit. Make sure the car has internet access."
fi

# 5. Set SELinux Permissive only if currently Enforcing
ENFORCE_STATE=$(adb_cmd shell getenforce | tr -d '\r\n')
if [ "$ENFORCE_STATE" = "Enforcing" ]; then
    echo "[*] Switching SELinux to Permissive for injection..."
    adb_cmd shell setenforce 0
fi

# 6. Push one-shot JS hook to /data/local/tmp
adb_cmd push "$HOOK_JS" "$REMOTE_JS" >/dev/null
adb_cmd shell "chmod 644 $REMOTE_JS"

# 7. Clear Apple Music HTTP/WebView caches so JS bundles are fetched fresh through the hook
echo "[*] Clearing Apple Music caches and launching on Display 0..."
adb_cmd shell "am force-stop $TARGET_PKG && rm -rf /data/user/0/$TARGET_PKG/cache/WebView /data/user/0/$TARGET_PKG/cache/OkHttpCache"
adb_cmd shell "am start -n $MAIN_ACTIVITY --display 0" >/dev/null
sleep 4

AM_PID=$(adb_cmd shell "pidof $TARGET_PKG" | tr -d '\r\n' | awk '{print $1}')
if [ -z "$AM_PID" ]; then
    echo "[-] Failed to detect running PID for $TARGET_PKG."
    exit 1
fi
echo "[+] Apple Music running (PID: $AM_PID)"

# 8. Guard: detect FootHill decoy linker64 mapping (present if already signed in)
LINKER_RO_COUNT=$(adb_cmd shell "grep -c 'r--p 00000000.*/linker64' /proc/$AM_PID/maps" | tr -d '\r\n' || echo "0")
if [ "${LINKER_RO_COUNT:-0}" -ge 2 ]; then
    echo ""
    echo "[!] Apple Music appears to already be signed in (FootHill anti-tamper active)."
    echo "    Attaching Frida to a signed-in Apple Music process will crash it."
    echo "    If you need to sign in again from scratch, clear app data first:"
    echo "      adb -s $ADB_SERIAL shell pm clear $TARGET_PKG"
    exit 1
fi

echo ""
echo "=================================================================="
echo "  Hook attaching to PID $AM_PID..."
echo "  1. On the car screen, open Menu -> Sign In to Apple Account."
echo "  2. Enter your Apple ID, password, and 6-digit 2FA code."
echo "  3. Wait for your library to load and confirm a track plays."
echo "  4. Press Ctrl+C here to finish cleanly."
echo "=================================================================="
echo ""

LD_PRELOAD_ARG=""
if adb_cmd shell "[ -f $SHIM_LIB ]" 2>/dev/null; then
    LD_PRELOAD_ARG="LD_PRELOAD=$SHIM_LIB"
fi

adb_cmd shell "$LD_PRELOAD_ARG $INJECT_BIN -p $AM_PID -s $REMOTE_JS"
