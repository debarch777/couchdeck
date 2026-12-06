#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROJECT_DIR="$ROOT_DIR/android"
APP_SRC="$PROJECT_DIR/app/src/main"
BUILD_DIR="$PROJECT_DIR/build"

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
SDK_JAR="${ANDROID_JAR:-$(ls -d "$SDK_DIR"/platforms/android-*/android.jar | sort -V | tail -n1)}"
BUILD_TOOLS="${BUILD_TOOLS:-$(ls -d "$SDK_DIR"/build-tools/* | sort -V | tail -n1)}"
JAVAC_BIN="${JAVAC_BIN:-$(command -v javac)}"
KEYSTORE="${KEYSTORE_PATH:-$PROJECT_DIR/debug.keystore}"

if [[ ! -f "$KEYSTORE" ]]; then
    echo "Generating local debug keystore at $KEYSTORE ..."
    keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android \
        -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=CouchDeck Debug,O=CouchDeck,C=US" >/dev/null 2>&1
fi

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/bin"

echo "=== 1. Compiling Resources ==="
"$BUILD_TOOLS/aapt2" compile --dir "$APP_SRC/res" -o "$BUILD_DIR/compiled_res.zip"

echo "=== 2. Linking Resources ==="
"$BUILD_TOOLS/aapt2" link \
    --min-sdk-version 26 \
    --target-sdk-version 36 \
    --version-code 4 \
    --version-name "2.2.0" \
    --manifest "$APP_SRC/AndroidManifest.xml" \
    -A "$APP_SRC/assets" \
    -I "$SDK_JAR" \
    -o "$BUILD_DIR/base.apk" \
    --java "$BUILD_DIR/gen" \
    --auto-add-overlay \
    "$BUILD_DIR/compiled_res.zip"

echo "=== 3. Compiling Java Sources ==="
find "$APP_SRC/java" -name "*.java" > "$BUILD_DIR/sources.txt"
find "$BUILD_DIR/gen" -name "*.java" >> "$BUILD_DIR/sources.txt"

"$JAVAC_BIN" --release 11 \
    -cp "$SDK_JAR" \
    -d "$BUILD_DIR/bin" \
    @"$BUILD_DIR/sources.txt"

echo "=== 4. Converting to DEX ==="
mapfile -t CLASS_FILES < <(find "$BUILD_DIR/bin" -name "*.class")
"$BUILD_TOOLS/d8" --min-api 26 --lib "$SDK_JAR" "${CLASS_FILES[@]}" --output "$BUILD_DIR/bin/"

echo "=== 5. Packaging DEX into APK ==="
(cd "$BUILD_DIR" && zip -qj base.apk bin/classes.dex)

echo "=== 6. Zipalign APK ==="
"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/base.apk" "$BUILD_DIR/aligned.apk"

echo "=== 7. Signing APK ==="
"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-pass pass:android \
    --ks-key-alias androiddebugkey \
    --key-pass pass:android \
    --out "$PROJECT_DIR/CouchDeck.apk" \
    "$BUILD_DIR/aligned.apk"

echo "=== BUILD SUCCESSFUL ==="
ls -lh "$PROJECT_DIR/CouchDeck.apk"
