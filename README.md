<div align="center">

<img src="assets/hero-banner.png" alt="CouchDeck Banner" width="100%" />

<br />

# CouchDeck

**Turn any Android phone (or Linux laptop) into a `<10ms` Wi-Fi ADB, Zero-ADB Bluetooth HID, IR Blaster & Live H.264 Touchscreen Video Streamer for Fire TV & Android TV.**

[![Build & Test APK](https://github.com/debarch777/couchdeck/actions/workflows/build.yml/badge.svg)](https://github.com/debarch777/couchdeck/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/debarch777/couchdeck?color=38bdf8&style=flat-square)](https://github.com/debarch777/couchdeck/releases)
[![APK Size](https://img.shields.io/badge/APK%20Size-~128%20KB-22c55e?style=flat-square)](https://github.com/debarch777/couchdeck/releases)
[![Zero Dependencies](https://img.shields.io/badge/Dependencies-Zero-f97316?style=flat-square)](#architecture)
[![License: MIT](https://img.shields.io/badge/License-MIT-a855f7?style=flat-square)](LICENSE)

[Download APK](https://github.com/debarch777/couchdeck/releases/latest) · [Screenshots](#-live-previews) · [Comparison](#-why-couchdeck-vs-alternatives) · [Quick Start](#-quick-start) · [Build from Source](#-build-from-source)

</div>

---

## Why CouchDeck?

Lost your Fire TV or Android TV remote? Tired of remote apps that either lag `1 second` per D-pad tap, break when you turn off ADB, skip keyboard voice typing, or force you to sideload bloated companion apps onto your TV?

**CouchDeck** packs **four hardware & network remote engines + low-latency live touchscreen video streaming** into a **~128 KB zero-dependency Android APK** (plus companion Python Web & Linux BLE HID servers):

* **Walking away from the TV with Bluetooth earbuds in?** Tap **Watch** to stream your TV's video live to your phone (`480p` / `540p` / `720p` H.264 @ ~30fps) and control it directly like a touchscreen — **without interrupting playback on the TV**.
* **No ADB enabled?** Switch to **Bluetooth HID Hardware Remote** (works even with phone **Wi-Fi OFF**) or **Built-in Phone IR Blaster** for TV Power/Volume/Input.
* **Hate typing on a TV D-pad grid?** Open **Voice & Keys** to use **Direct Voice Typing / Voice Commands** *or* type/dictate straight through **your phone keyboard's built-in mic (Gboard / voice IME)** with smart composing-span live sync.

---

## 📸 Live Previews

<div align="center">
<table>
<tr>
<td align="center" width="38%">
<img src="assets/preview-remote.png" alt="CouchDeck Remote Tab" width="280" />
<br /><sub><b>1. Remote Control (&lt;10ms Persistent Engine)</b><br/>D-Pad (hold-repeat), Swipe Pad, Mouse, Playback, Volume, Quick Voice/Keys/Watch bar</sub>
</td>
<td align="center" width="62%">
<img src="assets/preview-stream-touch.png" alt="CouchDeck Live Touchscreen Stream" width="540" />
<br /><sub><b>2. Live H.264 Video Mirror + Direct Touchscreen Control</b><br/>Switchable <code>Touch</code> / <code>Mouse</code> / <code>D-Pad</code> / <code>View Lock</code> · 480p/540p/720p · Fullscreen Landscape</sub>
</td>
</tr>
</table>
</div>

---

## ⚡ Why CouchDeck vs. GitHub Alternatives

| Feature | **CouchDeck** | BT-Only HID Remotes *(e.g. android-bt-remote, ghost-hid)* | ADB-Only Remotes *(e.g. firestick_adb_remote)* | Companion Dual-App Streamers *(e.g. TVCompanion)* | Web ADB Workbenches *(e.g. tvdeck)* |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Native Pocket Android App** | ✅ (~128 KB) | ✅ | ✅ | ✅ | ❌ Browser only |
| **Input Latency (`<10ms` persistent daemon vs `adb input`)** | ✅ `FireInput` loop | ✅ BT HID | ❌ ~500–1000ms spawn lag | ✅ | ✅ / varies |
| **Zero-TV-App-Install Live Video Stream (H.264)** | ✅ `SurfaceControl` + `MediaCodec` | ❌ | ❌ | ❌ Needs TV APK + popup | ⚠️ Screenshots / Web |
| **Direct Touchscreen + Mouse + D-Pad ON Live Video** | ✅ 4-mode overlay | ❌ | ❌ | ⚠️ Basic | ⚠️ Browser mouse |
| **Zero-ADB Bluetooth HID Mode (Works w/ Wi-Fi OFF)** | ✅ `BluetoothHidDevice` | ✅ | ❌ | ❌ | ❌ |
| **Built-in Phone IR Blaster (TV Power/Vol/Input)** | ✅ `ConsumerIrManager` | ❌ | ❌ | ❌ | ❌ |
| **Phone Keyboard + Gboard Voice Typing Live Sync** | ✅ Composing-span diff | ⚠️ Basic typing | ⚠️ Basic `input text` | ❌ | ❌ |
| **In-App Voice Typing + Smart Voice Commands** | ✅ `SpeechRecognizer` | ❌ | ❌ | ❌ | ❌ |
| **TV App Launcher, Live Screenshot & Sleep Timer** | ✅ (ADB mode) | ❌ | ⚠️ Partial | ⚠️ Partial | ✅ |
| **Linux Laptop Web + BLE HID (`0x1812`) Companions** | ✅ Included | ❌ | ❌ | ❌ | ✅ Web only |

---

## ✨ Complete Feature Set

### 1. Four Control Engines in One App
1. **Direct Wi-Fi ADB (`AdbTcpClient`)**: Pure-Java AOSP ADB TCP client with per-device 2048-bit RSA keys, automatic mDNS (`_adb._tcp.`) discovery, and a persistent `app_process` injector (`FireInput`) for `<10ms` D-pad, hold-to-repeat scrolling, fast `DELS`, and UTF-8 text injection.
2. **Bluetooth HID Hardware Remote (`BluetoothHidTransport`)**: Official Android `BluetoothHidDevice` composite descriptor (**Keyboard + Consumer Control Media/Remote + Mouse**). Works with **no ADB** and **no Wi-Fi** on Fire TV, Android TV, Smart TVs, and PCs after standard one-time Bluetooth pairing.
3. **Built-in IR Blaster (`IrBlasterHelper`)**: Uses phone `ConsumerIrManager` with NEC, Samsung32, and Sony SIRC protocols (LG, Samsung, Sony, TCL/Mi, Hisense) for physical TV Power, Volume, Mute, and HDMI Input.
4. **Laptop Bridge HTTP (`BridgeClient`)**: Relays commands & H.264 streams through `laptop/fire_remote_server.py` when controlling via an already-authorized laptop.

### 2. Live Low-Latency Video Streaming + Touchscreen Control
* **Zero TV App Required**: Uses `SurfaceControl.createDisplay` + `MediaCodec("video/avc")` Constrained Baseline (zero B-frames) streamed via ADB `exec:` directly into hardware `MediaCodec` on your phone (`LiveStreamActivity`).
* **Non-Disruptive**: Starts silently in the background without pausing, switching, or interrupting whatever show you are watching on your TV/monitor.
* **4 Control Modes on the Live Video**:
  * **Touch**: Pixel-mapped `SOURCE_TOUCHSCREEN` (`TD` / `TM` / `TU` / `TC`) with coalesced 45Hz move streaming so tapping, holding/long-press, dragging, seekbar scrubbing, and fling scrolling work smoothly even on weaker Wi-Fi. Two-finger tap = **Back**.
  * **Mouse**: Tap anywhere to move cursor and left-click (great for TV launchers that ignore touch), drag to scroll wheel, long-press-drag.
  * **D-Pad**: Swipe gestures anywhere on video (`Up`/`Down`/`Left`/`Right`, tap `OK`, two-finger tap `Back`).
  * **View Lock**: Locks touches so carrying your phone won't pause or exit your show.
* **Quality Switcher & Auto-Cleanup**: Toggle `480p` / `540p` / `720p` anytime; closing the viewer immediately terminates the TV-side encoder cleanly.

### 3. Voice Typing & Phone Keyboard Sync
* **Direct Mic Button**: Supports both **Voice Type** (dictate straight into focused TV search boxes, with optional Auto-Enter) and **Voice Command** (*"Open YouTube"*, *"Search Interstellar"*, *"Search YouTube for lo-fi"*, *"Pause"*, *"Volume up"*, *"Go home"*, *"Sleep"*).
* **Phone Keyboard + Keyboard Mic Live Sync**: Uses standard Android text input flags so Gboard / system keyboards display their built-in **keyboard voice typing mic**. Smart `BaseInputConnection` composing-span diffing streams committed words live and reconciles voice revisions cleanly.

### 4. Apps, Numpad & TV Tools
* **Dynamic TV App Grid**: Lists installed Leanback & standard apps with search filter, tap-to-launch, and long-press **Force Stop / App Info**.
* **TV Numpad & Extra Keys**: `0–9`, `CH+/−`, `Guide`, `Info`, `Captions (CC)`, `Page ▲/▼`, `Recents`, `Esc`, and color keys.
* **Live Screenshot Peek & Sleep Timer**: Capture instant screenshots or set a `15m / 30m / 60m / 90m` auto-sleep timer.

---

## 🏗 Architecture

```mermaid
flowchart LR
    Phone["📱 CouchDeck Android App (~128 KB)"]

    subgraph Transports["4 Native Transports"]
        ADB["Direct Wi-Fi ADB\n(RSA-2048 TCP:5555)"]
        BT["Bluetooth HID\n(Kbd + Consumer + Mouse)"]
        IR["Phone IR Blaster\n(NEC / Samsung / Sony)"]
        Bridge["Laptop Bridge\n(HTTP :8765)"]
    end

    subgraph TV["📺 Fire TV / Android TV"]
        Input["FireInput (app_process)\n<10ms Key / Touch / Mouse"]
        Stream["FireStream (app_process)\nSurfaceControl → H.264 AVC"]
        BTStack["OS Bluetooth HID Host"]
        TVIr["Physical TV IR Sensor"]
    end

    Phone --> ADB
    Phone --> BT
    Phone --> IR
    Phone --> Bridge
    Bridge --> Input
    Bridge --> Stream
    ADB -->|"shell: persistent pipe"| Input
    ADB -->|"exec: FST1 video stream"| Stream
    BT -->|"No ADB / No Wi-Fi"| BTStack
    IR -->|"Power / Vol / Input"| TVIr
```

---

## 🚀 Quick Start

### Option A: Android Phone App (Recommended)
1. Download **`CouchDeck.apk`** from [Releases](https://github.com/debarch777/couchdeck/releases/latest) and install it on your Android phone (Android 8.0+ / API 26+).
2. **Choose your mode** in the top status pill:
   * **Direct Wi-Fi ADB**: Enable *ADB Debugging* on your TV (`Settings → My Fire TV / Developer Options`). CouchDeck auto-discovers your TV over Wi-Fi (`_adb._tcp.`). Approve the one-time *"Allow USB Debugging?"* prompt on your TV matching the MD5 fingerprint shown in CouchDeck.
   * **Bluetooth HID (No ADB / No Wi-Fi)**: Tap *Make Phone Bluetooth Discoverable (120s)* in CouchDeck and pair **`CouchDeck Remote`** once in your TV's Bluetooth settings.
   * **IR Blaster**: Open **TV & Tools**, select your TV brand, and point your phone at the TV.

### Option B: Linux Laptop Companions (Zero-Install Web & BLE HID)
```bash
git clone https://github.com/debarch777/couchdeck.git
cd couchdeck

# 1. Wi-Fi ADB Web Remote + Phone Bridge + Live Video Stream (http://127.0.0.1:8765)
./laptop/start_laptop_remote.sh

# 2. Or Zero-ADB BlueZ BLE HID Remote (http://127.0.0.1:8766, advertises as "CouchDeck HID")
python3 laptop/ble_hid_remote.py
```

---

## 🛠 Build from Source

No Gradle daemon or third-party dependencies required — builds directly with Android SDK `aapt2` + `javac` + `d8` + `apksigner` in ~2 seconds:

```bash
# Requires JDK 11+, Android SDK (platforms/android-36 & build-tools/35.0.0), and zip
./helper/build_dex.sh      # Compiles FireInput + FireStream into assets/fire_input.dex
./android/build.sh         # Builds & signs android/CouchDeck.apk
```

Run host unit tests (HID descriptor balance, ASCII-to-HID, IR frame timings, Touch coordinate clamping):
```bash
mkdir -p helper/test_out
javac -cp "$ANDROID_HOME/platforms/android-36/android.jar" -d helper/test_out \
  android/app/src/main/java/com/couchdeck/remote/HidReportHelper.java \
  android/app/src/main/java/com/couchdeck/remote/IrBlasterHelper.java \
  android/app/src/main/java/com/couchdeck/remote/StreamTouchOverlay.java \
  helper/HostUnitTests.java
java -cp "helper/test_out:$ANDROID_HOME/platforms/android-36/android.jar" HostUnitTests
```

---

## 🔒 Transparency, Limitations & Legal Notice

* **Pairing prerequisites**: Direct ADB mode requires ADB Debugging enabled and explicitly authorized once on the TV. Bluetooth HID mode requires a standard one-time Bluetooth pairing in TV settings.
* **DRM (`FLAG_SECURE`)**: Live Video Streaming mirrors standard Android surfaces (`SurfaceControl`) cleanly for apps like YouTube, Kodi, VLC, browsers, and open media players. Hardware DRM-protected video streams (`FLAG_SECURE`, such as Netflix/Prime Video DRM layers) remain black/protected as enforced by Android OS.
* **Trademark Disclaimer**: *Amazon, Fire TV, and Fire Stick are trademarks of Amazon.com, Inc. Android and Android TV are trademarks of Google LLC. CouchDeck is an independent open-source project and is not affiliated with, endorsed by, or sponsored by Amazon or Google.*
* **License**: Released under the [MIT License](LICENSE).
