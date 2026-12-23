# SealDrop for Android

Native Android app for [SealDrop](https://sealdrop.io) — built with Kotlin, Jetpack Compose, and zero proprietary blobs (no Google Play Services, no ML Kit, no Firebase, no telemetry). Designed to be Obtainium, GrapheneOS, and F-Droid friendly.

## Features

- **Send**: Pick files or share directly via Android Share Sheet (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`), stream-encrypt with AES-256-GCM (`stream-v1`) inside a Foreground Service, optional size padding (`standard` / `enhanced` / `maximum`), passphrase or access code protection, encrypted note, revoke/delete link, QR code, and 10-minute device handoff code.
- **Receive Drops**: Create post-quantum **X-Wing** (`ML-KEM-768 + X25519`) receive drops, store owner keys encrypted in hardware-backed **Android Keystore**, inspect/decrypt received files (`xwing-v1` and legacy `p256-v1`), and upload files into external `/r/<dropId>` drops.
- **Open / Download**: Paste SealDrop URLs or 15-character handoff codes, scan QR codes locally via **CameraX + ZXing** (100% FOSS), verify chained SHA-256 before committing to `Downloads`, and inspect/revoke `/s/<id>/delete` links.
- **Settings**: Custom self-hosted server origin (`https://` required for remote hosts), SealDrop Plus `sdp_v1` token stored in Keystore, `FLAG_SECURE` screenshot blocking, vault wipe, and EN/CS/MK localization.

## Cryptography

- Symmetric stream encryption: `AES-256-GCM` (`stream-v1`, 10 MiB chunks, chained SHA-256 integrity)
- Receive key exchange: `X-Wing` (`ML-KEM-768 + X25519`, via BouncyCastle 1.87) + legacy `ECDH P-256`
- Passphrase / handoff wrapping: `PBKDF2-HMAC-SHA256`
- Local vault: `AndroidKeyStore` AES-256-GCM with `allowBackup="false"` and extraction rules excluding all files

## Build Locally

Requirements: JDK 21 and Android SDK 37.2 (`platforms;android-37.2`, `build-tools;36.0.0`).

```bash
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk

# Run unit tests + interop vectors + lint + assemble debug & release APKs
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --no-daemon

# Pure-JDK core crypto/API tests without Android SDK
./gradlew :core:test -Psealdrop.coreOnly=true --no-daemon
```

## Try on an Android Emulator (macOS Apple Silicon)

1. Download `sealdrop-android-debug-apk` from the latest GitHub Actions `CI` run (or build locally above):
   ```bash
   gh run download --repo sealdrop/sealdrop-android -n sealdrop-android-debug-apk
   ```
2. Install Android Studio Device Manager **or** use Homebrew CLI tools:
   ```bash
   brew install --cask android-commandlinetools
   sdkmanager "platform-tools" "emulator" "platforms;android-35" "system-images;android-35;default;arm64-v8a"
   avdmanager create avd -n sealdrop_api35 -k "system-images;android-35;default;arm64-v8a"
   emulator -avd sealdrop_api35 &
   ```
3. Install and launch:
   ```bash
   adb install -r app-debug.apk
   adb shell am start -n io.sealdrop.app/.MainActivity
   ```

## License

See [LICENSE](LICENSE).
