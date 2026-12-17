# BERKAH POS QA Preview APK — Single Application Identity

Status: **repository standard**. This document defines the only permitted QA Preview identity and installation method.

## 1. One application identity

BERKAH POS has one Android application identity:

- Application ID: **id.co.berkahtigaputeri.btp**
- Kotlin namespace: **id.berkahtigaputeri.basicpos**
- APK signer: the established **Production APK signing certificate**

Both permitted APK outputs use that exact application ID and signing certificate:

1. **Production Signed APK** — customer distribution.
2. **QA Preview APK** — controlled internal testing only.

QA Preview is a build type, not a second application. There is no `.qa.preview` or `.debug` application ID and no separate QA signing certificate. QA Preview uses the production signing configuration; the build must fail if the production signing values are not supplied.

## 2. Installation and data consequences

Production and QA Preview cannot be installed side by side. They share the same Android package identity and app-private sandbox, including Room databases, DataStore and private files.

Installing QA Preview over Production updates/replaces that same installation. Installing Production over QA Preview does the reverse. With the same signing certificate and an accepted version code, Android preserves the existing app data during an in-place update. QA Preview is not an isolated or empty database.

Use a dedicated, controlled test device and synthetic data. Do not replace a live business installation with QA Preview unless the owner explicitly intends to test against that exact local data. Back up important POS data before testing. Never uninstall or clear data as a routine update step.

## 3. Production signing identity

The only APK signing identity is the already-established production APK release identity. Do not generate, rotate, or replace it as part of QA work.

The QA workflow obtains the same protected values from GitHub Environment **android-release**:

- `ANDROID_UPLOAD_KEYSTORE_BASE64`
- `ANDROID_UPLOAD_STORE_PASSWORD`
- `ANDROID_UPLOAD_KEY_ALIAS`
- `ANDROID_UPLOAD_KEY_PASSWORD`

It verifies the resulting APK fingerprint against the Environment variable:

- `ANDROID_UPLOAD_CERT_SHA256`

The workflow does not read `ANDROID_QA_*` secrets or use the old `android-qa` signing identity. The old Environment values are not used by source-controlled workflows; removing those settings from GitHub must be done by an owner with Environment administration access.

Never commit a keystore, Base64 keystore, alias, password or secret. Do not send signing secrets to pull-request or fork workflows.

## 4. Version policy

The QA workflow requires the owner to enter the exact production-candidate `versionCode` through `workflow_dispatch`. It does not use the GitHub run number as an application version.

For the same release candidate, QA Preview and Production use the same `versionCode`; QA Preview only adds the `-qa-preview` version-name suffix. The workflow builds a temporary previous version (`versionCode - 1`) for its emulator install/update test, then uploads only the current QA Preview APK.

Never issue a QA Preview with a version code higher than the next intended Production release. The Gradle configuration requires an explicit version code and production signing for QA APK packaging.

## 5. Build and validation

The QA workflow is `.github/workflows/qa-apk.yml` and is manually dispatched from **main**. It checks out the current `main` source and uses the protected `android-release` Environment. The workflow:

1. Requires an owner-supplied production-candidate version code.
2. Builds two same-identity QA versions for emulator installation/update validation.
3. Verifies the exact production application ID, debuggable QA state, version codes, APK alignment and production signing-certificate SHA-256 fingerprint.
4. Tests clean install, launch, in-place update and app-private data preservation on an Android 10 emulator.
5. Uploads only the current QA Preview APK with metadata, checksum and installation guide.

The normal Android CI workflow runs unit tests, lint and unsigned release-bundle checks. It does not assemble or upload a DEBUG APK and does not produce a separate QA APK.

## 6. Installation rules

Before installing:

- Confirm the artifact came from a successful QA workflow run.
- Check `BUILD-METADATA.txt` for application ID `id.co.berkahtigaputeri.btp`, version code and production certificate fingerprint.
- Verify `SHA256SUMS`.
- Confirm the selected tester device contains only the intended test data.

To install/update QA Preview, open `BERKAH-POS-QA.apk` from the device's Downloads folder and use Android's Install/Update action. Do not uninstall the existing BERKAH POS package or clear its data.

To return to Production, install the Production Signed APK with the same certificate and an equal or higher version code. It updates the same application installation.

If Android reports `App not installed`, signature mismatch or version downgrade, cancel. Do not clear data or uninstall the app to bypass the failure; investigate the certificate, package ID, version code and checksum.

## 7. Data and privacy

- Use synthetic/test data in QA.
- Never place customer transactions, merchant data, production backups, credentials or signing material in an Actions artifact or log.
- QA and Production share the same local data location because they share one application identity.
- No POS data is sent to the licensing service or included in the APK signing process.
