# mobile-ble (Lightweight Flutter BLE Companion)

A lightweight, **zero-Firebase, Android-first Flutter** companion app (`omi_ai_companion`) built to connect **Omi Pendant / CV1**, **Omi Glass (ESP32-S3)**, and **DIY Seeed XIAO BLE Sense** hardware directly to any self-hosted `omi-ai` backend URL—without compiling or re-signing the upstream app just to escape `api.omi.me`.

## Platform Support Policy

- **Android (Primary / Real-Device Tested)**: First-class target verified on real Android phones paired with ESP32-S3 (Omi firmware) and Omi Pendant hardware. Includes Foreground Service lock-screen BLE keep-alive and **prebuilt `.apk` binaries distributed directly on GitHub Releases**.
- **iOS (Community / CI Compile-Check Only)**: Keeps `UIBackgroundModes: bluetooth-central` configuration and open-source GitHub Actions CI compile verification (`flutter build ios --no-codesign`), with no dedicated App Store signing or iOS release track. Community PRs for iOS enhancements are welcome.

## Core Capabilities

1. **Zero Firebase & Custom Endpoint First**: Configure any local LAN or private domain (`ws://` / `wss://.../v4/listen`) with local JWT login.
2. **Lock-Screen Background BLE Keep-Alive**:
   - **Android (Primary)**: Persistent Foreground Service (`flutter_foreground_task`) for uninterrupted screen-off audio streaming.
   - **iOS (CI Compile-Check)**: `UIBackgroundModes: bluetooth-central` configuration retained for community self-builds.
3. **Omi BLE GATT Audio Relay**:
   - Scans for Service `19b10000-e8f2-537e-4f6c-d104768a1214`
   - Reads active codec from `19b10002-e8f2-537e-4f6c-d104768a1214` (`0`=PCM16k, `1`=PCM8k, `10/11`=Mu-law, `20`=Opus 16k)
   - Subscribes to live notifications on `19b10001-e8f2-537e-4f6c-d104768a1214` and forwards audio packets over WebSocket
4. **Omi Glass Photo Reassembly**:
   - Configures snapshot interval via `19b10006-...`
   - Reassembles fragmented JPEG chunks from `19b10005-...` (2-byte sequence index + `0xFF 0xFF` EOF marker) and uploads completed frames to `POST /v1/vision/frames`
5. **Disconnect Resilience**: Local ring buffer caches audio chunks during temporary Wi-Fi/cellular drops and flushes via the idempotent offline upload API on reconnect.

## Distribution & Build

- **Prebuilt Android APK (Primary)**: Published directly under GitHub Releases starting with `v0.1.0` for instant sideloading on Android devices with zero local build setup.
- **iOS Open-Source CI Check**: Verified in GitHub Actions via unsigned compilation (`flutter build ios --no-codesign`); users needing an iOS build can sign locally with their own Apple Developer account.
- **Local Development (Android)**:
  ```bash
  cd mobile-ble
  flutter pub get
  flutter analyze
  flutter test
  flutter build apk --release
  ```
