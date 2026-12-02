# Persistent QA APK updates and transaction-data preservation

## App identities and isolation

BERKAH POS uses three distinct Android application IDs:

- Production: `id.co.berkahtigaputeri.btp`
- Legacy CI debug: `id.co.berkahtigaputeri.btp.debug`
- Side-by-side QA preview: `id.co.berkahtigaputeri.btp.qa`

The QA APK is deliberately a separate installation. Installing or updating it does not uninstall, overwrite, migrate, clear, or otherwise modify the production app or the earlier `.debug` app. Each Android application ID receives its own private app storage, Room database, DataStore preferences, and files.

The first QA APK is installed once as a second application. It does not copy production transactions into QA. This is intentional: test builds remain isolated from the business's live data.

## Permanent QA signing identity

Android allows an APK to update an installed application only when the application ID and signing certificate are compatible. The earlier GitHub-hosted debug APKs were signed by runner-generated debug keys, which changed between CI runners. They therefore cannot be relied upon for in-place updates.

Distributable QA APKs now use a dedicated, persistent JKS signing key from the GitHub Actions Environment named `android-qa`. The Gradle build rejects a distributable QA build when persistent signing is required but the signing key is absent. It never silently produces a per-runner debug-signed artifact for distribution.

### One-time GitHub configuration

1. Open the repository settings and create/open the Environment named `android-qa`.
2. From the private QA signing setup bundle, add these four Environment **Secrets** exactly as listed in `GITHUB_ENVIRONMENT_SETUP.txt`:
   - `ANDROID_QA_KEYSTORE_BASE64`
   - `ANDROID_QA_STORE_PASSWORD`
   - `ANDROID_QA_KEY_ALIAS`
   - `ANDROID_QA_KEY_PASSWORD`
3. Add the Environment **Variable** `ANDROID_QA_CERT_SHA256` with the certificate fingerprint from the same setup file.
4. Keep the JKS file and passwords in a secure private backup. Never commit the keystore, its Base64 value, or passwords to the public repository. Do not regenerate or rotate this QA key after the first QA APK has been installed.

The QA key is only for the side-by-side `.qa` preview package. It is not the Google Play production upload key.

## Repeatable APK build and update flow

1. In GitHub Actions, run the `Android CI` workflow on `main`.
2. Set `build_qa=true`.
3. The QA job uses the dedicated `android-qa` Environment, builds package `id.co.berkahtigaputeri.btp.qa`, and verifies its signer fingerprint against `ANDROID_QA_CERT_SHA256`.
4. The QA APK `versionCode` is set to the monotonically increasing GitHub Actions run number. Each later workflow run therefore has a higher version code than the previous QA artifact.
5. Download the `berkah-pos-qa-<run number>` artifact. Install the first QA APK once. Install future QA APKs over that same QA app; Android should perform a normal in-place update.

A future QA update must keep all three properties unchanged: the `.qa` application ID, the persistent QA signing key, and a strictly increasing version code. If any is changed, Android may reject the update or treat it as a different app.

## Transaction and local-data preservation

- Updating the QA APK with the same package ID and signing identity replaces application code; Android retains that app's private data directory.
- The Room database filename remains `berkah-pos.db` inside each app's own private sandbox. Package separation means the production and QA databases are not shared.
- The Room database schema is currently version 4. Future schema changes must use forward Room migrations and migration tests. Do not add destructive migration fallbacks or startup code that clears the database.
- The app's current migration chain preserves historical transaction headers, transaction items, product records, and snapshots. The migration instrumentation tests verify preservation of existing sales.
- Do not uninstall the production or existing debug app, and do not use Android's Clear data action as part of QA APK installation.

## Important boundary

The first QA installation is not an update of the production app and intentionally starts with a separate local database. Existing production transactions stay in the original production installation. Later QA APKs update only the QA installation and preserve the QA installation's own transactions and settings. A production release is built separately as a signed AAB with the production application ID and the production signing identity.
