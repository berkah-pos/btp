# BERKAH POS QA Preview APK — clean-install-only, separate QA signer

Status: **repository standard**. The QA Preview is an internal test build. It is not a Production release and must not be installed as an update over Production.

## 1. Application identity

- Production Application ID: `id.co.berkahtigaputeri.btp`
- QA Preview Application ID: `id.co.berkahtigaputeri.btp` (the same permanent package identity)
- Kotlin namespace: `id.berkahtigaputeri.basicpos`
- Production signer: established company-controlled Production APK certificate.
- QA Preview signer: a separate persistent QA certificate stored only in the protected GitHub Environment `android-qa`.

The QA build does not change the permanent Application ID or create a third application variant. The separate signer intentionally prevents a QA APK from replacing/updating a Production-signed installation.

## 2. Clean-install and data consequences

QA Preview is **clean-install-only**:

- It may be installed only when no BERKAH POS Production package is installed on the target device.
- It cannot be installed over Production because the signing certificates are intentionally different.
- Production cannot be installed over QA Preview as an in-place update for the same reason.
- QA Preview and Production cannot be installed side by side because they retain the same Application ID.
- Switching from QA Preview to Production requires uninstalling QA first. Uninstalling deletes the QA app's local Room database, DataStore and app-private files. Use synthetic/test data only.

The owner confirmed that the prior QA Preview app had already been uninstalled. Before a new clean install, still check Android Settings → Apps and verify that no BERKAH POS app with package ID `id.co.berkahtigaputeri.btp` remains.

Never install QA Preview on a phone that contains Production business records. Do not uninstall a live Production app or clear its data to make QA fit. Use a controlled test phone with synthetic data.

## 3. Separate QA signing identity

The QA workflow uses only protected Environment `android-qa` values:

- `ANDROID_QA_KEYSTORE_BASE64`
- `ANDROID_QA_STORE_PASSWORD`
- `ANDROID_QA_KEY_ALIAS`
- `ANDROID_QA_KEY_PASSWORD`
- `ANDROID_QA_CERT_SHA256` (Environment variable)

The workflow does not reference or load `ANDROID_UPLOAD_*` Production signing secrets. Gradle fails QA packaging if Production signing material is present, if QA signing material is incomplete, or if the QA build is not explicitly marked clean-install-only.

Do not copy Production keystore/passwords into the QA Environment. Do not commit either keystore or any Base64 material, alias/password or secret. Do not send signing secrets in PRs, issues or chat.

## 4. QA versioning is separate from Production

- `release/version-ledger.properties` remains the sole source of Production distribution history and Production versionCode assignment.
- `release/qa-preview.properties` contains a QA-only clean-install versionCode and policy marker. It is not a Production release assignment and is not written to the Production ledger.
- The current QA-only versionCode is `1`; it is usable only as a fresh installation of the QA package. The user must uninstall QA before installing a future Production APK.
- The QA workflow never consumes `next_approved_version_code`, `distribution_history_confirmed`, a GitHub run number, or a Production-candidate version.
- The QA build adds the version-name suffix `-qa-preview`, is debuggable, and is blocked from offering the normal Production updater.

No QA build may be represented as a Production release, customer distribution, prior-distribution evidence, or a versionCode consumed by the Production ledger.

## 5. Build and validation

Workflow: `.github/workflows/qa-apk.yml`, manually dispatched from the current `main` branch, using the protected `android-qa` Environment.

The workflow:

1. Requires an explicit `clean_install_only=true` acknowledgement.
2. Checks out the latest Android `main` source.
3. Validates `release/qa-preview.properties` with `scripts/verify-qa-preview-config.py`.
4. Loads the separate QA signing key from `android-qa` only.
5. Builds `assembleQa` with strict Gradle dependency verification, the QA-only versionCode and `btpQaCleanInstallOnly=true`.
6. Verifies Application ID, QA version/name, `debuggable=true`, APK alignment, APK signature and the exact QA certificate SHA-256 fingerprint.
7. Installs the APK on a wiped Android 10 API 29 emulator, launches the main activity, verifies the package/process and fails on an AndroidRuntime fatal exception.
8. Uploads only the QA APK, metadata, checksum, installation guide and clean-install smoke-test result for seven days. Failure diagnostics are retained for one day.

The normal Android CI continues to validate unit tests, lint, Room and unsigned release-bundle checks. The QA workflow is a separate manual path and does not sign or publish Production.

## 6. Installation instructions

Before installing:

1. Confirm no app with package ID `id.co.berkahtigaputeri.btp` is installed. Do not replace an existing Production installation.
2. Download the latest successful `BERKAH POS QA Clean-Install Preview` workflow artifact ZIP and extract it once.
3. Read `BUILD-METADATA.txt` and verify the package ID, QA version, source commit, QA signer fingerprint and `installMode=clean_install_only`.
4. Verify the APK checksum with Termux:
   `sha256sum --check SHA256SUMS`.
5. Copy `BERKAH-POS-QA.apk` to Downloads and use Android's normal installer confirmation. Do not disable Play Protect or bypass security warnings. If installation is blocked, cancel and report the exact message.

To return to Production:

1. Use only synthetic/test data in QA.
2. Uninstall QA Preview. This deletes its local test database and files.
3. Install the separately verified Production Signed APK from the company HTTPS source.
4. Do not attempt an in-place update from QA to Production or from Production to QA.

If Android reports an existing package, signature conflict, version problem or security warning, cancel. Do not delete a Production installation to bypass the error.

## 7. Data and privacy

- QA Preview is internal testing and not customer distribution.
- Use synthetic data only. Never place merchant transactions, production backups, credentials or signing material in an Actions artifact or log.
- POS data stays on-device; this build does not add cloud sync, telemetry or remote AI.
- QA and Production share the same Android package name but use different signing certificates, so switching channels requires uninstall/reinstall and does not preserve QA local data.
