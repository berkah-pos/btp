# Proses release cloud

## CI dan runner
- Semua job memakai standard GitHub-hosted `ubuntu-24.04`; self-hosted runner dilarang.
- Repository ini sengaja public. Standard runners public repository tidak dikenakan biaya per menit, tetapi artifact storage tetap berkuota.
- Pull request menuju `main` menjalankan unit test, lint, dan debug build. Push langsung ke `main` juga menjalankan quality workflow; branch feature yang memiliki PR tidak menjalankan build push duplikat.
- Quality bootstrap retries known transient Compose Compiler and Android Gradle Plugin marker repository-resolution failures up to five attempts with bounded backoff (15/30/60/90 seconds); all other build failures fail immediately.
- Quality job juga memproses merged release manifest dan mengekspor `releaseRuntimeClasspath` dependency inventory ke `release-audit/` dalam Android CI evidence artifact. Ini memungkinkan review permission dan SDK tanpa membuka signing secrets.
- Signed AAB/APK hanya melalui `workflow_dispatch` di branch `main`, exact approved source SHA, versionCode owner-approved, dan approval Environment `android-release`. Ada dua mode yang saling eksklusif: `build_release=true` untuk standard release (tetap mewajibkan live Worker manifest HTTP 200/parity sebelum signing), atau `bootstrap_signed_candidate_only=true` untuk menghasilkan signed candidate ketika manifest belum siap. Bootstrap melewati hanya preflight Worker tersebut; tidak memublikasikan APK atau mengubah Worker/traffic/Play Store. Pull-request quality workflow tetap hanya menghasilkan AAB **unsigned**.
- Workflow dibatasi permission `contents: read`; secret hanya tersedia di job release melalui Environment.
- Build tidak pernah memublikasikan otomatis ke Google Play.
- Readiness checklist signed Android Release dan version gate: [docs/ANDROID_SIGNED_RELEASE_READINESS.md](ANDROID_SIGNED_RELEASE_READINESS.md).

## Standard instalasi dan update APK QA Preview

Dokumen kanonis: [Standar Instalasi, Update, Signing, dan Preservasi Data APK QA](QA_APK_SIGNING_AND_DATA_PRESERVATION.md).

