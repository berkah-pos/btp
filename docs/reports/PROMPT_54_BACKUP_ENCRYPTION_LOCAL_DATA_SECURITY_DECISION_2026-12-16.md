# PROMPT 54 — Backup encryption and local-data security decision

**Decision date:** 16 December 2026  
**Repository:** `berkah-pos/btp`  
**Source baseline:** `c2f770c4afbd94ef00ad975b19508897ed9fac29`

## Executive decision

The premise in the supplied audit prompt that current backups are plaintext is no longer true on the inspected Android `main` source. The current export path already produces an authenticated encrypted `.btpbackup` envelope. Do not replace or redesign that implementation in this task.

New backup exports should remain encrypted. Plaintext legacy JSON backups must remain restorable for backward compatibility, but must be identified and warned about as unencrypted. The local Room database, Preferences DataStore and stored QR image do not show an explicit BERKAH POS app-layer encryption implementation in the inspected source. The product must not describe those local stores as encrypted. Their present protection is based on Android app-private storage and the device's OS/security controls.

This is an evidence-based decision and staged specification only. No production code, cryptographic format, algorithm, database or restore behavior is changed by this report.

## 1. Current source facts

| Area | Observed current implementation | Security interpretation |
|---|---|---|
| New backup export | `PosBackupService.exportTo` serializes the JSON payload and passes it to `PosBackupEncryption.encrypt` before writing the output file. | New exports are encrypted; they are not plaintext JSON files. |
| Backup envelope | `PosBackupEncryption` uses the `BTPBKP01` magic header, random 16-byte salt, random 12-byte GCM IV, AES/GCM/NoPadding with a 256-bit key and 128-bit authentication tag. Header bytes are authenticated as AAD. | Provides confidentiality and authenticated integrity for the envelope, assuming supported platform crypto and a strong user password. |
| Key derivation | Password-derived key uses PBKDF2-HMAC-SHA256 with 600,000 iterations. Password length is 12–128 characters. The derived key and caller password buffers are cleared by the implementation. | Portable across devices because the key is derived from the password and per-file salt; no device-bound key is required to read the backup. |
| Restore detection | `PosBackupPayloadReader.unwrap` recognizes the encrypted magic header. Encrypted backup requires a password. Otherwise it accepts a legacy JSON payload only with an empty/blank password. | File content/header, not filename extension alone, determines whether the file is encrypted. |
| Schema compatibility | Current export uses backup schema v10. Restore accepts schema v2 through v10. | Compatibility for historic JSON files remains part of restore behavior. |
| Legacy JSON | Plaintext JSON backups remain readable but do not have encryption or authenticated integrity provided by the app. | Treat legacy files as sensitive plaintext. A successful schema validation is not cryptographic authentication. |
| App-local stores | Inspected Room/SQLite, Preferences DataStore and local QR-image code do not show explicit app-layer encryption. Manifest disables Android automatic backup and does not declare `INTERNET`. | Do not claim database, preferences or QR images are encrypted by BERKAH POS. Android sandbox/device security is the current protection boundary. |

## 2. Threat-model decisions

### New backup confidentiality and integrity

**Decision: plaintext export is not acceptable for new backups.** The current encrypted export is the intended default and should remain the only normal export path. Confidentiality alone is insufficient: the backup contains financial and business records, and restore must detect tampering. Authenticated encryption is therefore required for newly exported backup files.

The existing AES-256-GCM/PBKDF2 implementation is recorded as the current design, not newly selected by this task. Do not silently change its parameters, envelope, password policy or format.

### Legacy plaintext backup risk

Legacy JSON schema v2–v10 must remain accepted to avoid silently breaking existing users' backup archives. Restore UI and user-facing documentation must continue to distinguish legacy plaintext from encrypted `.btpbackup` files and advise users to store plaintext files securely. Legacy restore should not be represented as providing confidentiality or authenticity.

### Local database and preferences

**Interim decision: retain current Android app-private storage behavior, with an explicit limitation.** The inspected source does not show app-layer encryption for Room, DataStore or local QR images. The OS sandbox reduces exposure to other ordinary applications, but this is not equivalent to database encryption and does not protect against every threat involving an unlocked, rooted, compromised or forensically accessed device.

Any future at-rest encryption project requires a separate product/owner decision that addresses database migration, app reinstall, device replacement, backup portability, recovery, performance and failure-safe restore. This report does not select SQLCipher, Android Keystore usage, key wrapping, or any new local-data architecture.

## 3. Key lifecycle and recovery model already in use

