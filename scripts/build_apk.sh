#!/bin/bash
set -euo pipefail

# ==============================================================================
# Pure Android SDK Build Script for FridaHookManager.apk
# Package: dev.anomalyy.fridahookmanager (minSdk 28, targetSdk 30)
# Zero Gradle, Zero AndroidX, Zero Kotlin — aapt2 + javac + d8 + zipalign + apksigner
# ==============================================================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
LIB_DIR="$ROOT_DIR/third_party/voyah-ui-lib"
LIB_JAR="$LIB_DIR/build/voyah-ui-lib.jar"
FALLBACK_TOOLS_DIR="/Users/anomalyy/Playground/voyah-apps/suspension-vorozhei/tools"

APP_DIR="$ROOT_DIR/app"
SRC_DIR="$APP_DIR/src/main/java"
RES_DIR="$APP_DIR/src/main/res"
ASSETS_DIR="$APP_DIR/src/main/assets"
MANIFEST="$APP_DIR/AndroidManifest.xml"

BUILD_DIR="$ROOT_DIR/build"
WORK_DIR="$BUILD_DIR/app_work"
FINAL_APK="$BUILD_DIR/FridaHookManager.apk"

# 1. Detect JAVA_HOME
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    :
elif [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
elif [ -d "/opt/homebrew/opt/openjdk" ]; then
    export JAVA_HOME="/opt/homebrew/opt/openjdk"
elif command -v /usr/libexec/java_home >/dev/null 2>&1; then
    export JAVA_HOME="$(/usr/libexec/java_home 2>/dev/null || true)"
fi
if [ -n "${JAVA_HOME:-}" ] && [ -d "$JAVA_HOME/bin" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

# 2. Detect Android SDK build-tools and platform android.jar
SDK_ROOT=""
if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then
    SDK_ROOT="$ANDROID_HOME"
elif [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -d "$ANDROID_SDK_ROOT" ]; then
    SDK_ROOT="$ANDROID_SDK_ROOT"
elif [ -d "$HOME/Library/Android/sdk" ]; then
    SDK_ROOT="$HOME/Library/Android/sdk"
fi

BT_DIR=""
if [ -n "$SDK_ROOT" ] && [ -d "$SDK_ROOT/build-tools" ]; then
    for d in $(ls -1 "$SDK_ROOT/build-tools" 2>/dev/null | sort -V); do
        if [ -x "$SDK_ROOT/build-tools/$d/aapt2" ] && [ -x "$SDK_ROOT/build-tools/$d/zipalign" ] && [ -x "$SDK_ROOT/build-tools/$d/apksigner" ]; then
            BT_DIR="$SDK_ROOT/build-tools/$d"
        fi
    done
fi

AAPT2="${BT_DIR:+$BT_DIR/aapt2}"
D8="${BT_DIR:+$BT_DIR/d8}"
ZIPALIGN="${BT_DIR:+$BT_DIR/zipalign}"
APKSIGNER="${BT_DIR:+$BT_DIR/apksigner}"
R8_JAR=""

if [ -z "$AAPT2" ] || [ ! -x "$AAPT2" ]; then
    [ -x "$FALLBACK_TOOLS_DIR/aapt2" ] && AAPT2="$FALLBACK_TOOLS_DIR/aapt2"
fi
if [ -z "$D8" ] || [ ! -x "$D8" ]; then
    if [ -f "$FALLBACK_TOOLS_DIR/r8.jar" ]; then
        R8_JAR="$FALLBACK_TOOLS_DIR/r8.jar"
    elif [ -n "$SDK_ROOT" ] && [ -d "$SDK_ROOT/build-tools" ]; then
        R8_JAR="$(find "$SDK_ROOT/build-tools" -name d8.jar 2>/dev/null | sort -V | tail -n 1 || true)"
    fi
fi
if [ -z "$ZIPALIGN" ] || [ ! -x "$ZIPALIGN" ]; then
    ZIPALIGN="$(command -v zipalign || true)"
    [ -z "$ZIPALIGN" ] && [ -x "$FALLBACK_TOOLS_DIR/zipalign" ] && ZIPALIGN="$FALLBACK_TOOLS_DIR/zipalign"
fi
if [ -z "$APKSIGNER" ] || [ ! -x "$APKSIGNER" ]; then
    APKSIGNER="$(command -v apksigner || true)"
    [ -z "$APKSIGNER" ] && [ -x "$FALLBACK_TOOLS_DIR/apksigner" ] && APKSIGNER="$FALLBACK_TOOLS_DIR/apksigner"
fi

ANDROID_JAR=""
if [ -n "$SDK_ROOT" ] && [ -d "$SDK_ROOT/platforms" ]; then
    for api_dir in $(ls -1 "$SDK_ROOT/platforms" 2>/dev/null | sort -V); do
        if [ -f "$SDK_ROOT/platforms/$api_dir/android.jar" ]; then
            ANDROID_JAR="$SDK_ROOT/platforms/$api_dir/android.jar"
        fi
    done
fi
if [ -z "$ANDROID_JAR" ] && [ -f "$FALLBACK_TOOLS_DIR/android.jar" ]; then
    ANDROID_JAR="$FALLBACK_TOOLS_DIR/android.jar"
fi

for tool_check in "aapt2:$AAPT2" "android.jar:$ANDROID_JAR" "zipalign:$ZIPALIGN" "apksigner:$APKSIGNER"; do
    name="${tool_check%%:*}"
    val="${tool_check#*:}"
    if [ -z "$val" ] || [ ! -e "$val" ]; then
        echo "ERROR: $name not found (checked Android SDK and $FALLBACK_TOOLS_DIR)" >&2
        exit 1
    fi
done
if [ -z "$D8" ] || [ ! -x "$D8" ]; then
    if [ -z "$R8_JAR" ] || [ ! -f "$R8_JAR" ]; then
        echo "ERROR: d8 / r8.jar not found" >&2
        exit 1
    fi
fi

# 3. Build third_party/voyah-ui-lib if needed
if [ ! -f "$LIB_JAR" ]; then
    echo "[0/7] Building third_party/voyah-ui-lib..."
    bash "$LIB_DIR/scripts/build_lib.sh"
fi

# 4. Copy Apple Music login fix script into assets if present
AM_SCRIPT="$ROOT_DIR/tools/apple-music-login/apple_music_login_fix.js"
if [ -f "$AM_SCRIPT" ]; then
    mkdir -p "$ASSETS_DIR"
    cp "$AM_SCRIPT" "$ASSETS_DIR/apple_music_login_fix.js"
fi

echo "========================================================"
echo "  Building FridaHookManager.apk"
echo "  Java:        $(javac -version 2>&1)"
echo "  aapt2:       $AAPT2"
echo "  android.jar: $ANDROID_JAR"
echo "  voyah-ui-lib: $LIB_JAR"
echo "========================================================"

rm -rf "$WORK_DIR" "$FINAL_APK"
mkdir -p "$WORK_DIR/gen" "$WORK_DIR/classes" "$WORK_DIR/lib_classes" "$WORK_DIR/dex" "$BUILD_DIR"

# Step 1: Compile resources (library + app)
echo "[1/7] Compiling resources with aapt2..."
"$AAPT2" compile --dir "$LIB_DIR/src/main/res" -o "$WORK_DIR/lib_res.zip"
"$AAPT2" compile --dir "$RES_DIR" -o "$WORK_DIR/app_res.zip"

# Step 2: Link resources (app overlays library, generate both R.java files)
echo "[2/7] Linking resources with aapt2..."
ASSETS_ARGS=()
if [ -d "$ASSETS_DIR" ] && [ -n "$(ls -A "$ASSETS_DIR" 2>/dev/null)" ]; then
    ASSETS_ARGS=(-A "$ASSETS_DIR")
fi

"$AAPT2" link \
    --auto-add-overlay \
    -I "$ANDROID_JAR" \
    --manifest "$MANIFEST" \
    --extra-packages dev.anomalyy.voyahlibui \
    --java "$WORK_DIR/gen" \
    "${ASSETS_ARGS[@]}" \
    -o "$WORK_DIR/unsigned.apk" \
    "$WORK_DIR/lib_res.zip" \
    "$WORK_DIR/app_res.zip"

# Step 3: Compile Java 8 sources
echo "[3/7] Compiling Java sources (Java 8)..."
APP_JAVA_FILES="$(find "$SRC_DIR" "$WORK_DIR/gen" -name "*.java")"
javac -cp "$ANDROID_JAR:$LIB_JAR" \
    -source 8 -target 8 \
    -encoding UTF-8 \
    -d "$WORK_DIR/classes" \
    $APP_JAVA_FILES

# Step 4: Extract voyah-ui-lib classes and EXCLUDE dev/anomalyy/voyahlibui/R*.class
echo "[4/7] Preparing library classes (excluding R*.class)..."
(cd "$WORK_DIR/lib_classes" && jar xf "$LIB_JAR")
rm -f "$WORK_DIR/lib_classes/dev/anomalyy/voyahlibui/R.class" \
      "$WORK_DIR"/lib_classes/dev/anomalyy/voyahlibui/R\$*.class

# Step 5: Convert bytecode to classes.dex with D8
echo "[5/7] Running d8..."
ALL_CLASSES="$(find "$WORK_DIR/classes" "$WORK_DIR/lib_classes" -name "*.class")"
if [ -n "$D8" ] && [ -x "$D8" ]; then
    "$D8" --min-api 28 --lib "$ANDROID_JAR" --output "$WORK_DIR/dex" $ALL_CLASSES
else
    java -cp "$R8_JAR" com.android.tools.r8.D8 \
        --min-api 28 --lib "$ANDROID_JAR" --output "$WORK_DIR/dex" $ALL_CLASSES
fi

# Step 6: Package classes.dex and zipalign
echo "[6/7] Packaging & aligning APK..."
cp "$WORK_DIR/unsigned.apk" "$WORK_DIR/with_dex.apk"
(cd "$WORK_DIR/dex" && zip -q "$WORK_DIR/with_dex.apk" classes.dex)
"$ZIPALIGN" -f -p 4 "$WORK_DIR/with_dex.apk" "$WORK_DIR/aligned.apk"

# Step 7: Sign APK (release env vars or debug keystore fallback)
echo "[7/7] Signing APK with apksigner..."
if [ -n "${ANDROID_KEYSTORE:-}" ] && [ -f "$ANDROID_KEYSTORE" ]; then
    KEYSTORE="$ANDROID_KEYSTORE"
    KS_PASS="${ANDROID_KEYSTORE_PASS:?ANDROID_KEYSTORE_PASS must be set with ANDROID_KEYSTORE}"
    KEY_ALIAS="${ANDROID_KEY_ALIAS:?ANDROID_KEY_ALIAS must be set with ANDROID_KEYSTORE}"
    KEY_PASS="${ANDROID_KEY_PASS:-$KS_PASS}"
    SIGN_MODE="release"
else
    KEYSTORE="$HOME/.android/debug.keystore"
    KS_PASS="android"
    KEY_ALIAS="androiddebugkey"
    KEY_PASS="android"
    SIGN_MODE="debug"
    if [ ! -f "$KEYSTORE" ]; then
        echo "Generating debug keystore at $KEYSTORE..."
        mkdir -p "$HOME/.android"
        keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android -alias androiddebugkey \
            -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
            -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
    fi
fi

"$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KS_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --out "$FINAL_APK" \
    "$WORK_DIR/aligned.apk"

"$APKSIGNER" verify --print-certs "$FINAL_APK" | head -n 4

echo "--------------------------------------------------------"
echo "  BUILD SUCCESSFUL ($SIGN_MODE signature)!"
echo "  Output: $FINAL_APK"
echo "  Size:   $(du -h "$FINAL_APK" | cut -f1)"
echo "--------------------------------------------------------"
