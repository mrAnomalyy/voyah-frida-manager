#!/usr/bin/env bash
# ==============================================================================
# VOYAH H53 — One-Shot Apple Music 7.0.3 Login Helper
#
# Runs apple_music_login_fix.js in tethered mode using the bundled frida-inject-15
# binary on the head unit (no Python or host Frida installation required).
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

# Auto-detect ADB serial if not provided
if [ -z "${ADB_SERIAL:-}" ]; then
    ADB_SERIAL=$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')
fi

if [ -z "${ADB_SERIAL:-}" ]; then
    echo "[-] No ADB device detected. Connect USB cable and try again."
    exit 1
fi

adb_cmd() {
    adb -s "$ADB_SERIAL" "$@"
}

# Run a command as root (works both when adb root is ON and when using su 0,shell)
root_shell() {
    local cmd="$1"
    if [ "$(adb_cmd shell id -u | tr -d '\r\n')" = "0" ]; then
        adb_cmd shell "$cmd"
    else
        adb_cmd shell "su 0,shell sh -p -c \"$cmd\""
    fi
}

echo "=================================================================="
echo "  VOYAH H53 — Apple Music 7.0.3 One-Shot Login Fix"
echo "  Target Device: $ADB_SERIAL"
echo "=================================================================="

# 1. Verify root access
if ! root_shell "id" | grep -q "uid=0"; then
    echo "[-] Root access is required. See root-prerequisites/README.md first."
    exit 1
fi
echo "[+] Root access verified."

# 2. Ensure frida-inject-15 and libnoselinux.so are available on device
INJECT_BIN="/data/local/voyahmods/frida-inject-15"
SHIM_LIB="/data/local/voyahmods/libnoselinux.so"

if ! adb_cmd shell "[ -x $INJECT_BIN ]"; then
    echo "[*] voyah-frida-manager not installed; staging bundled frida-inject-15 to /data/local/tmp..."
    INJECT_BIN="/data/local/tmp/frida-inject-15"
    SHIM_LIB="/data/local/tmp/libnoselinux.so"
    adb_cmd push "$REPO_ROOT/bin/frida-inject-15" "$INJECT_BIN" >/dev/null
    adb_cmd push "$REPO_ROOT/bin/libnoselinux.so" "$SHIM_LIB" >/dev/null
    root_shell "chmod 755 $INJECT_BIN && chmod 644 $SHIM_LIB"
fi

# 3. Verify Apple Music is installed
if ! adb_cmd shell "pm list packages $TARGET_PKG" | grep -q "$TARGET_PKG"; then
    echo "[-] Package $TARGET_PKG is not installed on the head unit."
    exit 1
fi

# 4. Set SELinux Permissive only if currently Enforcing
ENFORCE_STATE=$(root_shell "getenforce" | tr -d '\r\n')
if [ "$ENFORCE_STATE" = "Enforcing" ]; then
    echo "[*] Switching SELinux to Permissive for injection..."
    root_shell "setenforce 0"
fi

# 5. Push one-shot JS hook to /data/local/tmp
adb_cmd push "$HOOK_JS" "$REMOTE_JS" >/dev/null
root_shell "chmod 644 $REMOTE_JS"

# 6. Clear Apple Music HTTP/WebView caches so JS bundles are fetched fresh through the hook
echo "[*] Clearing Apple Music WebView/OkHttp caches and launching on Display 0..."
root_shell "am force-stop $TARGET_PKG && rm -rf /data/user/0/$TARGET_PKG/cache/WebView /data/user/0/$TARGET_PKG/cache/OkHttpCache"
adb_cmd shell "am start -n $MAIN_ACTIVITY --display 0" >/dev/null
sleep 4

AM_PID=$(adb_cmd shell "pidof $TARGET_PKG" | tr -d '\r\n' | awk '{print $1}')
if [ -z "$AM_PID" ]; then
    echo "[-] Failed to detect running PID for $TARGET_PKG."
    exit 1
fi
echo "[+] Apple Music running (PID: $AM_PID)"

# 7. Guard: detect FootHill decoy linker64 mapping (present if already logged in)
LINKER_RO_COUNT=$(root_shell "grep -c 'r--p 00000000.*/linker64' /proc/$AM_PID/maps" | tr -d '\r\n' || echo "0")
if [ "${LINKER_RO_COUNT:-0}" -ge 2 ]; then
    echo "[!] WARNING: Apple Music appears to already be signed in (FootHill anti-tamper active)."
    echo "    Attaching Frida to a signed-in Apple Music process will crash it."
    echo "    If you need to re-authenticate, clear app data first (pm clear $TARGET_PKG)."
    root_shell "rm -f $REMOTE_JS"
    exit 1
fi

cleanup() {
    echo ""
    echo "[*] Cleaning up temporary one-shot hook..."
    root_shell "pkill -f '$REMOTE_JS' 2>/dev/null || true; rm -f '$REMOTE_JS'" >/dev/null 2>&1 || true
    echo "[*] Restarting Apple Music cleanly on stock code (no Frida)..."
    root_shell "am force-stop $TARGET_PKG" >/dev/null 2>&1 || true
    sleep 1
    adb_cmd shell "am start -n $MAIN_ACTIVITY --display 0" >/dev/null 2>&1 || true
    echo "[+] Done! Apple Music is now running cleanly on stock without any hooks."
}
trap cleanup INT TERM EXIT

echo ""
echo "=================================================================="
echo "  Hook attaching to PID $AM_PID..."
echo "  1. On the car screen, open Menu -> Sign In to Apple Account."
echo "  2. Enter your Apple ID, password, and 2FA code."
echo "  3. Once your library loads and music plays, press Ctrl+C here."
echo "=================================================================="
echo ""

LD_PRELOAD_ARG=""
if adb_cmd shell "[ -f $SHIM_LIB ]"; then
    LD_PRELOAD_ARG="LD_PRELOAD=$SHIM_LIB"
fi

root_shell "$LD_PRELOAD_ARG $INJECT_BIN -p $AM_PID -s $REMOTE_JS"
