#!/bin/bash
set -e

# ==============================================================================
# Build Script for fridamgrd (Pure-Java Root Daemon for VOYAH H53)
# Built via javac (-source 8 -target 8) + D8 + zip
# ==============================================================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

# Java runtime discovery
if [ -z "${JAVA_HOME:-}" ]; then
    if [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
        export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    elif [ -d "/opt/homebrew/opt/openjdk" ]; then
        export JAVA_HOME="/opt/homebrew/opt/openjdk"
    fi
fi
if [ -n "${JAVA_HOME:-}" ] && [ -d "$JAVA_HOME/bin" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

# Android SDK discovery (env vars -> macOS default -> Linux default)
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_ROOT" ]; then
    if [ -d "$HOME/Library/Android/sdk" ]; then
        SDK_ROOT="$HOME/Library/Android/sdk"
    elif [ -d "$HOME/Android/Sdk" ]; then
        SDK_ROOT="$HOME/Android/Sdk"
    fi
fi

ANDROID_JAR="${ANDROID_JAR:-}"
if [ -z "$ANDROID_JAR" ] && [ -n "$SDK_ROOT" ]; then
    ANDROID_JAR="$(find "$SDK_ROOT/platforms" -name android.jar 2>/dev/null | sort -V | tail -n 1)"
fi
if [ -z "$ANDROID_JAR" ] || [ ! -f "$ANDROID_JAR" ]; then
    echo "[-] Error: android.jar not found. Set ANDROID_HOME or ANDROID_JAR." >&2
    exit 1
fi

D8_JAR="${D8_JAR:-}"
if [ -z "$D8_JAR" ] && [ -n "$SDK_ROOT" ]; then
    D8_JAR="$(find "$SDK_ROOT/build-tools" -name d8.jar 2>/dev/null | sort -V | tail -n 1)"
fi
if [ -z "$D8_JAR" ] || [ ! -f "$D8_JAR" ]; then
    echo "[-] Error: d8.jar not found. Set ANDROID_HOME or D8_JAR." >&2
    exit 1
fi

DAEMON_DIR="$ROOT_DIR/daemon"
STUBS_DIR="$DAEMON_DIR/stubs"
SRC_DIR="$DAEMON_DIR/src"

BUILD_DIR="$ROOT_DIR/build/daemon"
STUBS_CLASSES="$BUILD_DIR/stubs_classes"
CLASSES_DIR="$BUILD_DIR/classes"
DEX_DIR="$BUILD_DIR/dex"
FINAL_JAR="$ROOT_DIR/build/fridamgrd.jar"

echo "========================================================"
echo "  Building fridamgrd.jar (Target: VOYAH H53 Android 11)"
echo "  Java:        $(javac -version 2>&1)"
echo "  android.jar: $ANDROID_JAR"
echo "  d8.jar:      $D8_JAR"
echo "========================================================"

rm -rf "$BUILD_DIR" "$FINAL_JAR"
mkdir -p "$STUBS_CLASSES" "$CLASSES_DIR" "$DEX_DIR"

CP="$ANDROID_JAR"

# 1. Compile optional compile-only stubs (never packaged into dex)
STUB_FILES=""
if [ -d "$STUBS_DIR" ]; then
    STUB_FILES="$(find "$STUBS_DIR" -name "*.java" 2>/dev/null || true)"
fi
if [ -n "$STUB_FILES" ]; then
    echo "[1/4] Compiling compile-only stubs..."
    javac -cp "$ANDROID_JAR" -source 1.8 -target 1.8 -d "$STUBS_CLASSES" $STUB_FILES
    CP="$ANDROID_JAR:$STUBS_CLASSES"
else
    echo "[1/4] No compile-only stubs needed; skipping."
fi

# 2. Compile daemon Java sources
echo "[2/4] Compiling fridamgrd Java sources..."
javac -cp "$CP" \
  -encoding UTF-8 \
  -source 1.8 -target 1.8 \
  -d "$CLASSES_DIR" \
  $(find "$SRC_DIR" -name "*.java")

# 3. Convert ONLY daemon classes to classes.dex with D8
echo "[3/4] Converting daemon bytecode to classes.dex with D8..."
java -cp "$D8_JAR" com.android.tools.r8.D8 \
  --lib "$ANDROID_JAR" \
  --min-api 28 \
  --output "$DEX_DIR" \
  $(find "$CLASSES_DIR" -name "*.class")

# 4. Package classes.dex into fridamgrd.jar
echo "[4/4] Packaging classes.dex into fridamgrd.jar..."
(cd "$DEX_DIR" && zip -q "$FINAL_JAR" classes.dex)

echo "--------------------------------------------------------"
echo "  BUILD SUCCESSFUL!"
echo "  Output: $FINAL_JAR"
echo "  Size:   $(du -h "$FINAL_JAR" | cut -f1)"
echo "--------------------------------------------------------"
