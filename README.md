# SealDrop for Android

Native Android app for [SealDrop](https://sealdrop.io) — built with Kotlin, Jetpack Compose, and zero proprietary blobs (no Google Play Services, no ML Kit, no Firebase, no telemetry). Designed to be Obtainium, GrapheneOS, and F-Droid friendly.

## Install

- **Direct APK (GitHub Releases):** [Latest signed release](https://github.com/sealdrop/sealdrop-android/releases/latest)
  - Release signing SHA-256: `DF:A5:29:F5:0C:4D:8C:EC:88:23:72:3D:2C:0C:66:62:F2:DB:52:00:FB:18:DC:92:B9:A3:D0:DE:12:37:75:82`
- **Obtainium (1-tap auto-updates):** [Add SealDrop in Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.sealdrop.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fsealdrop%2Fsealdrop-android%22%2C%22author%22%3A%22sealdrop%22%2C%22name%22%3A%22SealDrop%22%7D)
- **Official Self-Hosted F-Droid Repo (F-Droid / Droid-ify / Neo Store):**
  - 1-tap add link: `fdroidrepos://sealdrop.github.io/sealdrop-android/fdroid/repo?fingerprint=D43991484236EACFC9DD4D836073CCDA6E1BF978360B55540B2D54FBB2F013B1`
  - Repo URL: `https://sealdrop.github.io/sealdrop-android/fdroid/repo`
  - Repo SHA-256 fingerprint: `D43991484236EACFC9DD4D836073CCDA6E1BF978360B55540B2D54FBB2F013B1`
  - More install info & scannable QR code: [sealdrop.io/apps#android-install](https://sealdrop.io/apps#android-install)
- **Looking for iPhone / iPad?**

  [![Download on the App Store](https://img.shields.io/badge/Download_on_the-App_Store-000000?logo=apple&logoColor=white&style=for-the-badge)](https://apps.apple.com/app/sealdrop/id6850265179)

## Features

- **Send**: Pick files or share directly via Android Share Sheet (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`), stream-encrypt with AES-256-GCM (`stream-v1`) inside a Foreground Service, optional size padding (`standard` / `enhanced` / `maximum`), passphrase or access code protection, encrypted note, revoke/delete link, QR code, and 10-minute device handoff code.
- **Receive Drops & Personal Sealed Inbox**: Create post-quantum **X-Wing** (`ML-KEM-768 + X25519`) temporary drops and reusable **Personal Sealed Inboxes** (`/to/<id>#fp=...` or `/to/@<domain>` via `_sealdrop.<domain>` DNS TXT), store owner keys and paired-device public targets encrypted in hardware-backed **Android Keystore**, get local zero-knowledge arrival notifications via `/owner/summary` (zero FCM/Play Services), manage pause/rename/PIN/burn controls, inspect/decrypt received files (`xwing-v1` and legacy `p256-v1`), upload to external `/r/` or `/to/` links, and send in 1 tap from the Send to Device strip.
- **Open / Download**: Paste SealDrop URLs (`/s/`, `/r/`, `/to/`) or 15-character handoff codes, open verified App Links, scan QR codes locally via **CameraX + ZXing** (100% FOSS), verify chained SHA-256 before committing to `Downloads`, and inspect/revoke `/s/<id>/delete` links.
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