| Concern | Current behavior / decision |
|---|---|
| Key creation | Derived from the password supplied for that export/restore and the random per-file salt. |
| Key storage | The app does not persist the backup password or a recoverable copy of the derived key. |
| Portability | The password-derived file key is portable to another compatible device; decrypting the backup does not depend on the original handset's Keystore. |
| Recovery | User must retain the password separately from the backup file. There is no server escrow or application password-reset mechanism. |
| Forgotten password | An encrypted backup cannot be decrypted by the app without the correct password. Treat lost-password recovery as unavailable. |
| Lost device | A portable backup can be restored on a replacement device when both the encrypted file and correct password are available. |
| Interrupted restore | Restore uses a database transaction plus preference compensation/operation serialization in the current service path. Do not infer process-death recovery certification from the presence of that code alone. |

The UI and documentation should continue to say that the password is not stored and cannot be recovered. Do not imply the app can reset a forgotten backup password.

## 4. Version compatibility and future container handling

- Current JSON payload schema: v10.
- Supported restore schema range: v2–v10.
- Current encrypted envelope marker: `BTPBKP01`.
- New exports remain encrypted; legacy plaintext JSON remains accepted.
- Do not rewrite old JSON archives in place or require users to convert all historical backups.
- Any future envelope revision must be versioned and must retain a clear format-identification path before payload parsing.
- Any future migration must prove that it can still read historic v2–v10 plaintext JSON and the currently deployed `BTPBKP01` encrypted envelope.
- No backup format or cryptographic implementation change is authorized by Prompt 54.

## 5. User identification and disclosure

The restore path currently distinguishes files using the encrypted envelope's magic prefix. Documentation should explain:

- `.btpbackup` is the current encrypted export format.
- Encrypted files require the password used when they were exported.
- Legacy JSON backup files are plaintext and restore without a password.
- The extension alone is not a cryptographic guarantee; the app checks the file header.
- Password loss prevents recovery of an encrypted backup.
- Backup files may contain sensitive business/customer information and should be stored and transferred carefully.

Do not imply that legacy JSON is automatically encrypted during storage or that successful import retroactively authenticates a plaintext file.

## 6. Local-data claim boundary

Approved accurate wording:

> New backup exports use authenticated encryption. Legacy JSON backups remain restorable but are not encrypted. The Android app stores its active POS database, preferences and local QR image in app-private storage; the inspected source does not implement BERKAH POS app-layer encryption for those local stores.

Avoid statements such as “all POS data is encrypted at rest”, “the local database is encrypted”, or “QR images are encrypted” unless a separately reviewed implementation and tests establish those claims.

## 7. Required test evidence

| Test category | Existing evidence found | Remaining acceptance |
|---|---|---|
| Encrypted round-trip | `PosBackupEncryptionTest.encryptedBackupRoundTripsExactPayload`; service round-trip and all-collections restore tests. | Keep regression coverage for exact envelope/payload round-trip. |
| Wrong password | `wrongPasswordCannotDecryptBackup`. | Confirm UI reports failure without mutating active data. |
| Tamper detection | `tamperedCiphertextIsRejectedByAuthenticationTag`. | Retain authenticated-tag rejection coverage. |
| Corrupted/truncated file | `truncatedEnvelopeIsRejectedBeforeDecryption`; malformed payload and restore preflight tests. | Add/retain malformed header, partial body and invalid UTF-8/payload cases as relevant to future changes. |
| Randomized encryption material | `eachExportUsesFreshSaltAndInitializationVector`. | Retain per-export uniqueness test. |
| Legacy format | Legacy JSON is recognized as unencrypted; backup restore/validator tests cover legacy schema handling. | Preserve regression fixtures for every supported schema v2–v10. |
| Restore failure/atomicity | Restore coordinator, database transaction and preference-compensation code exist. | Explicitly verify interruption/failure at each restore phase leaves a consistent database and preference state; do not infer this from source structure alone. |
| Password handling | Existing tests assert caller password buffers are cleared on success/failure. | Retain this invariant. |

## 8. Staged specification

1. **Maintain current behavior:** no crypto or backup-format changes in this task; preserve encrypted exports and legacy restore.
2. **Keep disclosures accurate:** identify plaintext legacy restore and the no-password-recovery consequence.
3. **Close test-evidence gaps:** ensure schema v2–v10 fixtures and interrupted-restore fault tests are present and executed in CI.
4. **Separate future local-storage decision:** perform a dedicated threat model and recovery design before selecting or implementing app-layer encryption for Room, DataStore or QR images.
5. **Re-audit claims before release:** confirm source, tests, backup UI wording and privacy notices agree.

## Acceptance conclusion

**Decision/specification complete; no production changes authorized or made.** Current new backup exports are encrypted and authenticated. Legacy plaintext JSON remains readable. Local Room/DataStore/QR image data must not be described as app-layer encrypted.
