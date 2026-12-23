# Changelog

## 0.1.1 (2026-12-23)

- Fix `NoSuchMethodError` (`URLEncoder.encode(String, Charset)`) on Android 8–12 (API 26–32) when launching browser verification for Send and Receive Drops.
- Match Snackbar styling to the dark Liquid Aurora theme.

## 0.1.0 (2026-12-23)

- Initial public release of SealDrop for Android (`io.sealdrop.app`, Kotlin + Jetpack Compose, 100% FOSS).
- Streaming `AES-256-GCM` (`stream-v1`) Send with Android Share Sheet, Foreground Service progress/cancel, padding levels, passphrase/access code, encrypted note, revoke/delete links, QR code, and 10-minute handoff codes.
- Post-quantum **X-Wing** (`ML-KEM-768 + X25519`) Receive Drops with hardware-backed Android Keystore Vault, Owner Inbox (`xwing-v1` + legacy `p256-v1`), and external `/r/<dropId>` drop uploads.
- Unified Open screen with paste, CameraX + ZXing QR scanner, chained SHA-256 verification before saving to Downloads, and `/s/<id>/delete` revocation.
- Settings for self-hosted server origin, SealDrop Plus `sdp_v1` token, `FLAG_SECURE`, vault wipe, and EN/CS/MK localization.
