# BERKAH POS LICENSING MISSION STATE

## Project
BERKAH POS

## Current Phase
Child Prompt 3 — Cloudflare Licensing Worker and D1

## Phase Status
Child 1 and Child 2 are COMPLETE and merged. Child 3 Worker/D1 source changes are merged into website main: PR #67 merged at `a5ced7bb21edee92bc1bb1ffd7ebeb46ed715115`, and acceptance-hardening PR #68 merged at `51d5299f314109a263966b818c17c091d0da06d0`. Website PR validation #276 and #277 passed; post-merge Website CI #234 passed. Android mission-state PR #145 and documentation-only PR #146 are merged. Child 3 Worker/D1 implementation and shared Worker-to-Android Ed25519 verification are merged and CI-verified. Production acceptance remains IN PROGRESS until owner-controlled D1, secrets, Worker deployment/routes, and backup/restore criteria are evidenced. Child 4–7 have not started.

## Repository
berkah-pos/btp

## Branch
main (current Android mission-state baseline; Child 3 source changes are submitted via reviewed PRs)

## Baseline
- Child 1 historical baseline: `527efec43c6459695ecd89b78a627cf6554b6b45`.
- Current Android `main` baseline at Child 3 start: `f7b72f16205f6142809a8f3595c358a2d8f962c0`.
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
- Website PR #67 and acceptance-hardening PR #68 are merged. The repository continues to require the matching private key as a protected Worker Secret, not in source. The available GitHub source and checks do not prove that Cloudflare secrets, Production D1, or route bindings have been provisioned; do not treat production signing/issuance as accepted without owner-side evidence.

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

## Child 2 Files Changed — in progress

- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseActivationApi.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/licensing/LicenseContentReader.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/domain/licensing/LicenseReminderPolicy.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/update/AppUpdateManager.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/update/UpdateIntegrity.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/licensing/ActivationViewModel.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/licensing/ActivationScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/licensing/LicenseStatusPresentation.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/navigation/PosNavigation.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/navigation/PosNavigationSelection.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/settings/SettingsScreen.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/ui/settings/InAppPrivacyPolicy.kt`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/file_paths.xml`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseReminderPolicyTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicensePurchaseLinkBuilderTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseServiceStatusTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseFileNamePolicyTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/VersionManifestValidatorTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/LicenseStatusPresentationTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/licensing/UpdateIntegrityTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/ui/settings/InAppPrivacyPolicyTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ui/settings/SettingsPrivacyDialogTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/ui/settings/SettingsBackupDisclosureTest.kt`
- `docs/PRIVACY_POLICY.md`
- `docs/TERMS_OF_SERVICE.md`
- `docs/LICENCE_MISSION_STATE.md`

## Verification Results

### Child 1 — merged and verified
- PR #143 was merged on 17 December 2026. Merge commit: `18efe93ca303826b94a5ad59cb8ddea636651daa`.
- Android CI #1132: PASS — [run](https://github.com/berkah-pos/btp/actions/runs/49989370453).
- Clean strict dependency verification: PASS within Android CI #1132.
- POS/Room v1–v8 instrumentation #888: PASS — [run](https://github.com/berkah-pos/btp/actions/runs/49989370437).
- CI Admission #422: PASS — [run](https://github.com/berkah-pos/btp/actions/runs/49989370407).
- Post-merge Android CI #1133 on `main`: PASS — [run](https://github.com/berkah-pos/btp/actions/runs/49995583404).

### Child 2 — pending CI acceptance
- `testDebugUnitTest`: NOT RUN for the Child 2 branch yet; the new PR workflow is the authoritative test environment.
- `lintDebug`: NOT RUN for the Child 2 branch yet.
- Android instrumentation/Compose verification of the Child 2 activation and privacy UI: NOT RUN yet.
- Production release bundle and dependency verification for the Child 2 branch: NOT RUN yet.
- Live trial request, one-time email/code verification, email delivery, and server-issued `.btplic` import: BLOCKED pending the Child 3 Worker routes and production email provider.
- Live `/version.json` and `/api/version` response identity and live Production APK delivery: NOT VERIFIED. The Android checker fails closed unless both routes return byte-identical valid manifests.
- Physical-device HWID and package-installer flow: NOT RUN.
- APK build/signing: NOT RUN. No APK was generated. No DEBUG APK or additional build variant was created.
- Source-level review only: no new Room migration, backup schema, checkout calculation, inventory logic, payment reconciliation logic, or signing identity was changed.

## Compatibility Findings
- Min SDK remains 24. HWID uses Android APIs already available on the supported range. Actual Android ID/model/manufacturer availability depends on the device and signing/user scope described in the contract.
- Ed25519 verification is provided by Bouncy Castle lightweight APIs, not the Android framework Ed25519 provider. Android API 24+ runtime compatibility still needs CI/device verification.
- AES-GCM and Android Keystore are available from the app's minSdk level; instrumentation/device verification is pending.
- Factory reset or Android user/profile changes can change Android ID. The accepted HWID contract cannot prove that a reset device is the same physical device.
- Clock rollback checks are a local signal, not absolute hardware-backed anti-tampering.

## Outstanding Dependencies and Blockers

- Child 3 is required to implement and deploy the single licensing Worker and its D1-backed trial/verification/check APIs, email delivery, one-trial-per-HWID enforcement, protected signing-key use, and owner controls. Child 2 does not add or deploy a Worker.
- Child 2 calls only the specified Android client routes: `POST /api/license/trial-request`, `POST /api/license/verify`, and read-only `GET /api/license/check`. A server success response never activates the device; a signed `.btplic` must still pass the existing Child 1 `LicenseRepository.activate` validation locally.
- The public updater requires `/version.json` and `/api/version` to be routed to the same Worker handler and return byte-identical JSON. That external routing and a real signed Production APK URL/hash have not been verified. No fake manifest or static Pages copy was created.
- Child 4 remains responsible for payment checkout/webhook and settlement accounting. Child 2 does not implement payment processing or claim that orders can currently be paid.
- The public website repository and its published privacy-policy page were not modified, as required by Child 2 scope. The Android repository privacy policy and in-app disclosure are updated; the public website privacy text still needs a coordinated future update before public activation/update services are enabled.
- Android `INTERNET` is declared for user-triggered activation/status/update actions only. `REQUEST_INSTALL_PACKAGES` is used to open Android's user-confirmed installer for Production APK updates. No POS repository, Room DAO, checkout, inventory, report, backup, or restore code gained network access.
- No GitHub secrets, Worker secrets, payment credentials, release signing keys, Environment settings, Cloudflare routes, or deployments were changed.
- Child 1's production APK identity remains `id.co.berkahtigaputeri.btp`; Production Signed APK and QA Preview still use the same established production signing certificate. The updater is enabled only for the release build and rejects QA/DEBUG/unknown signing identities.

## Specification Notes
- Licence validity is exclusive of `exp`: restricted writes are locked on the first UTC date `exp`.
- The three-day grace state is informational only and never permits restricted writes.
- Customer-facing `Aktif sampai` is one UTC day before `exp`. The UTC date boundary changes at 07:00 WIB; expiry must not be described as necessarily beginning at 00:00 WIB.
- Existing customer business data is never deleted or hidden because of expiry. Backup and restore remain available.

## Implementation Commit

### Child 1
- Initial source implementation: `c4da7360e7dba28a871d0e08672b9dbdf26f145d`.
- Keystore instrumentation-test isolation hardening: `d04886291505d7097768d889b3688da9a5624c0e`.
- Source-review/import cleanup: `eea1655c1c1b3194d307880b335d2c6a5b02ef99`.
- APK identity alignment: `004586d9e49e1344e9d703d11161cdfd3e3739b2`.
- PR #143 merged to `main` at `18efe93ca303826b94a5ad59cb8ddea636651daa`.

### Child 2
- Feature branch: `feat/licensing-child-2`, created from `main` at `18efe93ca303826b94a5ad59cb8ddea636651daa`.
- Child 2 implementation is being submitted through a pull request; no direct commit to `main` and no merge have occurred.
- No Worker, payment, website, or deployment changes are included.


## Next Phase
Child Prompt 3 — Licensing Worker and API. Start only after Child 2 is accepted and merged. Do not start it automatically.

## Current Integration Status — 17 December 2026

- Current `main` baseline for Child 2: `18efe93ca303826b94a5ad59cb8ddea636651daa`.
- Child 1 PR #143 is MERGED. Its corrected Android CI #1132, POS/Room #888, CI Admission #422 and post-merge Android CI #1133 checks all passed.
- Child 2 branch: `feat/licensing-child-2`, based directly on the merged main commit.
- Child 2 changes are not yet merged. Do not report Child 2 acceptance until its PR checks pass and the PR is merged.
- The two permitted distributable APK types remain Production Signed APK and QA Preview APK only. No APK was produced for Child 2 implementation.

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

## Child 2 Implementation Summary — 17 December 2026

### Activation and licence import
- Added the Compose activation screen and Settings/cashier-lock navigation entry using the existing manual `AppContainer`.
- The screen displays the actual Child 1 entitlement status, plan, `Aktif sampai = exp - 1 UTC day`, remaining days, UTC/WIB boundary note, HWID v2 or explicit `HWID_UNAVAILABLE`, and a copy action.
- Paste and Storage Access Framework import accept only a `.btplic` filename, read through the provider stream without a public copy, enforce the 64 KiB limit and strict UTF-8, and call the existing `LicenseRepository.activate`. The Child 1 manager remains the only licence signature/HWID/date/payload validator.
- Trial request and code verification are explicit POST actions; status check is read-only. There is no local trial generation. The initial trial request remains pending and does not start the seven-day term.
- Renewal and purchase links use the fixed `/beli` URL with URL-encoded email and HWID v2 only. The displayed product is BERKAH POS COMPLETE; monthly Rp99.900/30 days, annual Rp999.000/365 days; prepaid, customer-initiated, no recurring debit.

### Reminder and update checker
- Added deterministic UTC H-7/H-3/H-1/H+0 reminder logic; seven-day trial skips H-7 and the H+0 reminder states clearly that restricted writes are already locked.
- The Production updater is release-build-only. It checks `/version.json` and `/api/version` for byte-identical content, accepts exactly the five manifest fields, and does not follow redirects or accept an unapproved HTTPS host.
- Download is explicit, private to app files, bounded to 150 MiB, SHA-256 checked, and validates the APK application ID, version, non-debug state, and exact signer certificate continuity with the installed Production package. A partial or interrupted download is deleted. Android's package installer still requires user confirmation. QA Preview does not use the Production manifest.

### Network and privacy
- Added only the INTERNET permission for user-triggered licence and update requests, plus REQUEST_INSTALL_PACKAGES for the user-confirmed update installer flow. No broad storage permission was added.
- Network APIs are isolated in the activation and updater data sources. No network call was introduced into POS repositories, Room DAOs, cashier/checkout, inventory, reporting, financial calculations, backup or restore.
- Updated Android in-app privacy disclosure, Android `docs/PRIVACY_POLICY.md`, and Android in-app/repository terms. The separate website repository and public privacy page were not changed.

### Child 2 tests added
- Licence status presentation for all Child 1 states.
- Paid/trial H-7/H-3/H-1/H+0 boundaries and UTC date boundary.
- Plus-address email and HWID URL encoding.
- Trial service status parsing.
- `.btplic` filename acceptance/rejection.
- Strict five-field manifest validation, version comparison, Production host/build checks, and identical manifest route responses.
- Streamed SHA-256, maximum-size and partial-download cleanup.
- In-app privacy disclosure includes explicit licence/update network use and confirms that POS operational data is not sent.

### Child 2 external dependencies
- The Worker trial/verification/check endpoints, D1 trial uniqueness, production email delivery, signed trial issuance, and public version manifest are Child 3 work and are not implemented here.
- Child 4 payment processing/webhook/settlement remains unimplemented.
- Live service integration and physical-device installer/HWID checks remain blocked/not run until the corresponding external services/device are available.
- Child 3 Worker/D1 implementation is tracked in the appended Child 3 status section. Child 4–7 have not started.


## Child 3 — Cloudflare Licensing Worker and D1 — 18 December 2026

### Website implementation
- Website repository: `berkah-pos/Berkahtigaputeri`.
- Feature branch: `feat/licensing-child-3-worker-d1`.
- Initial commit: `3ebc5aa5c5b002b0c3ca4fca251d55c9b1283835`.
- Follow-up commit: `d32f0a5b429090145de378c6ac72fcffbfd3cd40` (email input validation, unbiased 8-digit code generation, token-form CSRF nonce verification, active-licence resend queue).
- Outbox commit: `9ac1c7e54ebe04afb38c793a585bd20f24a97ff7` (provider-neutral encrypted outbox dispatcher and tests).
- Latest commit: `9e4db312b6b9c36d65d44a56b33f10d1588172b0` (hard-locks signing to the Android production public-key fingerprint and requires a 32-byte verification pepper).
- Website PR [#67](https://github.com/berkah-pos/Berkahtigaputeri/pull/67) merged on 18 December 2026 at `a5ced7bb21edee92bc1bb1ffd7ebeb46ed715115`.
- Acceptance-hardening PR [#68](https://github.com/berkah-pos/Berkahtigaputeri/pull/68) merged at `51d5299f314109a263966b818c17c091d0da06d0`. Its validation runs [#276](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50131697977) and [#277](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50134225800) passed. Run #276 executed 17 Worker tests, 17 passed and 0 failed; run #277 passed the website build/static-output validation.
- Post-merge Website CI [#234](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50134466617) passed after PR #68 merged.
- Android PR [#145](https://github.com/berkah-pos/btp/pull/145) merged at `530c568c537956353991f0ebfa69d5aa65e71e7a`. Android PR [#146](https://github.com/berkah-pos/btp/pull/146) also merged at `927fc666a2a34fdf0aee940d1666a5036c4ceb18`; it was documentation-only. Its dependency-verification metadata workflow was skipped, not failed, and no Android source or APK changed.
- Added one Worker entry point, Ed25519/date helpers, provider-neutral encrypted outbox dispatcher, one initial D1 migration, Wrangler config, Node tests, API/backup docs, TEST-only restore helper, and weekly encrypted backup workflow.
- The existing Astro 7.4.14 static Pages architecture and Pages Git integration remain unchanged. No second Worker, Pages Function, payment integration, admin API, POS data model, or public signing endpoint was added.
- Worker implements the Child 3 order, trial request, read-only verification GET, explicit verification POST, status check, resend acknowledgement, and the two identical version-manifest paths. Child 4 and Child 6 route pairs remain absent and return 404.
- D1 schema contains customers, orders, licenses, hwid_claims, trial_verifications, email_outbox, reminders, and `request_rate_limit_events`. The acceptance-hardening schema adds a unique verification `consumption_id`, a partial unique trial-per-customer index, and hashed rolling-window rate-limit event keys. Unique HWID claim and order constraints protect one-time trial and order issuance. No POS operational data tables are present.
- Trial link token and code are stored only as hashes/HMAC; outbox delivery payloads use AES-256-GCM with a separate secret, unique nonce, and idempotency key as AAD. The provider-neutral encrypted outbox and injected fake-sender tests are implemented. Production email-provider selection, credentials, and adapter are explicitly reserved for Child 4; until then, queued messages remain pending/provider-unavailable and API responses do not expose tokens or codes.
- Worker signs the existing seven-field canonical payload with Ed25519 WebCrypto. It checks that the configured private key matches the existing Android SPKI before returning a signed file. The Android public SPKI and fingerprint were already configured in Child 1; no replacement key or APK signing identity was created.

### D1, deployment and secrets
- Wrangler configuration intentionally contains a zero-UUID D1 placeholder. It is not deployable until the owner provisions exactly one Production D1 and supplies its real ID.
- Production Worker Secrets required: LICENSE_PRIVATE_KEY_PKCS8_BASE64, EMAIL_VERIFICATION_PEPPER, EMAIL_OUTBOX_ENCRYPTION_KEY. None has been provisioned by this change.
- Production version variables remain unset because no verified Production Signed APK URL/checksum was supplied. Both version paths fail closed until real metadata is configured.
- No Cloudflare account token, Production D1 ID, Worker secret, route binding, or deployment access was available. No remote D1 migration or Worker deployment was performed.

### Backup and restore
- Weekly Sunday 01:00 UTC backup workflow and TEST-only restore helper are committed on the website feature branch.
- The repository's permanent AGENTS.md policy caps GitHub Actions artifacts at seven days. Website PR #70 therefore replaced the artifact upload with a private Cloudflare R2 object store: the weekly workflow encrypts the remote D1 export with age before upload, removes plaintext, uploads to the R2 licensing/ prefix, downloads it again and compares bytes. The workflow does not upload a GitHub Actions artifact.
- The R2 workflow requires the owner to provision a private bucket and enabled bucket-lock rule for licensing/ with 90-day Age retention (7,776,000 seconds), plus a bucket-scoped Object Read & Write token, D1 export credentials, account ID, age recipient and protected GitHub Environment values. These remain unprovisioned. No Production D1 export, R2 upload/read-back, or TEST restore has been run; RPO/RTO remain unverified.

### Android compatibility and remaining verification
- Existing Android public key is SPKI Base64 with SHA-256 fingerprint `1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f`; it matches the public key configured in the Worker source.
- Worker tests generate an ephemeral Ed25519 keypair, check exact seven-field canonical ordering and .btplic two-segment encoding, and verify the signature with the corresponding SPKI key. A direct Android Bouncy Castle verification of a Worker-generated shared test vector has NOT RUN; do not mark cross-platform acceptance complete.
- No Android financial logic, Room schema v8, checkout, inventory, backup format, package ID, APK signing key, or APK artifact was changed in Child 3.
- Website PR #67 and follow-up PR #68 are MERGED. Android PR #145 and documentation-only PR #146 are MERGED. The merged website source is green in PR validation and post-merge Website CI.
- Child 3 production acceptance is not established by GitHub merge/CI alone. The shared Worker/WebCrypto-generated .btplic vector has been verified by Android's Bouncy Castle implementation. Website PR #70 implements the approved private R2 90-day backup architecture; PR #71 hardens the separate TEST-only restore helper. Remaining production requirements are owner-controlled Production and TEST D1 provisioning, Production Worker secrets, actual Worker deployment/route verification, R2 bucket-lock configuration and credentials, a successful encrypted backup/read-back, and a real TEST-only restore. Child 3 itself implements the provider-neutral mail-sender interface and fake sender tests; Child 4 selects the production mail provider and supplies its adapter/credentials.
- No evidence in this repository state proves a Production Worker deployment, remote Production D1 migration, actual production secret provisioning, R2 bucket-lock configuration, successful weekly backup/read-back, or quarterly TEST restore. The outbox interface is implemented, but production email delivery remains a Child 4 dependency. Keep these statuses BLOCKED/NOT RUN until verified; do not claim Production-ready issuance.
- Child 4 must not start until Child 3 is accepted and the payment-provider scope is separately authorized.


## Child 3 Cross-Platform Test Closure — 18 December 2026

### Shared Ed25519 vector
- Website PR #69 merged at b6e25d00b06ec1bb4c8544943b27730463d8b5a7. Its PR validation #278 passed; post-merge Website CI #235 passed.
- Android PR #148 merged at 18559faebe242f73bd5059153af33af5b4b0e771. Android CI #1143 completed successfully. The shared-vector unit test verifies the exact Worker fixture with Bouncy Castle and the canonical parser; altered payload bytes and a different Ed25519 public key are rejected.
- The test vector uses an ephemeral test-only Ed25519 keypair. It does not contain or use the production private licence key. It establishes cross-platform algorithm and file-format compatibility, not that the production key has been provisioned in Cloudflare.
- Website main includes private R2 backup and TEST-restore source updates through PR #72; see the appended Website integration record for the exact current main SHA. Android main is 56e654972ae035762d5f60221f048fb9aec706c4. Android post-merge CI #1144 has its unit/lint/release-bundle job green; clean strict dependency verification remains in progress at this record time.
- No APK was created. Android CI's optional unsigned AAB upload step was skipped; this does not create or authorize an additional distributable APK type. Production Signed APK and QA Preview APK remain the only permitted installable APK outputs.

### Child 3 status boundaries
- The Worker code, D1 migration, provider-neutral encrypted outbox, fake-sender tests, trial issuance protection, rate limiting, and shared cross-platform signature verification are in the merged repositories.
- The production email provider and its credentials/adapter are explicitly Child 4 scope. Child 3 does not select or provision a provider. Until Child 4 is separately authorized and implemented, verification messages can remain queued/provider-unavailable; no code or token is exposed in the API response.
- Child 3 production acceptance is still NOT COMPLETE. The following require owner-controlled Cloudflare resources and evidence:
  1. Create one Production D1 named berkah-pos-licensing-prod and a separate TEST D1. Record their distinct IDs; replace the Production zero-UUID placeholder in worker/wrangler.toml only through a reviewed PR.
  2. Apply worker/migrations/0001_initial.sql remotely to Production and TEST D1, verifying migration state and schema constraints.
  3. Provision Worker Secrets outside Git: LICENSE_PRIVATE_KEY_PKCS8_BASE64, EMAIL_VERIFICATION_PEPPER, and EMAIL_OUTBOX_ENCRYPTION_KEY. The Ed25519 private key must match Android production SPKI fingerprint 1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f; the other two secrets must be distinct random 32-byte values, Base64 encoded. Never put their values in chat, Git, or CI logs.
  4. Deploy the single Worker and attach only the documented /api/* and /version.json routes. Verify route behavior and exact response parity for /version.json and /api/version. Do not add a Pages Function or a second Worker.
  5. Configure and execute weekly encrypted Production D1 backup to private R2 with an enabled 90-day bucket-lock rule on licensing/; configure bucket-scoped credentials and verify upload/read-back. Current source supports this but owner provisioning and first run remain outstanding.
  6. Restore a retained encrypted Production backup only into the separate TEST D1. Verify foreign keys, row counts, the .btplic signature against the configured production public key, and the read-only status API. Record restore duration and verify the RTO target.
- The public version-manifest variables remain unset until a genuine Production Signed APK is signed and published with verified URL and SHA-256. Do not enter guessed values.
- Child 4–7 remain unstarted. No payment provider, checkout, webhook, settlement, provider-specific email delivery, or other later-child feature is included here.

## Child 3 Production-Operations Source Closure — 18 December 2026

### Website follow-up PRs
- Website PR #69 merged at b6e25d00b06ec1bb4c8544943b27730463d8b5a7; PR validation #278 passed; post-merge Website CI #235 passed.
- Website PR #70 merged at cd35ec3610c20b3c3a59eebd2a5c87f2cfc0b935; PR validation #280 passed; post-merge Website CI #236 passed. It replaces the seven-day public Actions artifact with encrypted private R2 storage and remote object read-back verification.
- Website PR #71 merged at 29efdd102600f640862b12f83caf2687ec253f3e; PR validation #281 passed; post-merge Website CI #237 passed. The TEST restore script now creates a temporary Wrangler configuration containing only the TEST D1 binding, rejects the Production ID, checks foreign keys and all eight licensing table counts, runs the shared .btplic vector, tests the read-only API through a local Worker bound to TEST, and records elapsed time.
- Website PR #72 merged at 5f88ca5831b6f26c2a144816347d6cbca581560f; PR validation #282 passed; post-merge Website CI #238 passed. It corrects the Worker README to match the R2 workflow and TEST restore helper.
- Website main SHA at this record: 5f88ca5831b6f26c2a144816347d6cbca581560f.

### Cross-platform signing and Android CI
- Website PR #69 and Android PR #148 use the same test-only WebCrypto Ed25519 .btplic vector. Android PR #148 merged at 18559faebe242f73bd5059153af33af5b4b0e771; PR Android CI #1143 passed, including Bouncy Castle verification and rejection of modified payload/wrong public key.
- Android PR #149 merged documentation-only update at 56e654972ae035762d5f60221f048fb9aec706c4.
- Post-merge Android CI #1144: primary unit-test/lint/release-bundle job passed; clean strict dependency verification was still running when this record was prepared. Confirm final workflow result before marking all Android post-merge CI green.
- No APK was built. The permitted deliverables remain Production Signed APK and QA Preview APK only. The optional AAB candidate upload step was skipped; no third APK type or standalone unsigned APK was generated.

### Remaining owner-operated production acceptance
- Production D1: create exactly one database named berkah-pos-licensing-prod, apply the committed migration remotely, and provide the real UUID for a reviewed PR replacing the Wrangler zero-UUID placeholder.
- TEST D1: create a separate berkah-pos-licensing-test; it must have a different UUID. Apply migrations there for the quarterly restore target.
- Production Worker Secrets: provision LICENSE_PRIVATE_KEY_PKCS8_BASE64, EMAIL_VERIFICATION_PEPPER, and EMAIL_OUTBOX_ENCRYPTION_KEY outside Git. The production private key must match the Android production SPKI fingerprint already recorded above. The two 32-byte Base64 secrets must be independent. Do not paste secrets into chat or repository.
- Worker deployment/routes: deploy the single Worker and verify /api/* and /version.json routes on the existing zone. Confirm /api/version and /version.json are exactly the same Worker response. Public version values remain unavailable until a real Production Signed APK has a verified HTTPS URL and exact SHA-256.
- R2 backup: owner must create/activate a private bucket, configure enabled bucket-lock rule licensing-backups-90d for prefix licensing/ and Age retention 7,776,000 seconds, create bucket-scoped Object Read & Write credentials, and populate protected GitHub Environment licensing-d1-backup. Run a real backup, verify R2 read-back/checksum, then independently decrypt the retained object using the offline age identity.
- TEST restore: after a valid retained backup exists, run the committed restore helper against only berkah-pos-licensing-test; retain output of FK/count/vector/status checks and the measured elapsed time. No restore has yet been executed against a real remote TEST D1.
- Email boundary: Child 3 implements the provider-neutral outbox contract and fake sender. Child 4 must select one production provider and supply the real adapter/credentials; Child 3 does not select Resend/Brevo or store provider credentials.
- No Cloudflare account token, Production/TEST D1 IDs, Worker secrets, R2 bucket/token, age recipient/identity, route deployment, production APK manifest, real backup, or real restore has been provided or verified. Production acceptance remains BLOCKED, not COMPLETED.


## Child 3 Owner D1 Provisioning Update — 18 December 2026

### Cloudflare D1 resources identified

Owner screenshots confirm that the following three databases exist in the Cloudflare account:

- Production licensing D1: `berkah-pos-licensing-prod`, UUID `bb2eb170-a0e0-4efa-b29f-3b1ed61f029c`.
- TEST licensing D1: `berkah-pos-licensing-test`, UUID `c482177c-fcbf-4082-abcc-f8e868a4347b`.
- Existing QRIS D1: `berkah-pos-qris`; it remains outside Child 3 licensing operations and must remain untouched.

The owner-reported database overview showed zero tables at the time of the screenshots. This is consistent with the initial migration not yet having been applied; it is not evidence that the licensing schema is present.

### Production binding source change

- Website PR #73, "Configure the Production licensing D1 database ID", merged on 18 December 2026 at `f1be4ec13ce63c0b85e4e25a6e76b0a282a20486`.
- `worker/wrangler.toml` now binds the single Production Worker D1 binding `DB` to `berkah-pos-licensing-prod` and its verified UUID.
- PR validation run #283 passed; post-merge Website CI run #239 passed.
- The TEST database is not bound to the public Worker. The existing `berkah-pos-qris` database was not modified.

### Backup and TEST restore safety hardening

- Website PR #74, "Harden licensing D1 backup and TEST restore isolation", remains open and unmerged. The latest head is `f46b2769274f0598e21a3261c52a6a9e6c6ff2c4`; PR validation run #288 passed. Earlier run #284 passed before the final Production migration helper and regression-test refinements.
- PR #74 changes the scheduled encrypted backup to export only the eight licensing application tables as data-only SQL, leaving schema and the `d1_migrations` bookkeeping table under Wrangler migration control.
- It adds separate Production and TEST migration helpers with fixed database name/UUID guards. The Production helper confirms that the public Worker config contains exactly one D1 binding and rejects the TEST and QRIS IDs. The TEST restore helper preserves TEST migration history, clears only TEST application rows in foreign-key-safe order, and requires the explicit `CONFIRM_TEST_D1_OVERWRITE=YES` guard.
- Do not treat PR #74 as part of `main` until it is reviewed and merged. Its successful CI validates repository source only; no remote migration, backup, or restore was executed by that PR or its CI.

### Current production-acceptance status

Child 3 source implementation and shared Worker/Android Ed25519 verification remain merged and CI-verified. Cloudflare production acceptance is still **BLOCKED / NOT COMPLETE** until all of the following are verified with owner-controlled Cloudflare resources:

1. Apply `worker/migrations/0001_initial.sql` remotely to Production D1 using the Production Wrangler configuration; separately apply and verify it on TEST D1 using the TEST-only configuration/helper.
2. Verify all eight licensing tables, constraints, migration state, and foreign-key integrity on both databases.
3. Provision the three Production Worker Secrets outside Git: `LICENSE_PRIVATE_KEY_PKCS8_BASE64`, `EMAIL_VERIFICATION_PEPPER`, and `EMAIL_OUTBOX_ENCRYPTION_KEY`. The private key must match the existing Android production SPKI fingerprint `1faa9a01f45de48972aefe62a58a772cbc7e9517101858a09b43a7bcbacbf51f`; the two 32-byte Base64 secrets must be independent.
4. Deploy the single licensing Worker and verify only the documented `/api/*` and `/version.json` routes. Verify parity between `/api/version` and `/version.json`. No second Worker or Pages Function is permitted.
5. Configure the private R2 bucket, enabled 90-day bucket-lock rule for `licensing/`, bucket-scoped credentials, and protected GitHub Environment `licensing-d1-backup`. Run the first encrypted Production backup, verify R2 read-back/checksum, and independently decrypt it with the offline age identity.
6. Restore a retained backup only into the separate TEST D1. Verify all eight table counts, foreign keys, shared `.btplic` signature vector, read-only status endpoint, and measured restore duration.

Production version-manifest variables remain unset until a genuine Production Signed APK has been signed and published with a verified HTTPS URL and exact SHA-256. Production email delivery remains a Child 4 dependency; Child 3 provides only the provider-neutral encrypted outbox and fake-sender tests. Child 4–7 remain unstarted.

No Cloudflare secrets, R2 credentials, age private identity, live Worker deployment, public route verification, first backup/read-back, or TEST restore has been evidenced. GitHub merge and CI success alone do not establish Production acceptance.


## Child 3 Final Implementation and Operations Record — 19 December 2026

This record supersedes earlier Child 3 notes that stated the Production and TEST migrations had not yet been applied. The historical notes above are retained as a chronology.

### Confirmed source changes and validation
- Website repository: `berkah-pos/Berkahtigaputeri`, single Worker `berkah-pos-licensing`, entry point `worker/src/index.ts`.
- Production D1 is pinned in `worker/wrangler.toml` to `berkah-pos-licensing-prod` (`bb2eb170-a0e0-4efa-b29f-3b1ed61f029c`). The public Worker has exactly one D1 binding. The TEST D1 is separate and is not bound to the public Worker; the existing QRIS D1 remains untouched.
- Production migration Actions run [#50277013451](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50277013451) completed successfully on 18 December 2026. Wrangler applied `0001_initial.sql` to the remote Production D1. The helper verified all eight licensing tables, recorded migration history, and zero foreign-key violations.
- TEST migration Actions run [#50267227333](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50267227333) completed successfully on 18 December 2026 against `berkah-pos-licensing-test`. It verified all eight licensing tables and zero foreign-key violations.
- Worker bundle dry-run [#50412458795](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50412458795) passed on 19 December 2026. It validated the exact Production route patterns, one D1 binding and successful Wrangler bundle compilation. This run did not deploy the Worker.
- Website CI [#50411984100](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50411984100) passed: Astro build generated 10 pages; acceptance tests 3 passed/0 failed; Worker tests 24 passed/0 failed.
- Follow-up Child 3 hardening restricts `POST /api/order` to the five specified fields (`storeName`, `email`, `whatsapp`, `hwid`, `term`). Client-supplied prices and all unknown fields are rejected. New automated regressions cover monthly/annual server prices, pending-only order creation, five incorrect verification-code attempts locking a pending generation, and the absence of a public `/api/license/generate` route. Final CI for these added tests is recorded after it completes.

### D1 schema and API boundaries
- The migration creates only commercial/licensing records: `customers`, `orders`, `licenses`, `hwid_claims`, `trial_verifications`, `email_outbox`, `reminders`, and `request_rate_limit_events`. It contains no POS products, inventory, stock, cashier, transaction, sales, reports, or financial-operation tables.
- Trial requests remain pending until explicit verification POST. The encrypted outbox holds delivery-only secrets; token/code hashes are stored in verification records. The trial confirmation batch consumes the verification, claims the HWID, inserts one seven-day trial, and enqueues exactly one welcome/licence email event and linked reminder.
- Trial issuance uses the permanent unique HWID claim, unique verification consumption ID, and one-trial-per-customer-row constraint. Repeated and concurrent confirmations cannot issue a second trial.
- The Worker exposes the Child 3 pending order, trial request, read-only verification GET, explicit verification POST, status check, non-enumerating resend, and the shared Worker version-manifest handler. No public signing/generation route exists. Child 4 payment endpoints and Child 6 admin endpoints remain out of scope.
- Signed licence payload remains the exact seven-field canonical Child 1 format. Ed25519 uses Cloudflare Workers Web Crypto; Cloudflare's [official Web Crypto support table](https://developers.cloudflare.com/workers/runtime-apis/web-crypto/) lists Ed25519 key import, sign and verify support. The Worker does not rely on Node-only crypto APIs.
- Worker/Android shared test vector was already verified by Android Bouncy Castle; modified payload bytes and a different public key are rejected. Test vectors use ephemeral test-only keys, not the Production private key.
- Order creation derives Rp99.900/30 days or Rp999.000/365 days server-side, creates only a PENDING order, and cannot issue a licence.

### Production acceptance still blocked
- Worker deployment and live routing: NOT VERIFIED. The latest successful run was a Wrangler dry-run only; it explicitly did not deploy. Live parity of `/api/version` and `/version.json` is not established.
- Worker Secrets `LICENSE_PRIVATE_KEY_PKCS8_BASE64`, `EMAIL_VERIFICATION_PEPPER`, and `EMAIL_OUTBOX_ENCRYPTION_KEY`: provisioning is NOT VERIFIED by available evidence. Preserve the existing Production Ed25519 identity; do not generate or rotate keys.
- Production version-manifest values remain unset pending a genuine Production Signed APK URL and SHA-256.
- The weekly encrypted D1 backup workflow is committed, but no successful Production export, private R2 upload/read-back, independent decryption, or 90-day object-lock verification is recorded.
- The TEST-only restore helper is committed and guarded, but a real restore has not been run because no retained encrypted Production backup has yet been evidenced. Record foreign-key/table-count/signature/API checks and elapsed time after that restore.
- The outbox and fake sender are Child 3 complete; selecting a real production email provider and supplying its adapter/credentials is Child 4 scope.

### Child 3 decision
Child 3 source implementation, database migrations, fixed price/entitlement rules, one-time HWID trial logic, provider-neutral encrypted outbox, API tests, version handler, and shared Worker-to-Android Ed25519 test compatibility are implemented. Production acceptance remains BLOCKED pending the owner-operated deployment, secret, backup and restore evidence above. Child 4 must not start until these Child 3 production acceptance requirements are accepted.


## Child 3 Regression and Final Source-CI Closure — 19 December 2026

- Website source commits on main:
  - Order endpoint contract hardening: `ea040f2ed0fb815abffac5aedd7ddc8dfe8347e0`.
  - Order, verification lockout and no-public-signing-route regression tests: `7144cb4a3431fb930179fe61435dac374766e705`.
  - Child 3 operational/runtime documentation update: `dbaaa4540865e01aa9fc8c6aa983ef911bb6f08a`.
- Website CI [#50486421989](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50486421989) passed on the test commit: acceptance tests 3 passed/0 failed; Worker tests 27 passed/0 failed; Astro built 10 pages.
- Website CI [#50486484591](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50486484591) passed on the subsequent documentation commit.
- Regression coverage now explicitly confirms fixed server-side monthly/annual price values, order creation remains PENDING and creates no licence, client price/unknown order fields are rejected, five incorrect code attempts lock the pending generation, and `/api/license/generate` is not a public route.
- The order endpoint now accepts exactly the five Child 3 request fields: `storeName`, `email`, `whatsapp`, `hwid`, and `term`. Child 4 payment fields are response-side additions and do not expand this request contract.
- The official Cloudflare Workers Web Crypto compatibility table lists Ed25519 key import, signing and verification. The Worker uses standard Web Crypto operations; see https://developers.cloudflare.com/workers/runtime-apis/web-crypto/.

### Final status boundary
Child 3 implementation and source-level acceptance checks are complete. Production D1 and TEST D1 migrations are remotely applied and verified. The remaining Production acceptance items are operational: actual Worker deployment/live route verification, proof that the three required Production Worker Secrets are provisioned, a successful encrypted Production backup with R2 retention/read-back, and a TEST-only restore from a retained backup. No claim of production-ready licence issuance is made until those items are evidenced. Child 4 remains out of scope and must not begin automatically.


## Child 3 Outbox Schema and Lifecycle Closure — 19 December 2026

This addendum supersedes any earlier statement in this mission log that the Child 3 remote D1 schema was fully migrated. The original migration state is now distinguished from the new additive migration.

### Website source changes on main
- Current website repository head: `berkah-pos/Berkahtigaputeri`, commit `13f6ebec49fb682b98778204bbe3126788c645d0`.
- New additive migration `worker/migrations/0002_email_outbox_delivery_metadata.sql` adds `email_outbox.trial_verification_id` (foreign key to `trial_verifications`), `template_variables_json` (non-secret template metadata) and an index for the verification link. The already-applied `0001_initial.sql` was not rewritten.
- Trial verification, trial welcome and licence-resend events persist separate non-secret template metadata. Trial verification and welcome events link to their originating verification; paid licence resend does not require a trial-verification reference. The provider-neutral sender receives template variables separately from the decrypted delivery-only envelope.
- When a new verification request supersedes the previous pending generation, its still-queued/failed verification event is marked non-retryable and the encrypted token/code payload and nonce are wiped. An hourly scheduled cleanup removes encrypted delivery-only payloads from UNKNOWN trial-verification events after their 24-hour pending verification expires. It does not remove paid/licence resend payloads. This uses the same Worker and adds no HTTP route.
- `worker/wrangler.toml` adds the hourly cleanup cron `0 * * * *`. The Worker dry-run validator now requires the exact cron, the two committed migrations, the two approved routes, and the one pinned Production D1 binding.

### Remote D1 migration state
- Production run [#50277013451](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50277013451) and TEST run [#50267227333](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50267227333) applied and verified **only `0001_initial.sql`** on 18 December 2026. Each verified the eight original application tables, recorded migration history and zero foreign-key violations.
- **`0002_email_outbox_delivery_metadata.sql` is committed but NOT yet evidenced as applied to either remote database.** The remote schema is not complete against the newest Child 3 source until this migration passes in both environments.
- Apply pending migrations from the hosted GitHub workflows (Wrangler is not supported by Android ARM64 Termux):
  1. [Licensing D1 Production migration](https://github.com/berkah-pos/Berkahtigaputeri/actions/workflows/licensing-d1-production-migration.yml), branch `main`, input `confirm_production_migration` = `APPLY_PRODUCTION_MIGRATION`.
  2. [Licensing D1 TEST migration](https://github.com/berkah-pos/Berkahtigaputeri/actions/workflows/licensing-d1-test-migration.yml), branch `main`, input `confirm_test_migration` = `APPLY_TEST_MIGRATION`.
- Both guarded workflows apply pending migrations and check the initial and additive migration records, eight licensing tables, the two new outbox columns, the outbox-to-verification foreign key, and zero foreign-key violations. Production remains pinned to `bb2eb170-a0e0-4efa-b29f-3b1ed61f029c`; TEST remains `c482177c-fcbf-4082-abcc-f8e868a4347b`. The QRIS D1 is excluded.
- After both migrations pass, run [Licensing Worker dry-run validation](https://github.com/berkah-pos/Berkahtigaputeri/actions/workflows/licensing-worker-dry-run.yml) on `main`. This compiles/validates the Worker but does not deploy it.

### Latest source verification
- Website CI [#50487396045](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50487396045) passed on 19 December with the 30-test Child 3 implementation.
- Website CI [#50487501796](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50487501796) passed on the current website documentation commit `13f6ebec49fb682b98778204bbe3126788c645d0`.
- Current CI results: Worker tests 30 passed/0 failed; website acceptance tests 3 passed/0 failed; Astro production build generated 10 pages.
- Added automated coverage includes fixed monthly/annual order pricing and pending-only order creation, rejection of client prices and unknown order fields, five-attempt verification code lockout, no public signing endpoint, outbox verification FK/template variables, non-retry of superseded verification email, and expiry cleanup of UNKNOWN verification envelopes.

### Production acceptance still blocked
- Production Worker has not been deployed and live `/api/*` plus `/version.json` routing/parity has not been verified. A dry-run is not a deployment.
- The current accessible records do not verify that Production Worker Secrets `LICENSE_PRIVATE_KEY_PKCS8_BASE64`, `EMAIL_VERIFICATION_PEPPER`, and `EMAIL_OUTBOX_ENCRYPTION_KEY` are provisioned. Preserve the existing Ed25519 identity and Android public key; do not generate or rotate keys.
- The public Production version variables remain unset until a genuine Production Signed APK has a verified HTTPS URL and final-file SHA-256.
- The encrypted backup workflow and TEST restore helper are committed, but no first Production backup/export, private R2 read-back/decryption, enabled 90-day retention proof, or quarterly TEST restore result is recorded. RPO and RTO are therefore not demonstrated.
- Production email-provider selection/adapter and credentials remain Child 4, not Child 3.

### Current Child 3 completion decision
Child 3 source-code implementation and automated source CI are complete and merged. The original remote `0001` migrations were verified, but the newly committed `0002` metadata migration remains pending in both remote databases. Worker deployment/secrets, first encrypted backup and TEST restore also remain owner-operated production acceptance tasks. Therefore **Child 03 is not yet fully production-accepted**. Do not begin Child 04 until the pending migrations and the required operational acceptance evidence are closed.


## Production D1 migration 0002 confirmed — 19 December 2026

Production migration Actions run [#50491701569](https://github.com/berkah-pos/Berkahtigaputeri/actions/runs/50491701569) completed successfully on 19 December 2026. The job log specifically confirms:
- `0002_email_outbox_delivery_metadata.sql` was applied remotely to the pinned Production D1.
- All eight licensing tables exist.
- The `trial_verification_id` and `template_variables_json` outbox columns exist.
- The `trial_verification_id` foreign key references `trial_verifications`.
- Production D1 foreign-key check: zero violations.
- Both `0001_initial.sql` and `0002_email_outbox_delivery_metadata.sql` appear in Production migration history.

The remaining TEST D1 application of migration 0002 is pending. The Cloudflare API token must be added separately as an Environment Secret to GitHub Environment `licensing-d1-test-migration`; Production environment secrets are not automatically shared. Then run the guarded TEST workflow on `main` with input `APPLY_TEST_MIGRATION`.

Production D1 schema is now current against Child 3 source. This does not deploy the Worker. After TEST migration, run the Worker dry-run; actual Worker deployment/live routes, production secret verification, first encrypted backup/read-back, 90-day R2 retention and a TEST restore remain outstanding. Child 3 is still not fully Production-accepted until those operational requirements are demonstrated.
