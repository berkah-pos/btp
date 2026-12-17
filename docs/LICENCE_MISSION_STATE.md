# BERKAH POS LICENSING MISSION STATE

## Project
BERKAH POS

## Current Phase
Child Prompt 1 — Android Licensing Engine

## Phase Status
IN PROGRESS — Android licensing source and the single Production/QA APK identity are committed to the feature branch. The first PR CI run exposed one incorrect unit-test assertion and missing test-only licence entitlement; both have been corrected in the feature branch. Revalidation is pending.

## Repository
berkah-pos/btp

## Branch
feat/licensing-child-1

## Baseline
- Main commit before this work: `527efec43c6459695ecd89b78a627cf6554b6b45`.
- Kotlin namespace remains `id.berkahtigaputeri.basicpos`.
- Configured Application ID remains `id.co.berkahtigaputeri.btp`.
- Room schema remains version 8. No Room entity, migration, or backup schema was changed.

## Implementation Summary

### HWID v2
- Reads only `Settings.Secure.ANDROID_ID`, `Build.MODEL`, and `Build.MANUFACTURER`.
- Applies the exact V2 prefix, Unicode trimming/NFC/whitespace normalization, hex Android ID padding, Locale.ROOT uppercasing, delimiter rejection, and SHA-256 UTF-8 hash.
- Invalid or unavailable components return a structured `HWID_UNAVAILABLE` result. No serial, IMEI, phone number, random value, or fallback is used.
- Golden test vector is included. Physical-device compatibility has not yet been tested.

### Signed licence and canonical payload
- Added strict `.btplic` parser with exactly two segments, standard padded Base64 payload, unpadded Base64URL signature, canonical encoding checks, and a 64 KiB maximum.
- Added strict canonical JSON parser/serializer for exactly seven fields in the required order: `v`, `email`, `hwid`, `plan`, `modules`, `exp`, `issued`.
- The parser rejects noncanonical JSON, additional fields, wrong field order, unsupported plans/modules, malformed email/HWID/date values, and unsupported entitlement durations.
- The Ed25519 verifier uses Bouncy Castle's lightweight Ed25519 implementation. Only the DER SPKI production public key is included in Android.
- Unit tests generate ephemeral keypairs at test runtime. No test private key is included in production configuration.

### Production licence key
- A new Ed25519 production licence keypair was generated under the owner's explicit instruction.
- Android public key SPKI SHA-256 fingerprint: `1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f`.
- The matching private key is held outside GitHub as an encrypted PKCS#8 PEM handoff with its passphrase separated. It is not in Git, Gradle, app assets, APK assets, D1, Pages content, or CI logs.
- Repository searches of the accessible Android and website default-branch source did not find an existing Ed25519 licence key to revoke or delete. This does not establish whether an external Cloudflare secret exists; that secret store was not accessible through the connected tools.
- The Android APK release-signing keystore/certificate is a different identity and was not changed.
- The Worker private-key secret has not been provisioned. Child 1 contains no Worker, and the connected GitHub interface does not expose secrets APIs. Do not issue real customer licences until the private key has been placed in the protected Worker secret store and the server-side issuer is implemented.

### Persistence and clock protection
- Signed licence content and encrypted clock ciphertext are stored in a dedicated Preferences DataStore file, separate from POS DataStore and Room.
- `lastRunDate` is encrypted with AES-256-GCM using a non-exportable Android Keystore key, a random IV, and authenticated additional data.
- Missing, corrupt, undecryptable, or key-unavailable clock state fails closed. The date advances monotonically and a backwards UTC calendar date returns `CLOCK_ROLLBACK`.
- The clock mechanism has a dedicated Android instrumentation test; the test has not yet been run on a physical device.

### Entitlement, renewal and feature gate
- Supports signed `COMPLETE` entitlements with 7-, 30-, and 365-calendar-day terms. Android does not issue a local trial or calculate renewal durations.
- Trial is inferred only from a signed seven-day issued/expiry interval; no trial field was added to the payload.
- `exp` is the first locked UTC date. Customer-facing `activeUntilUtc` is `exp - 1 day`. Grace is informational only for `exp <= todayUtc < exp + 3 days`; restricted writes remain locked from `exp`.
- Import validates the new licence before storage and preserves an existing currently-valid entitlement when its expiry is the same or later.
- A central feature gate allows historical reads, reports, export, backup, and restore in all licence states. It allows restricted writes only for `ACTIVE` and `TRIAL_ACTIVE`.
- A repository decorator enforces write restrictions beneath ViewModels. Navigation also prevents opening the cashier workflow while not entitled. Read-only transaction/report access remains available.
- POS transaction, product, stock, cashier, reconciliation, financial, analytics, and backup contents remain local. No Android INTERNET permission or remote POS data path was added.