- Build QA menggunakan workflow mandiri `.github/workflows/qa-apk.yml`, terpisah dari Android CI utama. Workflow selalu mengambil source aplikasi terbaru dari `main`.
- QA Preview memakai application ID `id.co.berkahtigaputeri.btp` dan sertifikat APK Production yang sama dari Environment `android-release`. `versionCode` harus diberikan eksplisit oleh owner dan sama dengan kandidat Production yang diuji.
- Artifact `berkah-pos-qa-<run-number>` hanya boleh diunggah setelah package ID, version, signature fingerprint, dan 16 KB alignment tervalidasi. Artifact memuat APK, metadata, checksum, dan panduan instalasi.
- QA Preview bukan aplikasi atau sandbox terpisah. Instalasi QA mengganti/memperbarui package Production yang sama dan berbagi Room, DataStore, serta data lokal. Gunakan perangkat QA khusus dengan data sintetis.
- APK QA ditandatangani dengan production APK key yang sama dan dapat menggantikan build Production pada package yang sama. Jangan memasukkan data transaksi nyata ke artifact.
- Contoh validasi pertama yang selesai: [BERKAH POS QA APK Run #6](https://github.com/berkah-pos/btp/actions/runs/47068279632).

## Current source baseline for Prompt 21–25 remediation — 16 December 2026

- Android `main` at branch creation: commit [`c2f770c4afbd94ef00ad975b19508897ed9fac29`](https://github.com/berkah-pos/btp/commit/c2f770c4afbd94ef00ad975b19508897ed9fac29), tree `9b48bb56e7bcd0c87ce945578dc595df8d6c83f7`.
- The previous `638ab9b9` / tree `11a86a47` snapshot and Android CI #1101 are historical evidence only; they do not validate this newer source head.
- Room runtime is schema v8 with sequential migrations 1→8. POS/Room instrumentation is a separate workflow and is not implied by Android CI.
- CI for the Prompt 21–25 remediation branch must pass before merge. Do not treat a branch build as a production release.
- Android CI success does not prove a signed release AAB, Play Console submission, or owner-completed Data Safety/Ads declarations. Verify the actual release binary and Console state before publishing.

## Historical CI checkpoint — 28 November 2026 (Android CI #125 / POS and Room #75)

**Android CI [run #125](https://github.com/berkah-pos/btp/actions/runs/46083906927)** completed successfully on source head `1eda0369eedb3d88cff9ba7c3a077cebb24ce8c5`:
- `testDebugUnitTest`: **35 tests, 0 failures, 0 errors, 0 skipped**, verified from seven JUnit XML files.
- `compileDebugAndroidTestKotlin`: successful.
- Debug lint: **0 errors, 3 warnings** (`OldTargetApi` at target API 36; `AndroidGradlePluginVersion` recommends newer Gradle 9.9.3 and AGP 9.5.3/9.3.3).
- Debug APK built and uploaded.
- `zipalign -c -P 16 -v 4` and all four packaged 64-bit native ELF 16 KiB checks passed.
- Merged release manifest, `releaseRuntimeClasspath` inventory, and Play Store graphics captured.
- Unsigned release AAB candidate built and uploaded; Bundletool 1.18.3 validation succeeded, `dump config` contained `PAGE_ALIGNMENT_16K`, and all four packaged 64-bit native ELF LOAD segments passed the 16 KiB audit. The candidate is not signed.
- Signed release AAB, reviewed-baseline strict verification, and clean strict verification were skipped.

Artifacts:
- [Debug APK, JUnit/lint reports, Room schemas, and release audit](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238826460).
- [Play Store listing graphics](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238596711).
- [Unsigned AAB candidate](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238796397); extracted AAB SHA-256: `1d38a5c4814ebb861b0bf0b695726399c26708c14070248947fb40bb8c4ac336`.

**POS and Room Instrumentation Tests [run #75](https://github.com/berkah-pos/btp/actions/runs/46083906878)** completed successfully on the API 36 hosted emulator:
- `connectedDebugAndroidTest`: **5 tests, 0 failures, 0 errors, 0 skipped**.
- Two historical v1 SQLite fixtures migrated through production `MIGRATION_1_2`; Room validated schema v2.
- Three checkout tests cover duplicate-line aggregation, rollback after a conditional stock-decrement failure, and concurrent checkout of the last stock unit.
- [POS/Room instrumentation JUnit report and emulator outputs](https://github.com/berkah-pos/btp/actions/runs/46083906878/artifacts/15238442704).

All three strict UTF-8 backup-decoder tests passed in Android CI #125.

## 16 KB page-size checks

The quality job runs `zipalign -c -P 16 -v 4` on the debug APK and checks `PT_LOAD` alignment for packaged `arm64-v8a` or `x86_64` shared libraries. The PR quality job also builds an unsigned release AAB candidate, runs Bundletool `validate`, requires `dump config` to report `PAGE_ALIGNMENT_16K`, and audits native ELF alignment. Debug APK ZIP alignment, AAB page-alignment configuration, and all four packaged 64-bit native library checks **passed** on Run #125. This does not verify a signed AAB, upload certificate, or Play-distributed APK.

## Bundletool integrity

Bundletool 1.18.3 is downloaded from the official Google release URL. The workflow now checks the JAR SHA-256 before execution: `a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29` (official GitHub release asset digest). Android CI #125 verified the downloaded JAR against this SHA-256 (the runner log reports `OK`), then Bundletool validation, `PAGE_ALIGNMENT_16K`, and all four packaged 64-bit native ELF checks passed.

## Organization Play Console account — prior owner confirmation

A prior owner confirmation recorded that the app would be submitted through a Google Play Organization developer account. This is historical project information, not live evidence of current Console verification or submission status. The owner must re-check the current Play Console account type, organization verification, required fields, Data Safety declarations, Ads declarations, and release status at submission time. Do not claim the Console form has been submitted based on this repository note.

Before release, complete organization verification in Play Console:
- D-U-N-S number and matching legal organization name/address in the linked Google payments profile.
- Official organization registration document and identity document for an authorized representative, if requested by Google.
- Verified organization phone number, verified developer email/phone, and official organization website.
- Confirm public developer-profile contact details.

Google says D-U-N-S registration is free and can take up to 30 days. Use the official [organization account information requirements](https://support.google.com/googleplay/android-developer/answer/13628312) and [identity verification guidance](https://support.google.com/android-developer-console/answer/16641416).

## Public repository variables

Optional repository Actions Variables:
- `BTP_SAAS_URL`: HTTPS URL for the BERKAH TIGA PUTERI SaaS information page.
- `BTP_SUPPORT_EMAIL`: official support email address.

The Gradle build accepts these through `ORG_GRADLE_PROJECT_btpSaasUrl` and `ORG_GRADLE_PROJECT_btpSupportEmail`. `BTP_SAAS_URL` remains empty unless a verified service URL is supplied. The support email defaults to `admin@berkahtigaputeri.co.id` when the variable is absent or blank; a non-empty repository variable can override it. The app also includes the official website and Privacy Policy URLs. The owner must verify that the email inbox is operational, monitored, and available for Google's OTP verification before publication.

## Permanent application ID

The owner-selected domain-derived application ID for the next build is `id.co.berkahtigaputeri.btp` from `berkahtigaputeri.co.id`. The Kotlin source namespace remains `id.berkahtigaputeri.basicpos` to avoid an unnecessary package refactor. Confirm the candidate is available in Play Console and that no app has already been published under the previous ID. Configure repository Actions Variable `BTP_APPLICATION_ID` to exactly `id.co.berkahtigaputeri.btp`; Gradle fails closed on a mismatch and the signed release workflow also enforces the exact value. The value becomes permanent after first publication; do not change it later.

## GitHub Environment `android-release`

Buat dan konfigurasi environment melalui Settings → Environments → android-release:
1. Batasi deployment branches/tags agar hanya branch `main` yang diizinkan.
2. Aktifkan required reviewer/approval manual sebelum job release dapat mengakses secret.
3. Tambahkan secrets berikut:
   - `ANDROID_UPLOAD_KEYSTORE_BASE64`
   - `ANDROID_UPLOAD_STORE_PASSWORD`
   - `ANDROID_UPLOAD_KEY_ALIAS`
   - `ANDROID_UPLOAD_KEY_PASSWORD`

Keystore harus dibuat/dipegang pemilik aplikasi melalui proses aman. Jangan pernah commit keystore atau password. Workflow gagal secara eksplisit jika secret belum tersedia; tidak membuat atau mengklaim upload key secara otomatis. Jangan pernah mengirim secret ke workflow pull request atau fork.

**Status verifikasi Environment:** keberadaan empat signing secrets, variabel `ANDROID_UPLOAD_CERT_SHA256`, pembatasan deployment branch, dan konfigurasi required reviewer pada Environment `android-release` tidak dapat dibaca dari source repository. Status semuanya **UNVERIFIED** sampai pemilik memeriksanya di Settings → Environments → android-release. Keberadaan deklarasi `environment: android-release` dalam YAML tidak membuktikan bahwa reviewer atau secret telah dikonfigurasi.

## Historical dependency verification review — Run #110 (prior source tree)

The reviewed candidate described below is pinned to Android CI Run #110 on source commit `403fcf21a3b57037f6b24319431727ceda98e36a`. This is historical dependency-review evidence, not the current Android `main` source baseline or proof that a new release candidate has passed clean strict verification:
- Source run: [Android CI #110](https://github.com/berkah-pos/btp/actions/runs/46064751388), workflow ID `432452966`, run ID `46064751388`, branch `feat/basic-pos-mvp`; quality job `140727247533` succeeded.
- Source artifact: `berkah-pos-debug-110`, artifact ID `15230362895`, archive SHA-256 `93c62c7389f631186775b8c2fcc9345015cbd066fe1bdc990d3b6632c36238fb`.
- The archive digest was independently checked after download. Its `gradle/verification-metadata.xml` SHA-256 is `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`, with **578 components / 960 unique SHA-256 artifact entries**. Android CI #111, #112, and #125 produced the same metadata hash and inventory.
- Structural validation found no duplicate component/artifact coordinates, malformed SHA-256 values, or unexpected checksum origins. `verify-metadata=true`; `verify-signatures=false`.
- Compared with Run #106 (AGP 9.5.3, 462/758), Run #110 (AGP 9.3.1, 578/960) adds 175 components, removes 59, and adds one artifact hash to a shared component. Most changes are build/AGP and Android Test Platform dependency graph changes. The separate release runtime inventory does not show added app runtime SDKs.
- The historical workflow guard was pinned to Run #110, its source commit, quality job, archive digest, metadata SHA, and 578/960 inventory. The baseline was not committed in that historical review and `--dependency-verification=strict` had **not passed** at that point. Check the current workflow/release candidate for fresh evidence.
- SHA-256 pinning is not publisher-signature authentication; signature verification remains disabled.

## Output dan retensi — workflow saat ini
Batas berikut mengikuti `retention-days` yang saat ini didefinisikan di `.github/workflows/android-ci.yml`, `room-migration-tests.yml`, dan `qa-apk.yml`. Ubah dokumen ini bila konfigurasi workflow berubah.

| Artifact | Retensi |
|---|---:|
| Room v1/v5 KSP schema artifacts | 7 hari |
| Unsigned PR AAB candidate dan Play Store graphics | 7 hari |
| Signed release AAB + metadata/checksum (standard mode) | 7 hari |
| Bootstrap signed candidate AAB/APK | 1 hari |
| Android CI evidence (laporan; tanpa DEBUG APK) | 3 hari |
| Clean strict dependency verification reports | 3 hari |
| QA Preview APK terverifikasi | 7 hari |
| QA install/update failure diagnostics | 1 hari |
| POS/Room instrumentation screenshots | 7 hari |
| POS/Room instrumentation reports dan emulator diagnostics | 1 hari |

- AAB tidak dikomit ke source tree.
- GitHub Actions menerapkan kuota penyimpanan dan kebijakan retensi sesuai plan serta konfigurasi repository; periksa Settings → Actions → General sebelum mengubah masa simpan.
- GitHub Release pada repository public akan bersifat public. Jangan menyimpan artefak rahasia atau data pelanggan di Releases. Gunakan Actions Artifacts untuk distribusi build; setiap artefak release yang dibagikan dari repository ini harus dianggap dapat diakses publik.



## Bootstrap signed candidate only — artifact prerequisite for Worker metadata

The Worker version manifest requires five `PRODUCTION_*` values derived from a real final signed APK. The standard signed-release job checks the current Worker manifest before signing. When the five values are absent, that creates a bootstrap dependency cycle: the job needs the signed APK to populate the manifest, but refuses to sign until the manifest is already populated.

The Android CI workflow now exposes a separate, mutually exclusive manual mode:

| Input | Bootstrap setting |
|---|---|
| `build_release` | `false` |
| `bootstrap_signed_candidate_only` | `true` |
| `acknowledge_public_candidate_artifact` | `true` (mandatory; repository is public) |
| `approved_commit_sha` | Exact full 40-character main SHA |
| `production_version_code` | Next unused positive code verified against Play Console |

The bootstrap run:
- remains limited to `main` and exact `GITHUB_SHA` / checked-out HEAD equality;
- requires the existing `quality` and `strict-quality` jobs to pass;
- requires approval of GitHub Environment `android-release` before signing secrets are available;
- uses the existing owner-provisioned signing identity and does not generate/replace keys;
- retains application ID, version code, dependency baseline, AAB signature/certificate, Bundletool, PAGE_ALIGNMENT_16K, native ELF, universal APK signature, non-debuggable, ZIP alignment and SHA-256 checks;
- skips only the live Worker `/api/version` and `/version.json` HTTP 200/body/header parity preflight.

The output artifact is `berkah-pos-bootstrap-signed-candidate-<run-number>`. Its metadata identifies `candidateMode=bootstrap_signed_candidate_only`, records that Worker manifest preflight was not performed, sets `candidateArtifactRepositoryVisibility=public` and records the public-artifact acknowledgement, and marks APK hosting, distribution authorization, Worker metadata change, Worker Version upload/deployment and Play Store upload as false. Its retention is one day.

**Artifact access warning:** `berkah-pos/btp` is a public repository. GitHub documents that anyone with repository read access can download workflow artifacts. This signed candidate artifact is not confidential while it exists; do not include private data or secrets in it. One-day retention limits exposure time but does not make the artifact private. Download it promptly and store it in owner-controlled restricted release storage.

**This mode creates an owner-reviewable signed candidate only.** It does not publish/host the APK, change the five Worker variables, create or upload a Worker Version, create a Worker deployment, change traffic, upload an AAB to Play Console, or initiate rollout. Download the artifact into owner-controlled restricted release storage and review its signatures, version metadata, certificate and checksums. The final APK SHA-256 and hosting URL can only be finalized after the exact APK exists and is hosted.

Use the standard `build_release=true` mode for the later final release process; it retains the current live Worker manifest HTTP 200 and parity preflight. Selecting both modes causes the signed job to fail closed. Selecting neither leaves the signed job skipped while normal CI quality jobs still run.

## Owner-gated signed production AAB — immutable source and version inputs

The signed release job remains manual and requires approval of the GitHub Environment `android-release`. It does not publish to Google Play.

1. Confirm the intended Android commit is on `main`; copy its exact full 40-character SHA.
2. Check Google Play Console history for application ID `id.co.berkahtigaputeri.btp`. Obtain the next unused positive versionCode. Never guess it or use a CI run number.
3. Open Actions → Android CI → Run workflow, select `main`, and set exactly one signed mode.
4. For the bootstrap artifact-only run, set `build_release=false`, `bootstrap_signed_candidate_only=true`, and `acknowledge_public_candidate_artifact=true`. This acknowledges that readers of the public repository can download the signed Actions artifact. For the later standard release, set `build_release=true` and `bootstrap_signed_candidate_only=false`.
5. Set `approved_commit_sha` to the full SHA and `production_version_code` to the owner-verified next code. The workflow checks the approved SHA against the triggering `GITHUB_SHA` and checked-out HEAD.
6. Submit only after the owner approves that SHA and the required reviewer approves Environment `android-release`. Signing secrets remain scoped to this Environment.
7. Bootstrap mode skips only the current Worker manifest HTTP 200/body/header preflight so it can produce the signed APK needed to fill that manifest. It retains all other release/signing/validation checks and has no publication, hosting, Worker, traffic or Play Store action. Standard mode retains the live manifest preflight.
8. Download `berkah-pos-bootstrap-signed-candidate-<run-number>` promptly for bootstrap mode. The repository is public, so anyone with read access can download the artifact while it exists; it expires after one day and is not confidential storage. Verify `SHA256SUMS`, AAB/APK signatures, upload certificate fingerprints, `release-metadata.json`, package ID, versionCode/name, Bundletool validation, `PAGE_ALIGNMENT_16K`, native ELF, APK ZIP alignment and debuggable=false.
9. Move the signed candidate and evidence into owner-controlled restricted release storage. Perform the authorized install/update smoke test on a test device. Do not publish or host the APK from the bootstrap workflow.
10. After separate owner approval, host that exact signed APK at the canonical HTTPS URL and derive `PRODUCTION_APK_SHA256` from its final bytes. Approve release notes for the same artifact.
11. Only then update the five Worker Production metadata vars and create a new undeployed Worker Version. Test both Version URL endpoints, requiring HTTP 200, identical body/headers, correct version metadata and exact APK digest.
12. Keep the active Worker Version 76 at 100% until all candidate checks and separate application acceptance gates pass. A future Worker deployment and any Play Console upload/rollout require separate owner approval.

The Gradle property `btpVersionCode` is the single build input consumed by the Android artifact. Production release tasks fail if it is missing or invalid. Release metadata is read back from the AAB manifest and compared with the same input. QA Preview uses the owner-approved production candidate versionCode; the normal CI unsigned AAB candidate continues to use its own CI-only version value.

## Signing dan Play App Signing
Hanya signed release AAB yang dibuat pada manual release workflow menggunakan upload key di GitHub Environment Secrets; PR candidate AAB tetap unsigned. Google Play App Signing harus diaktifkan/diterima di Play Console. Verifikasi certificate fingerprint dari signed AAB dan cocokkan dengan upload certificate yang terdaftar di Play Console. Jangan mengklaim signing terverifikasi sebelum output pemeriksaan tersedia.

## Gradle Wrapper
Workflow menginstal Gradle 9.7.0 secara eksplisit pada GitHub-hosted runner, lalu membangkitkan wrapper dan menjalankan `./gradlew`. Wrapper distribution URL dipatok pada `gradle/wrapper/gradle-wrapper.properties`. Wrapper scripts/JAR hasil bootstrap disertakan dalam Android CI evidence artifact untuk inspeksi, tidak disimpan sebagai hasil build ke source tree.

## Dependency verification current checkpoint — Android CI #1173

- Android CI #1173 (`50811387951`) completed successfully on main commit `1d003cc7d7cb46b70f765e6419469702f0fe738f` on 21 December 2026.
- The `Clean strict dependency verification` job completed **success** in the same run; `gradle/verification-metadata.xml` is present in source.
- Current metadata settings are `verify-metadata=true` and `verify-signatures=false`. Strict dependency verification therefore confirms pinned metadata/checksums for the resolved build; it does not authenticate publisher signatures. Do not describe this as dependency publisher-signature verification.
- The historical Run #110 baseline analysis above remains provenance/context only. Do not use its earlier NOT PASS state as the current status after Run #1173.
- CI #1173 success does not imply the manual signed release job ran: `Signed release AAB` was **skipped** because the run event was `push`, and signed release requires an owner-approved `workflow_dispatch` on main.
