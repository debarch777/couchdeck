# Contributing to CouchDeck

Thank you for helping make **CouchDeck** the best open-source TV remote, live streamer, and controller!

## Development Setup

CouchDeck has **zero Gradle/Maven bloat** — everything builds directly from the Android SDK in ~2 seconds.

### Prerequisites
- JDK 11+ (tested on JDK 17 & 21)
- Android SDK (`platforms/android-36` and `build-tools/35.0.0` or newer)
- `zip`

### Build & Run Tests
```bash
# 1. Build the TV-side FireInput + FireStream DEX helper
./helper/build_dex.sh

# 2. Run host JVM unit tests (HID Report Map, IR pulses, Touch coordinates)
mkdir -p helper/test_out
javac -cp "$ANDROID_HOME/platforms/android-36/android.jar" -d helper/test_out \
  android/app/src/main/java/com/couchdeck/remote/HidReportHelper.java \
  android/app/src/main/java/com/couchdeck/remote/IrBlasterHelper.java \
  android/app/src/main/java/com/couchdeck/remote/StreamTouchOverlay.java \
  helper/HostUnitTests.java
java -cp "helper/test_out:$ANDROID_HOME/platforms/android-36/android.jar" HostUnitTests

# 3. Build & sign CouchDeck.apk
./android/build.sh
```

## Guidelines
- Keep dependencies at **zero** unless truly necessary — keeping the APK tiny (~128 KB) and dependency-free is a core goal.
- Never add code that bypasses device authorization prompts, DRM (`FLAG_SECURE`), or OS security boundaries.
- Include unit tests in `helper/HostUnitTests.java` for any new HID mappings, IR codes, or coordinate math.
