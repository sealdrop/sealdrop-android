# Contributing

Thank you for contributing to SealDrop for Android!

## Ground Rules

- Keep the app **100% FOSS** — do not introduce Google Play Services, ML Kit, Firebase, or proprietary telemetry SDKs.
- Keep cryptographic protocols byte-for-byte compatible with `@sealdrop/crypto` (`interop-vectors.json`).
- Run tests and lint before opening a pull request:
  ```bash
  ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
  ```
