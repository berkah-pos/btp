# Prompt 08 — Permanent Application ID and non-Play direct APK preflight

**Audit date:** 24 December 2026  
**Android main:** `c7a4201f7296134343edccfc70d7fc3ade21e76e`  
**Website/Worker main:** `36411c9ea0002f8ae8bceed5fd2b7f2578b5e72a`  
**Result:** **SOURCE IDENTITY CONSISTENT — NO APPLICATION ID CHANGE REQUIRED**

## 1. Authoritative identity

| Item | Current value | Source |
|---|---|---|
| Selected internal Application ID | `id.co.berkahtigaputeri.btp` | `app/build.gradle.kts`, release ledger |
| Kotlin namespace | `id.berkahtigaputeri.basicpos` | `app/build.gradle.kts` |
| Gradle property | `btpApplicationId` | `app/build.gradle.kts` provider |
| GitHub Actions variable name | `BTP_APPLICATION_ID` | Android CI and QA workflow environment mapping |
| Release ledger Application ID | `id.co.berkahtigaputeri.btp` | `release/version-ledger.properties` |
| Release ledger namespace | `id.berkahtigaputeri.basicpos` | `release/version-ledger.properties` |

Source references:
- [Gradle application configuration](https://github.com/berkah-pos/btp/blob/main/app/build.gradle.kts) — blob `f425cb7929370d74aff5fd1df37aff39bd44b1e4`.
- [Internal release ledger](https://github.com/berkah-pos/btp/blob/main/release/version-ledger.properties) — blob `936e3270ca24ed9481fcfb1df223238c0ef0a626`.
- [Android manifest](https://github.com/berkah-pos/btp/blob/main/app/src/main/AndroidManifest.xml) — blob `3b08af426ce7b8b99bdc0ddcec099045ffea2d55`.

The modern Android manifest intentionally has no hard-coded `package` attribute. Gradle's `namespace` and `defaultConfig.applicationId` supply the source namespace and installed package identity. The source does not contain a conflicting manifest package declaration.

Gradle reads `btpApplicationId`, defaults only to the selected candidate for local/source builds, and rejects any configured value other than `id.co.berkahtigaputeri.btp`. Release workflows pass `BTP_APPLICATION_ID` as `ORG_GRADLE_PROJECT_btpApplicationId` and validate the built AAB/APK manifest against the approved variable. The remote value of the GitHub variable itself was not inspected and must not be inferred from source wiring.

## 2. Update-caller identity enforcement

The current Android update caller is `app/src/main/java/id/berkahtigaputeri/basicpos/data/update/AppUpdateManager.kt` (blob `755074a15c0116e32fef26d715d017029c8f693c`).

It:
- permits Production update checks only when build type is `release` and installed `packageName` equals `EXPECTED_APPLICATION_ID`;
- fixes `EXPECTED_APPLICATION_ID` to `id.co.berkahtigaputeri.btp`;
- accepts only the exact five-field version manifest and byte-identical `/version.json` / `/api/version` responses;
- restricts manifest and APK URLs to the approved HTTPS company host and rejects redirects;
- verifies downloaded APK SHA-256, package ID, versionCode/versionName, non-debuggable state and signer certificate continuity against the installed app.

The associated `VersionManifestValidatorTest.kt` covers exact manifest fields, URL host restrictions, byte-identical endpoint responses and checksum matching. The current Android CI #1194 passed the unit/lint/release-bundle and strict dependency-verification jobs.

## 3. Worker manifest and customer-facing material

Worker `worker/src/index.ts` (Website main blob `54801f9f6e28835c886862a8e820b8b253932b36`) exposes the five version metadata fields:
`versionCode`, `versionName`, `apkUrl`, `sha256`, and `releaseNotes`.
It does not define a second Application ID or a conflicting package identity. The Android update caller verifies the actual downloaded APK package ID before installation.

Reviewed current release/customer documentation:
- Android `docs/RELEASE_PROCESS.md`: direct signed APK is the customer artifact; AAB is internal only; no Google Play/Play Console/Play Billing submission.
- Android `docs/ANDROID_SIGNED_RELEASE_READINESS.md`: same stable package and namespace; internal ledger and owner-controlled release gates.
- Android `README.md`: direct APK decision and identity values are consistent.
- Android `docs/TERMS_OF_SERVICE.md`: no conflicting package ID or Play submission requirement found.
- Android `docs/STORE_LISTING.md`: historical Play Store draft; now marked ARCHIVED / SUPERSEDED and not a publication or customer-distribution instruction.

The Application ID is the selected internal package identity for Android install/update compatibility. It is **not** a Play Store reservation or proof that a Play listing exists.

## 4. Release ledger and independent gates

The source-controlled `release/version-ledger.properties` is present and matches the selected Application ID and namespace. Current fields deliberately remain:
- `distribution_history_confirmed=false`;
- `first_release_confirmed=false`;
- last-distributed metadata blank; and
- `next_approved_version_code` blank.

These values must not be guessed or inferred from CI run numbers, old AABs, QA builds or Play Console history. A future owner-approved ledger change must record previous release identity (or explicitly confirm no prior distribution), next monotonic versionCode, versionName, source SHA, APK SHA-256, signer certificate fingerprint, release date, official HTTPS URL and approval reference.

Android Developer Verification in Indonesia is **not assessed by this source audit**. It remains a separate Prompt 11 policy gate. No Android Developer Console account, package registration, payment, identity submission or bypass was attempted. Any legal/account decision belongs to an authorized adult company representative.

## 5. Discrepancy and decision log

| Check | Result |
|---|---|
| Application ID across Gradle and ledger | MATCH |
| Kotlin namespace across Gradle and ledger | MATCH |
| Gradle property and GitHub variable wiring | PRESENT; remote variable value not independently verified |
| Alternate-ID guard | PRESENT; configured alternate ID fails the Gradle guard |
| Android manifest package declaration | No hard-coded package attribute; Gradle owns application ID |
| App update caller package/signer checks | PRESENT |
| Worker version metadata package conflict | NONE FOUND; manifest intentionally carries version metadata only |
| Play Console requirement in current release process | NONE |
| Legacy Store Listing draft | Archived/superseded by this PR |

## 6. Operational impact and conclusion

No Application ID, namespace, Worker metadata, GitHub variable, signing material, version ledger value, Production resource, staging resource or traffic was changed. No signing workflow was dispatched; no APK was generated, installed, hosted or published. No physical-device test or Android Developer Verification policy determination is claimed.

**Conclusion:** no source identity change is justified. Preserve `id.co.berkahtigaputeri.btp` and `id.berkahtigaputeri.basicpos` unchanged. Continue only after owner-controlled distribution history/version approval and the separate Prompt 11 policy review.