## Files Changed
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/licensing/LicenseModels.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/licensing/LicenseUtcDate.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/licensing/CanonicalLicensePayload.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/licensing/LicenseFeatureGate.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/HwidProvider.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseKeyConfiguration.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseBase64.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseFileParser.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/Ed25519LicenseSignatureVerifier.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseDataStore.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/EncryptedClockStore.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseManager.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/LicenseEnforcingPosRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/navigation/PosNavigation.kt`
- `app/build.gradle.kts`
- `gradle/libs.versions.toml`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/HwidProviderTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/CanonicalLicensePayloadTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseFileParserTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/Ed25519LicenseSignatureVerifierTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseKeyConfigurationTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseFeatureGateTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseManagerTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/licensing/AndroidKeystoreEncryptedClockStoreTest.kt`
- `docs/LICENCE_MISSION_STATE.md`

## Verification Results
- Android CI run #1131: the first cloud run completed 328 unit tests with 1 failure. `LicenseFileParserTest.acceptsExactlyTwoCanonicalSegments` incorrectly expected two dot characters instead of two dot-separated segments; the parser itself returned a valid result. The assertion has been corrected; rerun pending.
- The strict-quality Gradle task stopped at the failed unit-test task, so the complete lint/release-bundle gate has not yet been accepted; rerun pending.
- POS/Room instrumentation run #887: 245 tests completed, with 8 failures. The instrumentation Application had no active entitlement, so the production write gate correctly blocked test data setup and the cashier route. A test-only in-memory ACTIVE entitlement is now injected solely by `BerkahPosTestApplication`; production still uses `LicenseManager`. Rerun pending.
- Physical-device HWID compatibility: NOT RUN.
- APK build/signing: NOT RUN by design. No APK was produced; no third DEBUG APK was created.
- Pull request #143: OPEN, DRAFT. Base is current `main` at `527efec43c6459695ecd89b78a627cf6554b6b45`; feature head at PR creation is `004586d9e49e1344e9d703d11161cdfd3e3739b2`. The PR is mergeable but not merged. At the last status read, no PR workflow run/check result had appeared yet.
- Static review: Application ID, Kotlin namespace, Room version 8, manifest permission set, and existing financial implementation were left unchanged. Final CI is still required.

## Compatibility Findings
- Min SDK remains 24. HWID uses Android APIs already available on the supported range. Actual Android ID/model/manufacturer availability depends on the device and signing/user scope described in the contract.
- Ed25519 verification is provided by Bouncy Castle lightweight APIs, not the Android framework Ed25519 provider. Android API 24+ runtime compatibility still needs CI/device verification.
- AES-GCM and Android Keystore are available from the app's minSdk level; instrumentation/device verification is pending.
- Factory reset or Android user/profile changes can change Android ID. The accepted HWID contract cannot prove that a reset device is the same physical device.
- Clock rollback checks are a local signal, not absolute hardware-backed anti-tampering.

## Outstanding Dependencies and Blockers
- Worker-side private-key secret provisioning and signed licence issuance are not implemented in Child 1. The encrypted private key must be stored only in the protected Worker secret store before real signing.
- Server-side one-time trial issuance and email verification remain Child 3.
- Activation/import UI remains Child 2.
- Payment infrastructure remains Child 4.
- No Cloudflare Worker deployment or external secret-store mutation was attempted. The available connected GitHub interface does not expose repository/Environment secrets, and Cloudflare secret provisioning is outside Child 1.
- The Android CI workflow runs unit tests, lint and unsigned release-bundle checks without assembling or uploading a DEBUG APK. Its evidence artifact contains reports and metadata only. The first PR runs exposed the test issues recorded in the Verification Results section; the branch now contains the minimal test corrections, and fresh workflow results are required before acceptance.
- The 17 December source update removes the separate `.qa.preview` and `.debug` application ID suffixes, removes the separate QA signing configuration, and routes QA Preview through the existing Production APK signing identity. Production and QA now share application ID `id.co.berkahtigaputeri.btp` and the same protected `android-release` signing values. QA Preview updates/replaces the same app installation and shares its local data; it is not side-by-side. The existing `android-qa` Environment secrets were not deleted because the connected GitHub API does not expose secret/environment administration.
- The production public key is now configured in Android; the prior planned Child 3 public-key configuration step is superseded by the owner's explicit key-generation instruction in this task.

