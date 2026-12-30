# Security Policy

## Supported Versions

| Version | Supported |
| --- | --- |
| Latest signed release (GitHub Releases / Obtainium / F-Droid repo) | Yes |
| Older releases | No |

## Reporting a Vulnerability

**Do not open a public issue or pull request for a suspected security vulnerability.**

Please report vulnerabilities confidentially using either:

1. **GitHub Private Vulnerability Reporting (preferred):** [Submit a private advisory](https://github.com/sealdrop/sealdrop-android/security/advisories/new)
2. **Email:** [security@sealdrop.io](mailto:security@sealdrop.io) (see [`security.txt`](https://sealdrop.io/.well-known/security.txt))

### What to Include

- App version, Android OS version, and device model
- Clear reproduction steps or a minimal proof of concept
- Expected security impact and any suggested remediation

**Secret hygiene:** Never include real encryption keys, live URL fragments (`#key=`, `#sk=`, `#ot=`, `#fp=`), active drop or Personal Sealed Inbox owner links, `sdp_v1` Plus tokens, or files belonging to another person. Reproduce with dummy test data.

## Response & Disclosure

- We aim to acknowledge complete reports within **3 business days** and coordinate a fix and disclosure timeline once confirmed.
- SealDrop does not currently operate a paid bug bounty program.
- Good-faith security research following this policy and respecting user data will not face legal action from SealDrop.

## Scope

- **In scope:** On-device cryptography (`AES-256-GCM` `stream-v1`, hybrid `X-Wing` / legacy `P-256`, `PBKDF2-HMAC-SHA256`), Android Keystore vault storage, Direct P2P WebRTC & LAN beaming, App Links / QR / intent handling, path traversal or unsafe file writes, `FLAG_SECURE` bypasses, and APK signing/reproducibility issues.
- **Out of scope:** Volumetric DoS/DDoS against `sealdrop.io`, rooted/compromised OS environments, social engineering, and vulnerabilities in third-party services outside SealDrop's control.

## Security Model

- All file encryption, decryption, metadata protection, and chained SHA-256 integrity verification run locally on-device.
- Owner keys for Receive Drops, Personal Sealed Inboxes, paired device targets, and optional Plus tokens are encrypted with hardware-backed Android Keystore AES-256-GCM keys (`android:allowBackup="false"` and backup extraction rules excluding all app data).
- Zero proprietary blobs: no Google Play Services, ML Kit, Firebase, or analytics SDKs are included.
- Full protocol details: [sealdrop.io/security](https://sealdrop.io/security).
