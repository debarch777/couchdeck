# Security & Privacy Policy

## Design Principles
- **Zero Telemetry & Zero Cloud Servers**: CouchDeck runs 100% locally on your LAN, Bluetooth, or IR emitter. No analytics, tracking, or external APIs.
- **Per-Device RSA Keypair**: On first launch, CouchDeck generates a unique 2048-bit RSA keypair inside Android app-private storage (`getFilesDir()`). It displays the MD5 fingerprint so you can verify and explicitly approve the ADB connection on your TV screen.
- **No Security or DRM Bypass**:
  - ADB mode requires the user to enable ADB/Network Debugging in TV Developer Options and explicitly approve the trust dialog.
  - Bluetooth HID mode uses standard Android `BluetoothHidDevice` pairing in TV Bluetooth settings.
  - Live Video Streaming mirrors standard non-protected surfaces via `SurfaceControl`; OS-protected DRM (`FLAG_SECURE`) streams remain protected.

## Reporting a Vulnerability
Please open a GitHub Security Advisory or issue without posting private IP addresses or keys.