## Specification Notes
- Licence validity is exclusive of `exp`: restricted writes are locked on the first UTC date `exp`.
- The three-day grace state is informational only and never permits restricted writes.
- Customer-facing `Aktif sampai` is one UTC day before `exp`. The UTC date boundary changes at 07:00 WIB; expiry must not be described as necessarily beginning at 00:00 WIB.
- Existing customer business data is never deleted or hidden because of expiry. Backup and restore remain available.

## Implementation Commit
- Initial source implementation: `c4da7360e7dba28a871d0e08672b9dbdf26f145d`.
- Keystore instrumentation-test isolation hardening: `d04886291505d7097768d889b3688da9a5624c0e`.
- Source-review/import cleanup: `eea1655c1c1b3194d307880b335d2c6a5b02ef99`.
- APK identity alignment commit: `004586d9e49e1344e9d703d11161cdfd3e3739b2`.
- Repository branch: `feat/licensing-child-1`.
- Branch is pushed. Draft PR #143 is open against current `main`. No merge to `main` has occurred; the `main` branch remains unchanged.

## Next Phase
Child Prompt 2 — Activation and Update UI. Do not start it as part of Child Prompt 1.

## Current Integration Status — 17 December 2026

- Latest main baseline checked: `527efec43c6459695ecd89b78a627cf6554b6b45`.
- Latest feature head at draft PR creation: `004586d9e49e1344e9d703d11161cdfd3e3739b2`.
- Pull request: [#143 — feat(android): implement licensing with one APK identity](https://github.com/berkah-pos/btp/pull/143), draft and not merged.
- The branch was 6 commits ahead and 0 commits behind main at the last comparison.
- The first Android CI #1131 and POS/Room #887 runs failed on test configuration/assertions, not on Gradle bootstrap or emulator provisioning. Corrections have been committed to the feature branch; do not claim acceptance until the reruns actually pass.
- APK generation and signing were not run during this work. Only the two intended APK outputs are configured: Production Signed APK and QA Preview APK.

## APK Identity Alignment — 17 December 2026

- The sole application ID remains `id.co.berkahtigaputeri.btp`; the Kotlin namespace remains `id.berkahtigaputeri.basicpos`.
- The `.debug` and `.qa.preview` application ID suffixes have been removed from build configuration.
- QA Preview uses the existing Production APK release signing configuration and the protected `android-release` values. There is no separate QA signing configuration in Gradle or workflow YAML.
- The QA workflow requires an explicit owner-selected Production candidate versionCode, not a GitHub run number. QA Preview adds only the `-qa-preview` version-name suffix.
- Android CI no longer runs `assembleDebug` or `assembleQa` and no longer uploads a DEBUG APK. Its evidence artifact contains reports and metadata only.
- The QA and Production builds are one Android installation identity. They cannot coexist; they share the local database and app-private data. QA must be used on a controlled test device with synthetic data.
- GitHub Environment `android-qa` secret values remain unmodified and unused. The current connected GitHub interface does not permit deleting Environment secrets. The actual `android-release` signing secrets and fingerprint remain owner-controlled and cannot be verified from source code.
- The Ed25519 licence-signing key remains separate from Android APK signing. It is not an APK identity and does not block Android compilation, tests, or APK signing.


## CI Failure Review and Test Isolation Correction — 17 December 2026

- Android CI run #1131 failed one assertion in `LicenseFileParserTest`: the test expected two literal dot characters even though the canonical licence format has two segments separated by one dot. The parser returned `Valid`; the test now checks that splitting on the single delimiter produces two segments. The parser implementation and licence format were not changed.
- POS/Room instrumentation run #887 completed emulator startup and all 245 tests, with 8 failures caused by the instrumentation app starting in `NOT_ACTIVATED`. The central production feature gate correctly denied product writes and kept the cashier route locked, so tests that seed products or exercise checkout could not proceed.
- The instrumentation Application now injects an in-memory `ACTIVE` `LicenseRepository` for tests only. The production Application factory still creates the real `LicenseManager`; production feature enforcement, signed licence validation, HWID binding, and no-licence write lock remain unchanged.
- The instrumentation database and DataStore remain isolated test-only files. No production database or real licence state is used by this test entitlement.
- Re-runs of Android CI and POS/Room instrumentation are pending. No APK was built or distributed as part of this correction; the only allowed distributable APKs remain Production Signed APK and QA Preview APK.
