# Changelog

## 0.2.6 (2026-12-25)

- Fixed Direct P2P `awaitLowWater()` lost-wakeup deadlock, committed downloads before sending `ack` to prevent premature post-`ack` cancellation, handled interactive Turnstile cancellation cleanly, and handled already-open WebRTC DataChannels.
- Fixed duplicate `DeviceLinkModalSheet`, Sync Same Inbox error/Retry UI, `BeamProgressCard` cancellation & knock-failure states, cross-origin knock room routing, stale knock auto-dismissal, and split `openLoadJob` / `receiveLoadJob` to prevent stuck spinners.
- Added `sealdrop://` custom-scheme intent filter (`link`, `to`, `p`, `pair`), `ACTION_SEND` sync-code recognition, incoming Wi-Fi LAN progress/cancel banner, LAN discovery reconnect/re-advertise/re-match fixes, and blocked vault-mutating actions if keystore load fails.
- Added system `BackHandler` on Receive drill-ins, `POST_NOTIFICATIONS` prompt on inbox creation/import, in-sheet Inbox Settings feedback, `inboxPollPrefs` sync on delete, Camera permission re-check on `ON_RESUME`, and stale `inbox_`/`beam_send_`/`lan_recv_` cache cleanup.

## 0.2.5 (2026-12-25)

- Added Direct P2P (WebRTC) sending & receiving via a zero-bloat hidden system `WebView` bridge with `/p/` App Links and golden-vector-verified `:core` crypto.
- Added 100% FOSS `WorkManager` periodic background inbox arrival alerts (`GET /api/inbox/:id/owner/summary`, zero FCM / Play Services).
- Added **free-tier Device Mesh**: Two-Way Pairing QR + owner-key sync, Zero-Knowledge P2P Knock with 1-tap inbox fallback, and opt-in Private LAN Discovery (`_sealdrop._tcp.`) with Direct LAN TCP streaming.
- Redesigned Personal Inbox with 3-step onboarding, files-first owner card + Settings bottom sheet, Paired Devices management in Settings, XXE-free `expat` API-level checker, and full `en`/`cs`/`mk` localization.

## 0.2.4 (2026-12-24)

- Added Personal Sealed Inbox & 1-tap cross-device pairing with `/to/` App Links and custom-domain `/to/@domain` DNS TXT resolution (full 32-byte SHA-256 fingerprint verification).
- Added passive zero-knowledge arrival notifications (100% FOSS, zero FCM / Play Services) via `/owner/summary` without resetting inactivity timers.
- Added Free (`1`) and Plus (`5`) personal inbox caps, full `en`/`cs`/`mk` inbox localization, and fixed nested card layout and deprecated icon warnings.

## 0.2.3 (2026-12-24)

- Include 5 Fastlane `1080x2400` phone screenshots (`en-US/images/phoneScreenshots/1.png`–`5.png`) in the tagged release for F-Droid.

## 0.2.2 (2026-12-24)

- Disable Android Gradle Plugin `dependenciesInfo` (`includeInApk = false`, `includeInBundle = false`) to strip the proprietary Google Play `DEPENDENCY_INFO_BLOCK` for F-Droid and reproducible builds.
- Add Fastlane metadata (`en-US`, `cs-CZ`, `mk-MK`), `512x512` app icon, `1024x500` feature graphic, and release changelog for F-Droid.
- Enforce absence of `DEPENDENCY_INFO_BLOCK` in `scripts/check-api-levels.py` across both CI and Release workflows.

## 0.2.1 (2026-12-24)

- Add silent in-app hidden `WebView` Cloudflare Turnstile verification for `sealdrop.io` Send and Receive Drop authorizations (mirrors iOS/macOS; no external browser switch).
- Automatically reveal a dark Liquid Aurora interactive verification card only when Cloudflare requests user interaction, while keeping external browser auth as fallback for custom servers or devices without WebView.
- Keep `@JavascriptInterface` bridge methods intact under R8.

## 0.2.0 (2026-12-23)

- **API-26 guardrails:** Compile `:core` with `-Xjdk-release=8` and verify compiled debug + release APKs against Android `api-versions.xml` (`scripts/check-api-levels.py`) in CI.
- **Security:** Scope SealDrop Plus tokens to their verified origin (never sent to third-party `/r/` drops or after server switch), validate `verification_url` origin/scheme, move secret notes out of `FileProvider` into wiped `secret_tmp/`, reject internal self-referential `ACTION_SEND` URIs, harden handoff code validation & fixed KDF iterations, reject invalid ports / remote cleartext links, and disable IME autocorrect/dictionary learning on secret fields.
- **Vault & transfers:** Refuse overwriting an unreadable vault (surface recovery banner + delete Keystore alias on wipe), run transfers on app scope surviving Activity finishes, fix OkHttp/crypto cancellation & zombie transfer races, stream hashing/encryption in constant 64 KiB buffers, retry transient part uploads & auth polls, check free space, sweep stale cache files on startup, share a single `OkHttpClient`, move PBKDF2/X-Wing off Main thread, handle Android 15 `dataSync` `onTimeout`, and isolate per-file Owner Inbox decryption errors.
- **UI, QR & pickers:** Fix CameraX `onDispose` blocking ANR/race and YUV stride decoding, guard picker/QR/clipboard crashes, prevent accidental dismissal of `SendResultModalSheet`, reset draft note/passphrase/access code after sending, add `imePadding()` + scrollable `SecretTextComposerSheet`, show inline sheet feedback, fix Android 8–9 `FileProvider` share grants, add Owner Inbox refresh, and wire unused `strings.xml` translations.

## 0.1.1 (2026-12-23)

- Fix `NoSuchMethodError` (`URLEncoder.encode(String, Charset)`) on Android 8–12 (API 26–32) when launching browser verification for Send and Receive Drops.
- Match Snackbar styling to the dark Liquid Aurora theme.

## 0.1.0 (2026-12-23)

- Initial public release of SealDrop for Android (`io.sealdrop.app`, Kotlin + Jetpack Compose, 100% FOSS).
- Streaming `AES-256-GCM` (`stream-v1`) Send with Android Share Sheet, Foreground Service progress/cancel, padding levels, passphrase/access code, encrypted note, revoke/delete links, QR code, and 10-minute handoff codes.
- Post-quantum **X-Wing** (`ML-KEM-768 + X25519`) Receive Drops with hardware-backed Android Keystore Vault, Owner Inbox (`xwing-v1` + legacy `p256-v1`), and external `/r/<dropId>` drop uploads.
- Unified Open screen with paste, CameraX + ZXing QR scanner, chained SHA-256 verification before saving to Downloads, and `/s/<id>/delete` revocation.
- Settings for self-hosted server origin, SealDrop Plus `sdp_v1` token, `FLAG_SECURE`, vault wipe, and EN/CS/MK localization.
