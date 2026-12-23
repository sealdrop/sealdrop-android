# Security Policy

## Reporting a Vulnerability

If you discover a security vulnerability in SealDrop for Android, please email **security@sealdrop.io** (or **support@sealdrop.io**). Do not open a public issue with exploit details.

Please include:
- A concise description of the issue and affected version
- Steps to reproduce or a minimal proof of concept
- Any suggested remediation

## Security Model

- All file encryption, decryption, metadata protection, and integrity verification run locally on-device.
- Private keys for Receive Drops and optional Plus tokens are encrypted with hardware-backed Android Keystore AES-256-GCM keys (`android:allowBackup="false"`).
- No Google Play Services, ML Kit, Firebase, or analytics SDKs are included.
