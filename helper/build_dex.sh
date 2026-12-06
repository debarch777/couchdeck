#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
PLATFORM_JAR="${ANDROID_JAR:-$(ls -d "$SDK_DIR"/platforms/android-*/android.jar | sort -V | tail -n1)}"
BUILD_TOOLS="${BUILD_TOOLS:-$(ls -d "$SDK_DIR"/build-tools/* | sort -V | tail -n1)}"
JAVAC_BIN="${JAVAC_BIN:-$(command -v javac)}"

BUILD_DIR="$ROOT_DIR/helper/build"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR"

"$JAVAC_BIN" --release 8 -cp "$PLATFORM_JAR" -d "$BUILD_DIR" \
    "$ROOT_DIR/helper/FireInput.java" \
    "$ROOT_DIR/helper/FireStream.java"

"$BUILD_TOOLS/d8" --min-api 26 --lib "$PLATFORM_JAR" --output "$BUILD_DIR" "$BUILD_DIR"/*.class
mv "$BUILD_DIR/classes.dex" "$ROOT_DIR/helper/fire_input.dex"
cp "$ROOT_DIR/helper/fire_input.dex" "$ROOT_DIR/android/app/src/main/assets/fire_input.dex"
rm -rf "$BUILD_DIR"
echo "Built helper/fire_input.dex ($(wc -c < "$ROOT_DIR/helper/fire_input.dex") bytes)"
